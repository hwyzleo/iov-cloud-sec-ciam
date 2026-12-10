package net.hwyz.iov.cloud.sec.ciam.service.application.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.hwyz.iov.cloud.framework.common.bean.PageResult;
import net.hwyz.iov.cloud.framework.common.exception.BusinessException;
import net.hwyz.iov.cloud.framework.common.util.DateTimeUtil;
import net.hwyz.iov.cloud.framework.web.util.PageUtil;
import net.hwyz.iov.cloud.sec.ciam.service.application.assembler.MergeRequestAssembler;
import net.hwyz.iov.cloud.sec.ciam.service.application.assembler.UserIdentityAssembler;
import net.hwyz.iov.cloud.sec.ciam.service.application.dto.DeactivationRequestDto;
import net.hwyz.iov.cloud.sec.ciam.service.application.dto.MergeRequestDto;
import net.hwyz.iov.cloud.sec.ciam.service.application.dto.UserIdentityDto;
import net.hwyz.iov.cloud.sec.ciam.service.application.dto.UserSearchDto;
import net.hwyz.iov.cloud.sec.ciam.service.application.assembler.DeactivationRequestAssembler;
import net.hwyz.iov.cloud.sec.ciam.service.application.dto.query.UserQuery;
import net.hwyz.iov.cloud.sec.ciam.service.common.exception.CiamErrorCode;
import net.hwyz.iov.cloud.sec.ciam.service.common.security.FieldEncryptor;
import net.hwyz.iov.cloud.sec.ciam.service.domain.enums.IdentityType;
import net.hwyz.iov.cloud.sec.ciam.api.vo.UserBasicInfo;
import net.hwyz.iov.cloud.sec.ciam.api.vo.UserSearchItem;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.*;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.*;
import net.hwyz.iov.cloud.sec.ciam.service.domain.search.SearchResult;
import net.hwyz.iov.cloud.sec.ciam.service.domain.search.SearchService;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.search.document.AuditLogSearchDocument;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.search.document.RiskEventSearchDocument;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 运营后台查询应用服务
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AccountQueryAppService {

    private final UserRepository userRepository;
    private final UserIdentityRepository identityRepository;
    private final UserProfileRepository profileRepository;
    private final UserTagRepository tagRepository;
    private final MergeRequestRepository mergeRequestRepository;
    private final DeactivationRequestRepository deactivationRequestRepository;
    private final SearchService searchService;
    private final FieldEncryptor fieldEncryptor;

    /** 批量查询去重后上限（SEC-CIAM-DSN-CR-011 §16.5，超出不截断） */
    private static final int BATCH_USER_LIMIT = 100;

    /** 按昵称检索：关键词 trim 后最大长度（SEC-CIAM-DSN-CR-013 §18.4） */
    private static final int SEARCH_KEYWORD_MAX_LENGTH = 64;

    /** 按昵称检索：页大小上限（SEC-CIAM-DSN-CR-013 §18.4） */
    private static final int SEARCH_PAGE_SIZE_MAX = 50;

    /**
     * 获取用户基础信息（含标签、昵称、头像）。
     * <p>与批量入口共用同一装配口径；未命中仍抛 {@code USER_NOT_FOUND}（错误码与语义不变）。
     */
    public UserBasicInfo getUserBasicInfo(String userId) {
        List<UserBasicInfo> infos = getUserBasicInfos(List.of(userId));
        if (infos.isEmpty()) {
            throw new BusinessException(CiamErrorCode.USER_NOT_FOUND);
        }
        return infos.get(0);
    }

    /**
     * 批量获取用户基础信息（SEC-CIAM-DSN-CR-011 §16.4、§16.6）。
     * <p>去重保序、忽略空白元素、去重后上限 100（超出 {@code 701001}，不截断）；
     * 空集合直接返回空列表且不查库；不存在的用户静默缺省；单次 IN 查询（用户/资料/标签各一条 SQL），禁止 N+1。
     *
     * @param userIds 待查询的用户业务唯一标识集合，可为 null
     * @return 按入参去重后首次出现顺序排列的用户基础信息，无命中返回空列表
     */
    public List<UserBasicInfo> getUserBasicInfos(List<String> userIds) {
        List<String> ids = normalizeUserIds(userIds);
        if (ids.isEmpty()) {
            return List.of();
        }
        Map<String, UserProfile> profiles = profileRepository.findByUserIds(ids).stream()
                .collect(Collectors.toMap(UserProfile::getUserId, Function.identity(), (first, second) -> first));
        Map<String, List<UserTag>> tags = tagRepository.findByUserIds(ids).stream()
                .collect(Collectors.groupingBy(UserTag::getUserId));
        Map<String, User> users = userRepository.findByUserIds(ids).stream()
                .collect(Collectors.toMap(User::getUserId, Function.identity(), (first, second) -> first));
        return ids.stream()
                .filter(users::containsKey)
                .map(id -> assemble(users.get(id), profiles.get(id), tags.get(id)))
                .toList();
    }

    /**
     * 按昵称检索用户（SEC-CIAM-DSN-CR-013 §18.4）。
     * <p>参数口径：{@code keyword} 必填，{@code trim()} 后长度 ∈ [1, 64]；{@code page ≥ 1}；
     * {@code size ∈ [1, 50]}；任一非法返回 {@code 701001}，且不进入仓储（零查库）。
     * <p>语义：仅返回 {@code ACTIVE} 用户，按 {@code id DESC} 稳定排序，物理分页；
     * 合法关键词无匹配返回 {@code total=0}、空 {@code items}，不报 {@code USER_NOT_FOUND}。
     * <p>该接口只读、无副作用、不写审计；技术失败由全局异常处理归为 {@code 701002}。
     *
     * @param keyword 昵称关键词（未规范化）
     * @param page    页码，从 1 开始
     * @param size    页大小，∈ [1, 50]
     * @return 分页检索结果，{@code items} 非 null
     */
    public PageResult<UserSearchItem> searchUsersByNickname(String keyword, int page, int size) {
        String normalized = normalizeSearchKeyword(keyword);
        if (page < 1 || size < 1 || size > SEARCH_PAGE_SIZE_MAX) {
            throw new BusinessException(CiamErrorCode.INVALID_PARAM);
        }
        PageResult<UserSearchItem> result = userRepository.searchByNickname(normalized, page, size);
        if (result == null) {
            return PageResult.empty(page, size);
        }
        if (result.getItems() == null) {
            result.setItems(List.of());
        }
        return result;
    }

    /**
     * 关键词规范化与校验：null/全空白/超长一律 {@code 701001}；合法时返回 {@code trim()} 后的值。
     */
    private static String normalizeSearchKeyword(String keyword) {
        if (keyword == null) {
            throw new BusinessException(CiamErrorCode.INVALID_PARAM);
        }
        String normalized = keyword.trim();
        if (normalized.isEmpty() || normalized.length() > SEARCH_KEYWORD_MAX_LENGTH) {
            throw new BusinessException(CiamErrorCode.INVALID_PARAM);
        }
        return normalized;
    }

    /**
     * 入参规范化：去 null、trim、去空白、去重保序、上限校验（不截断）。
     */
    private List<String> normalizeUserIds(List<String> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            return List.of();
        }
        Set<String> normalized = new LinkedHashSet<>();
        for (String raw : userIds) {
            if (raw == null) {
                continue;
            }
            String value = raw.trim();
            if (value.isEmpty() || !normalized.add(value)) {
                continue;
            }
            if (normalized.size() > BATCH_USER_LIMIT) {
                throw new BusinessException(CiamErrorCode.INVALID_PARAM);
            }
        }
        return List.copyOf(normalized);
    }

    /**
     * 唯一字段口径来源：单条与批量共用（SEC-CIAM-DSN-CR-011 §16.4）。
     */
    /**
     * 是否为可展示的帐号（身份）类型（SEC-CIAM-DSN-CR-012 缺陷修复）。
     * <p>历史脏值（如 MPT 旧前端写入的 {@code MOBILE}/{@code EMAIL}）不得打挂整页列表，
     * 未知类型仅跳过展示，不抛异常。
     */
    private static boolean isAccountIdentityType(String identityType) {
        return identityType != null
                && (IdentityType.MOBILE.getCode().equalsIgnoreCase(identityType.trim())
                || IdentityType.EMAIL.getCode().equalsIgnoreCase(identityType.trim()));
    }

    /**
     * 归一帐号（身份）类型为域标签值（大小写不敏感）；未知值原样返回，不做拒绝。
     */
    private static String normalizeAccountIdentityType(String identityType) {
        if (identityType == null) {
            return null;
        }
        String trimmed = identityType.trim();
        if (IdentityType.MOBILE.getCode().equalsIgnoreCase(trimmed)) {
            return IdentityType.MOBILE.getCode();
        }
        if (IdentityType.EMAIL.getCode().equalsIgnoreCase(trimmed)) {
            return IdentityType.EMAIL.getCode();
        }
        return trimmed;
    }

    private UserBasicInfo assemble(User user, UserProfile profile, List<UserTag> userTags) {        List<String> tagCodes = userTags == null ? List.of() : userTags.stream()
                .filter(t -> t.getTagStatus() != null && t.getTagStatus() == 1)
                .map(UserTag::getTagCode)
                .toList();
        return UserBasicInfo.builder()
                .userId(user.getUserId())
                .userStatus(user.getUserStatus())
                .nickname(profile == null ? null : profile.getNickname())
                .avatarUrl(profile == null ? null : profile.getAvatarUrl())
                .tags(tagCodes)
                .build();
    }

    public UserDetail queryUser(String userId) {
        User user = userRepository.findByUserId(userId)
                .orElseThrow(() -> new BusinessException(CiamErrorCode.USER_NOT_FOUND));

        String identityType = null;
        String identityValue = null;

        List<UserIdentity> identities = identityRepository.findByUserId(userId);
        for (UserIdentity identity : identities) {
            if (isAccountIdentityType(identity.getIdentityType())) {
                identityType = normalizeAccountIdentityType(identity.getIdentityType());
                try {
                    identityValue = fieldEncryptor.decrypt(identity.getIdentityValue());
                } catch (Exception e) {
                    identityValue = identity.getIdentityValue();
                }
                break;
            }
        }

        String nickname = null;
        Integer gender = null;
        String avatarUrl = null;
        Optional<UserProfile> profileOpt = profileRepository.findByUserId(userId);
        if (profileOpt.isPresent()) {
            nickname = profileOpt.get().getNickname();
            gender = profileOpt.get().getGender();
            avatarUrl = profileOpt.get().getAvatarUrl();
        }

        log.info("查询用户详情: userId={}", userId);
        return new UserDetail(
                user.getUserId(),
                user.getUserStatus(),
                user.getRegisterSource(),
                user.getRegisterChannel(),
                user.getPrimaryIdentityType(),
                DateTimeUtil.instantToOffsetDateTime(user.getLastLoginTime()),
                DateTimeUtil.instantToOffsetDateTime(user.getCreateTime()),
                user.getDescription(),
                nickname,
                gender,
                avatarUrl,
                identityType,
                identityValue
        );
    }

    /**
     * 检索用户列表
     */
    public List<UserSearchDto> queryUserList(UserQuery query) {
        UserSearchCriteria criteria = UserSearchCriteria.builder()
                .userId(query.getUserId())
                .identityType(normalizeAccountIdentityType(query.getIdentityType()))
                .identityValue(query.getIdentityValue())
                .nickname(query.getNickname())
                .registerSource(query.getRegisterSource())
                .userStatus(query.getUserStatus())
                .startTime(query.getStartTime())
                .endTime(query.getEndTime())
                .build();
        List<User> userList = userRepository.search(criteria);

        // 使用 PageUtil.convert 确保分页元数据透传
        return PageUtil.convert(userList, user -> {
            UserSearchDto dto = UserSearchDto.builder()
                    .userId(user.getUserId())
                    .userStatus(user.getUserStatus())
                    .registerSource(user.getRegisterSource())
                    .registerChannel(user.getRegisterChannel())
                    .lastLoginTime(DateTimeUtil.instantToOffsetDateTime(user.getLastLoginTime()))
                    .createTime(DateTimeUtil.instantToOffsetDateTime(user.getCreateTime()))
                    .build();

            // 补充关联字段
            List<UserIdentity> identities = identityRepository.findByUserId(user.getUserId());
            for (UserIdentity identity : identities) {
                if (isAccountIdentityType(identity.getIdentityType())) {
                    dto.setIdentityType(normalizeAccountIdentityType(identity.getIdentityType()));
                    try {
                        dto.setIdentityValue(fieldEncryptor.decrypt(identity.getIdentityValue()));
                    } catch (Exception e) {
                        dto.setIdentityValue(identity.getIdentityValue());
                    }
                    break;
                }
            }
            profileRepository.findByUserId(user.getUserId()).ifPresent(profile -> {
                dto.setNickname(profile.getNickname());
                dto.setGender(profile.getGender());
                dto.setAvatarUrl(profile.getAvatarUrl());
            });
            return dto;
        });
    }

    public List<UserIdentityDto> queryBindingRelations(String userId) {
        userRepository.findByUserId(userId)
                .orElseThrow(() -> new BusinessException(CiamErrorCode.USER_NOT_FOUND));
        return identityRepository.findByUserId(userId).stream()
                .map(UserIdentityAssembler.INSTANCE::toDto)
                .collect(Collectors.toList());
    }

    public List<MergeRequestDto> queryMergeRequests(int reviewStatus) {
        return PageUtil.convert(mergeRequestRepository.findByReviewStatus(reviewStatus), MergeRequestAssembler.INSTANCE::toDto);
    }

    public List<DeactivationRequestDto> queryDeactivationRequests(int reviewStatus) {
        return PageUtil.convert(deactivationRequestRepository.findByReviewStatus(reviewStatus), DeactivationRequestAssembler.INSTANCE::toDto);
    }

    public SearchResult<AuditLogSearchDocument> queryAuditLogs(String userId, String eventType,
                                                               LocalDateTime startTime, LocalDateTime endTime,
                                                               int page, int size) {
        return searchService.searchAuditLogs(userId, eventType, startTime, endTime, page, size);
    }

    public SearchResult<RiskEventSearchDocument> queryRiskEvents(String userId, Integer riskLevel,
                                                                 LocalDateTime startTime, LocalDateTime endTime,
                                                                 int page, int size) {
        return searchService.searchRiskEvents(userId, riskLevel, startTime, endTime, page, size);
    }

    public record UserDetail(
            String userId,
            Integer userStatus,
            String registerSource,
            String registerChannel,
            String primaryIdentityType,
            OffsetDateTime lastLoginTime,
            OffsetDateTime createTime,
            String description,
            String nickname,
            Integer gender,
            String avatarUrl,
            String identityType,
            String identityValue
    ) {
    }
}
