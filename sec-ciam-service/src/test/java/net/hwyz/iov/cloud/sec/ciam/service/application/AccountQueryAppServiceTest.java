package net.hwyz.iov.cloud.sec.ciam.service.application;

import net.hwyz.iov.cloud.framework.common.exception.BusinessException;
import net.hwyz.iov.cloud.sec.ciam.api.vo.UserBasicInfo;
import net.hwyz.iov.cloud.sec.ciam.service.application.dto.MergeRequestDto;
import net.hwyz.iov.cloud.sec.ciam.service.application.dto.UserSearchDto;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.AccountQueryAppService;
import net.hwyz.iov.cloud.sec.ciam.service.common.exception.CiamErrorCode;
import net.hwyz.iov.cloud.sec.ciam.service.common.security.FieldEncryptor;
import net.hwyz.iov.cloud.sec.ciam.service.domain.enums.UserStatus;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.*;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.*;
import net.hwyz.iov.cloud.sec.ciam.service.application.dto.query.UserQuery;
import net.hwyz.iov.cloud.sec.ciam.service.domain.search.SearchService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AccountQueryAppServiceTest {

    private UserRepository userRepository;
    private UserIdentityRepository identityRepository;
    private UserProfileRepository profileRepository;
    private UserTagRepository tagRepository;
    private MergeRequestRepository mergeRequestRepository;
    private DeactivationRequestRepository deactivationRequestRepository;
    private SearchService searchService;
    private FieldEncryptor fieldEncryptor;

    private AccountQueryAppService service;

    private static final String USER_ID = "user-001";

    @BeforeEach
    void setUp() {
        userRepository = mock(UserRepository.class);
        identityRepository = mock(UserIdentityRepository.class);
        profileRepository = mock(UserProfileRepository.class);
        tagRepository = mock(UserTagRepository.class);
        mergeRequestRepository = mock(MergeRequestRepository.class);
        deactivationRequestRepository = mock(DeactivationRequestRepository.class);
        searchService = mock(SearchService.class);
        // FieldEncryptor 为 final 类，Mockito 无法 mock（基线 10 个 error 的根因）；
        // 此处用真实实例（零密钥）代替，本类不依赖其加密结果。
        fieldEncryptor = new FieldEncryptor(Base64.getEncoder().encodeToString(new byte[32]));

        service = new AccountQueryAppService(
                userRepository, identityRepository, profileRepository,
                tagRepository, mergeRequestRepository, deactivationRequestRepository,
                searchService, fieldEncryptor);
    }

    private User stubUser() {
        return User.builder().userId(USER_ID).userStatus(UserStatus.ACTIVE.getCode()).build();
    }

    private UserIdentity stubIdentity() {
        return UserIdentity.builder().userId(USER_ID).identityType("mobile").identityValue("13800000000").build();
    }

    @Test
    void queryUser_successfully() {
        when(userRepository.findByUserId(USER_ID)).thenReturn(Optional.of(stubUser()));
        when(identityRepository.findByUserId(USER_ID)).thenReturn(List.of(stubIdentity()));
        when(profileRepository.findByUserId(USER_ID)).thenReturn(Optional.empty());

        AccountQueryAppService.UserDetail detail = service.queryUser(USER_ID);
        assertEquals(USER_ID, detail.userId());
    }

    @Test
    void queryUserList_successfully() {
        when(userRepository.search(any(UserSearchCriteria.class))).thenReturn(List.of(stubUser()));
        when(identityRepository.findByUserId(USER_ID)).thenReturn(List.of(stubIdentity()));
        when(profileRepository.findByUserId(USER_ID)).thenReturn(Optional.empty());

        List<UserSearchDto> result = service.queryUserList(UserQuery.builder().build());
        assertFalse(result.isEmpty());
        assertEquals(USER_ID, result.get(0).getUserId());
    }

    @Test
    @DisplayName("缺陷修复：历史大写 identity_type=MOBILE 不再打挂列表，且归一展示为 mobile")
    void queryUserList_toleratesLegacyUppercaseIdentityType() {
        when(userRepository.search(any(UserSearchCriteria.class))).thenReturn(List.of(stubUser()));
        when(identityRepository.findByUserId(USER_ID)).thenReturn(List.of(
                UserIdentity.builder().userId(USER_ID).identityType("MOBILE").identityValue("13800000000").build()));
        when(profileRepository.findByUserId(USER_ID)).thenReturn(Optional.empty());

        List<UserSearchDto> result = service.queryUserList(UserQuery.builder().build());

        assertEquals(1, result.size());
        assertEquals("mobile", result.get(0).getIdentityType());
    }

    @Test
    @DisplayName("缺陷修复：未知标识类型仅跳过展示，不影响列表其余账号")
    void queryUserList_skipsUnknownIdentityType() {
        User other = User.builder().userId("user-002").userStatus(UserStatus.ACTIVE.getCode()).build();
        when(userRepository.search(any(UserSearchCriteria.class))).thenReturn(List.of(stubUser(), other));
        when(identityRepository.findByUserId(USER_ID)).thenReturn(List.of(
                UserIdentity.builder().userId(USER_ID).identityType("LEGACY_TYPE").identityValue("x").build()));
        when(identityRepository.findByUserId("user-002")).thenReturn(List.of(
                UserIdentity.builder().userId("user-002").identityType("EMAIL").identityValue("a@b.com").build()));
        when(profileRepository.findByUserId(anyString())).thenReturn(Optional.empty());

        List<UserSearchDto> result = service.queryUserList(UserQuery.builder().build());

        assertEquals(2, result.size());
        assertNull(result.get(0).getIdentityType());
        assertEquals("email", result.get(1).getIdentityType());
    }

    @Test
    @DisplayName("缺陷修复：详情查询兼容历史大写 identity_type=MOBILE")
    void queryUser_toleratesLegacyUppercaseIdentityType() {
        when(userRepository.findByUserId(USER_ID)).thenReturn(Optional.of(stubUser()));
        when(identityRepository.findByUserId(USER_ID)).thenReturn(List.of(
                UserIdentity.builder().userId(USER_ID).identityType("MOBILE").identityValue("13800000000").build()));
        when(profileRepository.findByUserId(USER_ID)).thenReturn(Optional.empty());

        AccountQueryAppService.UserDetail detail = service.queryUser(USER_ID);

        assertEquals("mobile", detail.identityType());
    }

    @Test
    void queryMergeRequests_successfully() {
        MergeRequest request = MergeRequest.builder().mergeRequestId("m1").build();
        when(mergeRequestRepository.findByReviewStatus(anyInt())).thenReturn(List.of(request));
        List<MergeRequestDto> result = service.queryMergeRequests(0);
        assertEquals(1, result.size());
    }

    // ---- SEC-CIAM-DSN-CR-011 §16.8 批量查询单元测试（TC011-01～TC011-07） ----

    private User user(String userId) {
        return User.builder().userId(userId).userStatus(UserStatus.ACTIVE.getCode()).build();
    }

    private UserProfile profile(String userId, String nickname, String avatarUrl) {
        return UserProfile.builder().userId(userId).nickname(nickname).avatarUrl(avatarUrl).build();
    }

    private UserTag tag(String userId, String tagCode, int tagStatus) {
        return UserTag.builder().userId(userId).tagCode(tagCode).tagStatus(tagStatus).build();
    }

    private void stubBatch(List<User> users, List<UserProfile> profiles, List<UserTag> tags) {
        when(userRepository.findByUserIds(any())).thenReturn(users);
        when(profileRepository.findByUserIds(any())).thenReturn(profiles);
        when(tagRepository.findByUserIds(any())).thenReturn(tags);
    }

    @Test
    @DisplayName("TC011-01 去重保序：按入参去重后首次出现顺序返回，仓储只查一次")
    void batch_dedupPreservesFirstAppearanceOrder() {
        stubBatch(List.of(user("u2"), user("u1")), List.of(), List.of());

        List<UserBasicInfo> result = service.getUserBasicInfos(List.of("u1", " u2 ", "u1"));

        assertEquals(List.of("u1", "u2"), result.stream().map(UserBasicInfo::getUserId).toList());
        verify(userRepository, times(1)).findByUserIds(List.of("u1", "u2"));
    }

    @Test
    @DisplayName("TC011-02 缺失静默缺省：不存在的 userId 不报错也不返回占位对象")
    void batch_missingUserIdSilentlyOmitted() {
        stubBatch(List.of(user("u1")), List.of(), List.of());

        List<UserBasicInfo> result = service.getUserBasicInfos(List.of("u1", "ghost"));

        assertEquals(1, result.size());
        assertEquals("u1", result.get(0).getUserId());
    }

    @Test
    @DisplayName("TC011-03 空集合：null/空/全空白返回空列表且仓储零调用")
    void batch_emptyInputShortCircuits() {
        assertTrue(service.getUserBasicInfos(null).isEmpty());
        assertTrue(service.getUserBasicInfos(List.of()).isEmpty());
        assertTrue(service.getUserBasicInfos(Arrays.asList(null, " ", "  ")).isEmpty());

        verifyNoInteractions(userRepository, profileRepository, tagRepository);
    }

    @Test
    @DisplayName("TC011-04 超限：去重后 101 个 id 抛 701001，不截断且仓储零调用")
    void batch_overLimitRejected() {
        List<String> ids = IntStream.rangeClosed(1, 101).mapToObj(i -> "u" + i).toList();

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.getUserBasicInfos(ids));

        assertEquals(CiamErrorCode.INVALID_PARAM.getCode(), exception.getErrorCode().getCode());
        verifyNoInteractions(userRepository, profileRepository, tagRepository);
    }

    @Test
    @DisplayName("TC011-05 无 N+1：50 个 id 时三个批量方法各调用一次")
    void batch_noNPlusOne() {
        List<String> ids = IntStream.rangeClosed(1, 50).mapToObj(i -> "u" + i).toList();
        stubBatch(ids.stream().map(this::user).toList(), List.of(), List.of());

        List<UserBasicInfo> result = service.getUserBasicInfos(ids);

        assertEquals(50, result.size());
        verify(userRepository, times(1)).findByUserIds(ids);
        verify(profileRepository, times(1)).findByUserIds(ids);
        verify(tagRepository, times(1)).findByUserIds(ids);
        verifyNoMoreInteractions(userRepository, profileRepository, tagRepository);
    }

    @Test
    @DisplayName("TC011-06 装配口径：无资料为 null、无标签为空列表、失效标签被排除")
    void batch_assembleSemantics() {
        stubBatch(List.of(user("u1"), user("u2")),
                List.of(profile("u1", "昵称一", "https://cdn/avatar-1.png")),
                List.of(tag("u1", "owner_verified", 1), tag("u1", "real_name_verified", 0)));

        List<UserBasicInfo> result = service.getUserBasicInfos(List.of("u1", "u2"));

        UserBasicInfo withProfile = result.get(0);
        assertEquals("昵称一", withProfile.getNickname());
        assertEquals("https://cdn/avatar-1.png", withProfile.getAvatarUrl());
        assertEquals(List.of("owner_verified"), withProfile.getTags());

        UserBasicInfo withoutProfile = result.get(1);
        assertNull(withoutProfile.getNickname());
        assertNull(withoutProfile.getAvatarUrl());
        assertTrue(withoutProfile.getTags().isEmpty());
    }

    @Test
    @DisplayName("TC011-07 单条回归：字段与批量一致，未命中仍抛 USER_NOT_FOUND")
    void singleStillConsistentAndKeepsNotFound() {
        stubBatch(List.of(user(USER_ID)),
                List.of(profile(USER_ID, "昵称", "https://cdn/avatar.png")),
                List.of(tag(USER_ID, "owner_verified", 1)));

        UserBasicInfo single = service.getUserBasicInfo(USER_ID);
        assertEquals(USER_ID, single.getUserId());
        assertEquals(UserStatus.ACTIVE.getCode(), single.getUserStatus());
        assertEquals("昵称", single.getNickname());
        assertEquals("https://cdn/avatar.png", single.getAvatarUrl());
        assertEquals(List.of("owner_verified"), single.getTags());
        assertEquals(single, service.getUserBasicInfos(List.of(USER_ID)).get(0));

        stubBatch(List.of(), List.of(), List.of());
        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.getUserBasicInfo(USER_ID));
        assertEquals(CiamErrorCode.USER_NOT_FOUND.getCode(), exception.getErrorCode().getCode());
    }
}
