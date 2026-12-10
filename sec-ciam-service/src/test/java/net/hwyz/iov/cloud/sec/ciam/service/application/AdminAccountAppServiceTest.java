package net.hwyz.iov.cloud.sec.ciam.service.application;

import net.hwyz.iov.cloud.framework.common.exception.BusinessException;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.AdminAccountAppService;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.DevicePushAppService;
import net.hwyz.iov.cloud.sec.ciam.service.common.audit.AuditLogger;
import net.hwyz.iov.cloud.sec.ciam.service.common.exception.CiamErrorCode;
import net.hwyz.iov.cloud.sec.ciam.service.common.security.FieldEncryptor;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.User;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.UserIdentity;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.UserProfile;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.UserCredentialRepository;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.UserIdentityRepository;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.UserProfileRepository;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;

import java.util.Base64;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * MPT 账号写入与昵称唯一单元测试（SEC-CIAM-DSN-CR-012 §17.9 TC012-01～TC012-06）。
 *
 * <p>覆盖：新增昵称重复拒绝且不落库、昵称唯一成功、更新排除自身、空白昵称按 null、
 * trim 后判定与入库、账号（身份）重复仍返回 701102，以及 DB 唯一索引并发兜底转码。
 */
class AdminAccountAppServiceTest {

    private static final String ADMIN_ID = "admin-1";

    private UserRepository userRepository;
    private UserIdentityRepository identityRepository;
    private UserProfileRepository profileRepository;
    private AdminAccountAppService service;

    @BeforeEach
    void setUp() {
        userRepository = mock(UserRepository.class);
        identityRepository = mock(UserIdentityRepository.class);
        profileRepository = mock(UserProfileRepository.class);
        service = new AdminAccountAppService(userRepository, identityRepository, profileRepository,
                mock(UserCredentialRepository.class), mock(AuditLogger.class), fieldEncryptor(),
                mock(DevicePushAppService.class));
    }

    private static FieldEncryptor fieldEncryptor() {
        return new FieldEncryptor(Base64.getEncoder()
                .encodeToString("0123456789abcdef0123456789abcdef"
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }

    private String create(String nickname) {
        return service.createAccount("mobile", "13800000000", "Pwd@12345", nickname, 1,
                null, true, null, ADMIN_ID);
    }

    private static BusinessException businessExceptionOf(org.junit.jupiter.api.function.Executable executable) {
        BusinessException ex = assertThrows(BusinessException.class, executable);
        return ex;
    }

    private void givenIdentityAbsent() {
        when(identityRepository.findByTypeAndValue(anyString(), anyString())).thenReturn(Optional.empty());
    }

    private void givenProfile(String userId, String nickname) {
        when(profileRepository.findByUserId(userId)).thenReturn(Optional.of(UserProfile.builder()
                .profileId("p-" + userId)
                .userId(userId)
                .nickname(nickname)
                .gender(0)
                .build()));
    }

    // ---- TC012-01/02：新增昵称唯一 ----

    @Test
    @DisplayName("TC012-01 新增账号昵称重复 → 701344 且不落库")
    void createWithDuplicatedNicknameRejected() {
        givenIdentityAbsent();
        when(profileRepository.findByNickname("张三")).thenReturn(Optional.of(UserProfile.builder()
                .userId("U-EXISTING").nickname("张三").build()));

        BusinessException ex = assertThrows(BusinessException.class, () -> create("张三"));
        assertEquals(CiamErrorCode.NICKNAME_DUPLICATED, ex.getErrorCode());
        assertEquals("701344", ex.getErrorCode().getCode());

        verify(userRepository, never()).insert(any(User.class));
        verify(identityRepository, never()).insert(any(UserIdentity.class));
        verify(profileRepository, never()).insert(any(UserProfile.class));
    }

    @Test
    @DisplayName("TC012-02 新增账号昵称唯一 → 成功且昵称入库")
    void createWithUniqueNicknameSucceeds() {
        givenIdentityAbsent();
        when(profileRepository.findByNickname("李四")).thenReturn(Optional.empty());

        String userId = create("李四");

        assertNotNull(userId);
        ArgumentCaptor<UserProfile> captor = ArgumentCaptor.forClass(UserProfile.class);
        verify(profileRepository).insert(captor.capture());
        assertEquals("李四", captor.getValue().getNickname());
        assertEquals(userId, captor.getValue().getUserId());
    }

    // ---- TC012-03：更新排除自身 ----

    @Test
    @DisplayName("TC012-03 修改昵称：其他账号占用 → 701344")
    void updateNicknameOccupiedByAnotherAccountRejected() {
        when(userRepository.findByUserId("U-1")).thenReturn(Optional.of(new User()));
        givenProfile("U-1", "旧昵称");
        when(profileRepository.findByNickname("新昵称")).thenReturn(Optional.of(UserProfile.builder()
                .userId("U-2").nickname("新昵称").build()));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.updateAccount("U-1", null, null, "新昵称", null, null, null, ADMIN_ID));
        assertEquals(CiamErrorCode.NICKNAME_DUPLICATED, ex.getErrorCode());
        verify(profileRepository, never()).updateNicknameByUserId(anyString(), anyString());
    }

    @Test
    @DisplayName("TC012-03 修改昵称：自身占用（不改判重）→ 成功且写入")
    void updateNicknameOwnedBySelfSucceeds() {
        when(userRepository.findByUserId("U-1")).thenReturn(Optional.of(new User()));
        givenProfile("U-1", "原昵称");
        when(profileRepository.findByNickname("原昵称")).thenReturn(Optional.of(UserProfile.builder()
                .userId("U-1").nickname("原昵称").build()));

        assertDoesNotThrow(() -> service.updateAccount("U-1", null, null, "原昵称", null, null, null, ADMIN_ID));
        verify(profileRepository).updateNicknameByUserId("U-1", "原昵称");
    }

    // ---- TC012-04/05：空白与 trim 规范化 ----

    @Test
    @DisplayName("TC012-04 空白昵称（null/\"\"/全空格）按 null 存储且不参与唯一性")
    void blankNicknamesStoredAsNull() {
        givenIdentityAbsent();

        create(null);
        create("");
        create("   ");

        verify(profileRepository, never()).findByNickname(anyString());
        ArgumentCaptor<UserProfile> captor = ArgumentCaptor.forClass(UserProfile.class);
        verify(profileRepository, times(3)).insert(captor.capture());
        captor.getAllValues().forEach(profile -> assertNull(profile.getNickname()));
    }

    @Test
    @DisplayName("TC012-05 昵称按 trim 后判定与入库")
    void nicknameTrimmedBeforeCheckAndPersist() {
        givenIdentityAbsent();
        when(profileRepository.findByNickname("王五")).thenReturn(Optional.empty());

        create("  王五  ");

        verify(profileRepository).findByNickname("王五");
        ArgumentCaptor<UserProfile> captor = ArgumentCaptor.forClass(UserProfile.class);
        verify(profileRepository).insert(captor.capture());
        assertEquals("王五", captor.getValue().getNickname());
    }

    @Test
    @DisplayName("TC012-05 更新时全空格昵称清空为 null（可显式写 NULL）")
    void updateWithBlankNicknameClearsNickname() {
        when(userRepository.findByUserId("U-1")).thenReturn(Optional.of(new User()));
        givenProfile("U-1", "旧昵称");

        service.updateAccount("U-1", null, null, "   ", null, null, null, ADMIN_ID);

        verify(profileRepository).updateNicknameByUserId("U-1", null);
        verify(profileRepository, never()).findByNickname(anyString());
    }

    // ---- TC012-06：账号（身份）重复 ----

    @Test
    @DisplayName("TC012-06 新增账号身份重复仍返回 701102 IDENTITY_CONFLICT")
    void createWithDuplicatedIdentityRejected() {
        when(identityRepository.findByTypeAndValue("mobile", "13800000000"))
                .thenReturn(Optional.of(UserIdentity.builder().userId("U-EXISTING").build()));

        BusinessException ex = assertThrows(BusinessException.class, () -> create("张三"));
        assertEquals(CiamErrorCode.IDENTITY_CONFLICT, ex.getErrorCode());
        assertEquals("701102", ex.getErrorCode().getCode());
        verify(profileRepository, never()).insert(any(UserProfile.class));
    }

    @Test
    @DisplayName("TC012-06 修改身份被其他账号占用返回 701102")
    void updateWithIdentityOccupiedByAnotherAccountRejected() {
        when(userRepository.findByUserId("U-1")).thenReturn(Optional.of(new User()));
        when(identityRepository.findByTypeAndValue("mobile", "13900000000"))
                .thenReturn(Optional.of(UserIdentity.builder().userId("U-2").build()));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.updateAccount("U-1", "mobile", "13900000000", null, null, null, null, ADMIN_ID));
        assertEquals(CiamErrorCode.IDENTITY_CONFLICT, ex.getErrorCode());
    }

    @Test
    @DisplayName("缺陷修复：请求传大写 MOBILE/EMAIL 归一为域标签值入库（身份与主标识均小写）")
    void createNormalizesUppercaseIdentityType() {
        when(identityRepository.findByTypeAndValue("mobile", "13800000000")).thenReturn(Optional.empty());

        String userId = service.createAccount("MOBILE", "13800000000", "Pwd@12345", "张三", 1,
                null, true, null, ADMIN_ID);

        assertNotNull(userId);
        ArgumentCaptor<User> userCaptor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).insert(userCaptor.capture());
        assertEquals("mobile", userCaptor.getValue().getPrimaryIdentityType());
        ArgumentCaptor<UserIdentity> identityCaptor = ArgumentCaptor.forClass(UserIdentity.class);
        verify(identityRepository).insert(identityCaptor.capture());
        assertEquals("mobile", identityCaptor.getValue().getIdentityType());
        verify(identityRepository).findByTypeAndValue("mobile", "13800000000");
    }

    @Test
    @DisplayName("缺陷修复：更新传大写 MOBILE 时按归一后的域标签值校验与更新")
    void updateNormalizesUppercaseIdentityType() {
        when(userRepository.findByUserId("U-1")).thenReturn(Optional.of(new User()));
        when(identityRepository.findByTypeAndValue("mobile", "13900000000")).thenReturn(Optional.empty());
        when(profileRepository.findByUserId("U-1")).thenReturn(Optional.empty());

        service.updateAccount("U-1", "MOBILE", "13900000000", null, null, null, null, ADMIN_ID);

        verify(identityRepository).findByTypeAndValue("mobile", "13900000000");
        verify(identityRepository).updateIdentityValue(eq("U-1"), eq("mobile"), anyString(), anyString());
    }

    @Test
    @DisplayName("缺陷修复：不支持的账号类型拒绝为 701001")
    void createRejectsUnsupportedIdentityType() {
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.createAccount("WECHAT", "wx-1", "Pwd@12345", null, 1, null, true, null, ADMIN_ID));
        assertEquals(CiamErrorCode.INVALID_PARAM, ex.getErrorCode());
        verify(userRepository, never()).insert(any(User.class));
    }

    // ---- DB 唯一索引并发兜底（§17.8）----

    @Test
    @DisplayName("新增时昵称唯一索引并发冲突 → 转 701344")
    void createTranslatesNicknameUniqueIndexConflict() {
        givenIdentityAbsent();
        when(profileRepository.findByNickname("张三")).thenReturn(Optional.empty());
        when(profileRepository.insert(any(UserProfile.class))).thenThrow(new DuplicateKeyException(
                "Duplicate entry '张三-1' for key 'ciam_user_profile.uk_nickname_valid'"));

        BusinessException ex = assertThrows(BusinessException.class, () -> create("张三"));
        assertEquals(CiamErrorCode.NICKNAME_DUPLICATED, ex.getErrorCode());
    }

    @Test
    @DisplayName("更新时昵称唯一索引并发冲突 → 转 701344")
    void updateTranslatesNicknameUniqueIndexConflict() {
        when(userRepository.findByUserId("U-1")).thenReturn(Optional.of(new User()));
        givenProfile("U-1", "旧昵称");
        when(profileRepository.findByNickname("新昵称")).thenReturn(Optional.empty());
        when(profileRepository.updateNicknameByUserId("U-1", "新昵称"))
                .thenThrow(new DuplicateKeyException(
                        "Duplicate entry '新昵称-1' for key 'ciam_user_profile.uk_nickname_valid'"));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.updateAccount("U-1", null, null, "新昵称", null, null, null, ADMIN_ID));
        assertEquals(CiamErrorCode.NICKNAME_DUPLICATED, ex.getErrorCode());
    }

    @Test
    @DisplayName("其他唯一键冲突不被误转为 701344")
    void nonNicknameDuplicateKeyIsNotTranslated() {
        givenIdentityAbsent();
        when(profileRepository.findByNickname("张三")).thenReturn(Optional.empty());
        when(profileRepository.insert(any(UserProfile.class))).thenThrow(new DuplicateKeyException(
                "Duplicate entry 'u-1-1' for key 'ciam_user_profile.uk_user_profile_valid'"));

        DuplicateKeyException ex = assertThrows(DuplicateKeyException.class, () -> create("张三"));
        assertFalse(ex.getMessage().contains("701344"));
    }

    // ---- 头像上传目标账号存在性（§17.6）----

    @Test
    @DisplayName("目标账号不存在 → 701101 USER_NOT_FOUND")
    void requireUserExistsRejectsMissingAccount() {
        when(userRepository.findByUserId("U-MISSING")).thenReturn(Optional.empty());

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.requireUserExists("U-MISSING"));
        assertEquals(CiamErrorCode.USER_NOT_FOUND, ex.getErrorCode());
    }

    @Test
    @DisplayName("目标账号存在 → 通过校验")
    void requireUserExistsAcceptsExistingAccount() {
        when(userRepository.findByUserId("U-1")).thenReturn(Optional.of(new User()));

        assertDoesNotThrow(() -> service.requireUserExists("U-1"));
    }
}
