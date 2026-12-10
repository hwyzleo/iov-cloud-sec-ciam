package net.hwyz.iov.cloud.sec.ciam.service.application;
import net.hwyz.iov.cloud.sec.ciam.service.application.dto.UserProfileDto;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.*;

import net.hwyz.iov.cloud.framework.common.exception.BusinessException;
import net.hwyz.iov.cloud.sec.ciam.service.common.audit.AuditEvent;
import net.hwyz.iov.cloud.sec.ciam.service.common.audit.AuditLogger;
import net.hwyz.iov.cloud.sec.ciam.service.common.exception.CiamErrorCode;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.UserProfile;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.UserProfileRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * UserProfileAppService 单元测试。
 */
class UserProfileAppServiceTest {

    private UserProfileRepository profileRepository;
    private AuditLogger auditLogger;
    private UserProfileAppService service;

    private static final String USER_ID = "user-profile-001";
    private static final String PROFILE_ID = "profile-001";

    @BeforeEach
    void setUp() {
        profileRepository = mock(UserProfileRepository.class);
        auditLogger = mock(AuditLogger.class);

        when(profileRepository.updateByProfileId(any())).thenReturn(1);
        when(profileRepository.insert(any())).thenReturn(1);

        service = new UserProfileAppService(profileRepository, auditLogger);
    }

    private UserProfile stubProfile() {
        return UserProfile.builder()
                .profileId(PROFILE_ID)
                .userId(USER_ID)
                .nickname("旧昵称")
                .avatarUrl("https://example.com/old.png")
                .gender(0)
                .build();
    }

    // ---- getProfile ----

    @Nested
    class GetProfileTests {

        @Test
        void returnsProfileWhenExists() {
            UserProfile expected = stubProfile();
            when(profileRepository.findByUserId(USER_ID)).thenReturn(Optional.of(expected));

            UserProfileDto result = service.getProfile(USER_ID);

            assertEquals(USER_ID, result.getUserId());
            assertEquals("旧昵称", result.getNickname());
        }

        @Test
        void throwsWhenProfileNotFound() {
            when(profileRepository.findByUserId(USER_ID)).thenReturn(Optional.empty());

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> service.getProfile(USER_ID));
            assertEquals(CiamErrorCode.PROFILE_NOT_FOUND, ex.getErrorCode());
        }
    }

    // ---- updateProfile ----

    @Nested
    class UpdateProfileTests {

        @Test
        void updatesNicknameOnly() {
            when(profileRepository.findByUserId(USER_ID)).thenReturn(Optional.of(stubProfile()));

            service.updateProfile(USER_ID, "新昵称", null, null, null, null);

            ArgumentCaptor<UserProfile> captor = ArgumentCaptor.forClass(UserProfile.class);
            verify(profileRepository).updateByProfileId(captor.capture());
            UserProfile updated = captor.getValue();
            assertEquals("新昵称", updated.getNickname());
            assertEquals("https://example.com/old.png", updated.getAvatarUrl(),
                    "通用资料更新不得变更头像地址（SEC-CIAM-DSN-CR-004 US-004-4）");
        }

        @Test
        void trimsNicknameAndStoresNullForBlank() {
            when(profileRepository.findByUserId(USER_ID)).thenReturn(Optional.of(stubProfile()));

            service.updateProfile(USER_ID, "   ", null, null, null, null);

            ArgumentCaptor<UserProfile> captor = ArgumentCaptor.forClass(UserProfile.class);
            verify(profileRepository).updateByProfileId(captor.capture());
            assertNull(captor.getValue().getNickname(), "空白昵称按 null 存储（SEC-CIAM-DSN-CR-012 FR-012-05）");
            verify(profileRepository).updateNicknameByUserId(USER_ID, null);
        }

        @Test
        void translatesNicknameUniqueIndexConflict() {
            when(profileRepository.findByUserId(USER_ID)).thenReturn(Optional.of(stubProfile()));
            when(profileRepository.updateByProfileId(any()))
                    .thenThrow(new org.springframework.dao.DuplicateKeyException(
                            "Duplicate entry 'x-1' for key 'ciam_user_profile.uk_nickname_valid'"));

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> service.updateProfile(USER_ID, "新昵称", null, null, null, null));
            assertEquals(CiamErrorCode.NICKNAME_DUPLICATED, ex.getErrorCode());
        }

        @Test
        void logsAuditEventOnUpdate() {            when(profileRepository.findByUserId(USER_ID)).thenReturn(Optional.of(stubProfile()));

            service.updateProfile(USER_ID, "新昵称", null, null, null, null);

            ArgumentCaptor<AuditEvent> auditCaptor = ArgumentCaptor.forClass(AuditEvent.class);
            verify(auditLogger).log(auditCaptor.capture());
            AuditEvent event = auditCaptor.getValue();
            assertEquals("PROFILE", event.getEventType());
            assertEquals("资料更新", event.getEventName());
        }
    }

    // ---- updateAvatarUrl（SEC-CIAM-DSN-CR-004 唯一写入入口）----

    @Nested
    class UpdateAvatarUrlTests {

        @Test
        void writesAccessUrlWhenValid() {
            when(profileRepository.findByUserId(USER_ID)).thenReturn(Optional.of(stubProfile()));

            service.updateAvatarUrl(USER_ID, "https://bucket.cos.example.com/images/sec-ciam/a.png");

            ArgumentCaptor<UserProfile> captor = ArgumentCaptor.forClass(UserProfile.class);
            verify(profileRepository).updateByProfileId(captor.capture());
            assertEquals("https://bucket.cos.example.com/images/sec-ciam/a.png",
                    captor.getValue().getAvatarUrl());
        }

        @Test
        void rejectsBlankUrl() {
            BusinessException blank = assertThrows(BusinessException.class,
                    () -> service.updateAvatarUrl(USER_ID, "  "));
            assertEquals(CiamErrorCode.INVALID_PARAM, blank.getErrorCode());
            verify(profileRepository, never()).updateByProfileId(any());
        }

        @Test
        void rejectsUrlLongerThanColumn() {
            String tooLong = "https://bucket.cos.example.com/" + "a".repeat(240);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> service.updateAvatarUrl(USER_ID, tooLong));

            assertEquals(CiamErrorCode.INVALID_PARAM, ex.getErrorCode());
            verify(profileRepository, never()).updateByProfileId(any());
        }

        @Test
        void throwsWhenProfileMissing() {
            when(profileRepository.findByUserId(USER_ID)).thenReturn(Optional.empty());

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> service.updateAvatarUrl(USER_ID, "https://bucket.cos.example.com/a.png"));

            assertEquals(CiamErrorCode.PROFILE_NOT_FOUND, ex.getErrorCode());
        }
    }

    // ---- updateSensitiveField ----

    @Nested
    class UpdateSensitiveFieldTests {

        @Test
        void updatesRealNameWithValidToken() {
            when(profileRepository.findByUserId(USER_ID)).thenReturn(Optional.of(stubProfile()));

            service.updateSensitiveField(USER_ID, "realName", "张三", "valid-token-123");

            ArgumentCaptor<UserProfile> captor = ArgumentCaptor.forClass(UserProfile.class);
            verify(profileRepository).updateByProfileId(captor.capture());
            assertEquals("张三", captor.getValue().getRealName());
        }
    }

    // ---- createProfileIfNotExists ----

    @Nested
    class CreateProfileIfNotExistsTests {

        @Test
        void createsProfileWhenNotExists() {
            when(profileRepository.findByUserId(USER_ID)).thenReturn(Optional.empty());

            service.createProfileIfNotExists(USER_ID);

            ArgumentCaptor<UserProfile> captor = ArgumentCaptor.forClass(UserProfile.class);
            verify(profileRepository).insert(captor.capture());
            UserProfile created = captor.getValue();
            assertEquals(USER_ID, created.getUserId());
        }
    }
}
