package net.hwyz.iov.cloud.sec.ciam.service.application.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.hwyz.iov.cloud.framework.common.exception.BusinessException;
import net.hwyz.iov.cloud.sec.ciam.service.common.audit.AuditEvent;
import net.hwyz.iov.cloud.sec.ciam.service.common.audit.AuditEventType;
import net.hwyz.iov.cloud.sec.ciam.service.common.audit.AuditLogger;
import net.hwyz.iov.cloud.sec.ciam.service.common.exception.CiamErrorCode;
import net.hwyz.iov.cloud.sec.ciam.service.common.security.FieldEncryptor;
import net.hwyz.iov.cloud.framework.common.util.DateTimeUtil;
import net.hwyz.iov.cloud.sec.ciam.service.common.util.UserIdGenerator;
import net.hwyz.iov.cloud.sec.ciam.service.domain.enums.IdentityType;
import net.hwyz.iov.cloud.sec.ciam.service.domain.enums.IdentityType;
import net.hwyz.iov.cloud.sec.ciam.service.domain.enums.RegisterSource;
import net.hwyz.iov.cloud.sec.ciam.service.domain.enums.UserStatus;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.User;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.UserIdentity;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.UserProfile;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.UserCredentialRepository;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.UserIdentityRepository;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.UserProfileRepository;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.UserRepository;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

/**
 * 运营后台账号管理应用服务 — 账号的增删改查。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminAccountAppService {

    private final UserRepository userRepository;
    private final UserIdentityRepository identityRepository;
    private final UserProfileRepository profileRepository;
    private final UserCredentialRepository credentialRepository;
    private final AuditLogger auditLogger;
    private final FieldEncryptor fieldEncryptor;
    private final DevicePushAppService devicePushAppService;

    /** 昵称唯一索引名，用于识别 DB 兜底冲突（SEC-CIAM-DSN-CR-012 §17.3） */
    private static final String NICKNAME_UNIQUE_INDEX = "uk_nickname_valid";

    /**
     * 校验账号存在（SEC-CIAM-DSN-CR-012 §17.6）。
     * <p>供 MPT 头像上传端点做目标账号存在性校验，使控制器不直接访问仓储层。
     *
     * @param userId 用户业务唯一标识
     * @throws BusinessException 账号不存在时抛 {@code 701101 USER_NOT_FOUND}
     */
    public void requireUserExists(String userId) {
        userRepository.findByUserId(userId)
                .orElseThrow(() -> new BusinessException(CiamErrorCode.USER_NOT_FOUND));
    }

    /**
     * 创建账号。
     *
     * @param identityType   身份类型：MOBILE, EMAIL
     * @param identityValue  身份值（手机号或邮箱）
     * @param password       密码
     * @param nickname       昵称
     * @param gender         性别
     * @param registerSource 注册来源
     * @param enabled        是否启用
     * @param remark         备注
     * @param adminId        管理员ID
     * @return 用户ID
     */
    @Transactional(rollbackFor = Exception.class)
    public String createAccount(String identityType, String identityValue, String password,
                                 String nickname, Integer gender, String registerSource,
                                 Boolean enabled, String remark, String adminId) {
        // SEC-CIAM-DSN-CR-012 缺陷修复：入库前统一归一为域标签值（mobile/email），兼容 MPT 传 MOBILE/EMAIL
        String normalizedIdentityType = normalizeAccountIdentityType(identityType);
        Optional<UserIdentity> existing = identityRepository.findByTypeAndValue(
                normalizedIdentityType, identityValue);
        if (existing.isPresent()) {
            throw new BusinessException(CiamErrorCode.IDENTITY_CONFLICT);
        }

        // SEC-CIAM-DSN-CR-012 §17.4：昵称规范化后做全局唯一校验（应用层第一道）
        String normalizedNickname = normalizeNickname(nickname);
        ensureNicknameAvailable(normalizedNickname, null);

        if (registerSource == null || registerSource.isEmpty()) {
            registerSource = IdentityType.MOBILE.getCode().equals(normalizedIdentityType)
                    ? RegisterSource.ADMIN_MOBILE.getCode()
                    : RegisterSource.ADMIN_EMAIL.getCode();
        }

        String userId = UserIdGenerator.generate();
        User user = User.builder()
                .userId(userId)
                .userStatus(UserStatus.PENDING.getCode())
                .registerSource(registerSource)
                .primaryIdentityType(normalizedIdentityType)
                .description(remark)
                .build();
        userRepository.insert(user);

        UserIdentity identity = UserIdentity.builder()
                .identityId(UserIdGenerator.generate())
                .userId(userId)
                .identityType(normalizedIdentityType)
                .identityValue(fieldEncryptor.encrypt(identityValue))
                .identityHash(FieldEncryptor.hash(identityValue))
                .verifiedFlag(0)
                .build();
        identityRepository.insert(identity);

        UserProfile profile = UserProfile.builder()
                .profileId(UserIdGenerator.generate())
                .userId(userId)
                .nickname(normalizedNickname)
                .gender(gender)
                .build();
        try {
            profileRepository.insert(profile);
        } catch (DuplicateKeyException e) {
            throw translateNicknameDuplicate(e);
        }

        log.info("管理员创建账号: userId={}, identityType={}, identityValue={}, adminId={}",
                userId, normalizedIdentityType, identityValue, adminId);
        return userId;
    }

    /**
     * 更新账号。
     */
    @Transactional(rollbackFor = Exception.class)
    public void updateAccount(String userId, String identityType, String identityValue,
                               String nickname, Integer gender, Boolean enabled,
                               String remark, String adminId) {
        User user = userRepository.findByUserId(userId)
                .orElseThrow(() -> new BusinessException(CiamErrorCode.USER_NOT_FOUND));

        if (enabled != null) {
            user.setUserStatus(enabled ? UserStatus.ACTIVE.getCode() : UserStatus.DISABLED.getCode());
        }
        if (remark != null) {
            user.setDescription(remark);
        }
        userRepository.updateByUserId(user);

        if (identityType != null && identityValue != null) {
            String normalizedIdentityType = normalizeAccountIdentityType(identityType);
            Optional<UserIdentity> existingIdentity = identityRepository.findByTypeAndValue(
                    normalizedIdentityType, identityValue);
            if (existingIdentity.isPresent() && !existingIdentity.get().getUserId().equals(userId)) {
                throw new BusinessException(CiamErrorCode.IDENTITY_CONFLICT);
            }
            user.setPrimaryIdentityType(normalizedIdentityType);
            userRepository.updateByUserId(user);
            String hashedValue = FieldEncryptor.hash(identityValue);
            String encryptedValue = fieldEncryptor.encrypt(identityValue);
            identityRepository.updateIdentityValue(userId, normalizedIdentityType, hashedValue, encryptedValue);
        }

        Optional<UserProfile> profileOpt = profileRepository.findByUserId(userId);
        if (profileOpt.isPresent()) {
            UserProfile profile = profileOpt.get();
            if (gender != null) {
                profile.setGender(gender);
                profileRepository.updateByUserId(profile);
            }
            if (nickname != null) {
                // SEC-CIAM-DSN-CR-012 §17.4：空白昵称按 null 存储（可清空），非空 trim 后校验并入库
                String normalizedNickname = normalizeNickname(nickname);
                ensureNicknameAvailable(normalizedNickname, userId);
                try {
                    profileRepository.updateNicknameByUserId(userId, normalizedNickname);
                } catch (DuplicateKeyException e) {
                    throw translateNicknameDuplicate(e);
                }
            }
        }

        log.info("管理员更新账号: userId={}, adminId={}", userId, adminId);
    }

    /**
     * 删除账号（物理删除，删除所有相关数据）。
     *
     * @param userId   用户ID
     * @param adminId  管理员ID
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteAccount(String userId, String adminId) {
        userRepository.findByUserId(userId)
                .orElseThrow(() -> new BusinessException(CiamErrorCode.USER_NOT_FOUND));

        // SEC-CIAM-DSN-CR-008 D008-07：删除账号同一事务内清空推送端点，失败不得继续完成删除
        devicePushAppService.clearEndpointsForUser(userId);

        identityRepository.physicalDeleteByUserId(userId);
        profileRepository.physicalDeleteByUserId(userId);
        credentialRepository.physicalDeleteByUserId(userId);
        userRepository.physicalDeleteByUserId(userId);

        log.info("管理员删除账号: userId={}, adminId={}", userId, adminId);
    }

    /**
     * 批量删除账号（物理删除，删除所有相关数据）。
     *
     * @param userIds  用户ID列表
     * @param adminId  管理员ID
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteAccounts(List<String> userIds, String adminId) {
        for (String userId : userIds) {
            // SEC-CIAM-DSN-CR-008 D008-07：与单账号删除同一清理能力
            devicePushAppService.clearEndpointsForUser(userId);
            identityRepository.physicalDeleteByUserId(userId);
            profileRepository.physicalDeleteByUserId(userId);
            credentialRepository.physicalDeleteByUserId(userId);
            userRepository.physicalDeleteByUserId(userId);
            log.info("管理员删除账号: userId={}, adminId={}", userId, adminId);
        }
    }

    /**
     * 归一账号（身份）类型为域标签值（SEC-CIAM-DSN-CR-012 缺陷修复）。
     * <p>
     * MPT 后台历史上传 {@code MOBILE}/{@code EMAIL} 大写值，而 {@code ciam_user_identity.identity_type}
     * 与 {@code ciam_user.primary_identity_type} 约定为域标签值 {@code mobile}/{@code email}
     * （{@code IdentityType}）。本方法对大小写不敏感归一，仅支持手机号与邮箱两类，
     * 其余值拒绝为 {@code 701001}，避免再写入无法被查询链路识别的脏值。
     *
     * @param identityType 请求侧账号类型
     * @return 域标签值（mobile/email）
     */
    private String normalizeAccountIdentityType(String identityType) {
        if (identityType == null || identityType.isBlank()) {
            throw new BusinessException(CiamErrorCode.INVALID_PARAM, "账号类型不能为空");
        }
        String trimmed = identityType.trim();
        if (IdentityType.MOBILE.getCode().equalsIgnoreCase(trimmed)) {
            return IdentityType.MOBILE.getCode();
        }
        if (IdentityType.EMAIL.getCode().equalsIgnoreCase(trimmed)) {
            return IdentityType.EMAIL.getCode();
        }
        throw new BusinessException(CiamErrorCode.INVALID_PARAM, "不支持的账号类型: " + identityType);
    }

    private String normalizeNickname(String nickname) {
        if (nickname == null) {
            return null;
        }
        String trimmed = nickname.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /**
     * 昵称全局唯一校验（SEC-CIAM-DSN-CR-012 §17.4）。
     *
     * @param nickname     已规范化的昵称，null 表示无昵称（不参与唯一性）
     * @param selfUserId   自身用户 ID（更新场景排除自身；新增场景传 null）
     */
    private void ensureNicknameAvailable(String nickname, String selfUserId) {
        if (nickname == null) {
            return;
        }
        Optional<UserProfile> occupied = profileRepository.findByNickname(nickname);
        if (occupied.isPresent() && (selfUserId == null || !selfUserId.equals(occupied.get().getUserId()))) {
            throw new BusinessException(CiamErrorCode.NICKNAME_DUPLICATED);
        }
    }

    /**
     * 将昵称唯一索引冲突转换为 {@code 701344}，其他唯一键冲突原样抛出。
     */
    private RuntimeException translateNicknameDuplicate(DuplicateKeyException e) {
        String message = e.getMessage();
        if (message != null && message.contains(NICKNAME_UNIQUE_INDEX)) {
            return new BusinessException(CiamErrorCode.NICKNAME_DUPLICATED);
        }
        return e;
    }

    private void logAudit(String userId, AuditEventType eventType, boolean success, String operator) {
        auditLogger.log(AuditEvent.builder()
                .userId(userId)
                .eventType(eventType.getCategory())
                .eventName(eventType.getDescription())
                .success(success)
                .eventTime(DateTimeUtil.getNowInstant())
                .requestSnapshot(operator != null ? "operator=" + operator : null)
                .build());
    }
}
