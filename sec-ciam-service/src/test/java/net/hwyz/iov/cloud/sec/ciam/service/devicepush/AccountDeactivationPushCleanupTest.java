package net.hwyz.iov.cloud.sec.ciam.service.devicepush;

import net.hwyz.iov.cloud.sec.ciam.service.application.service.AccountLifecycleAppService;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.DevicePushAppService;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.PasswordChangeAppService;
import net.hwyz.iov.cloud.sec.ciam.service.common.audit.AuditLogger;
import net.hwyz.iov.cloud.sec.ciam.service.common.audit.SecurityEventLogger;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.DeactivationRequest;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.*;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.IdentityDomainService;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.UserDomainService;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.VerificationCodeService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/**
 * 账号注销执行时的推送端点清理测试（SEC-CIAM-DSN-CR-008 D008-07 / AC008-08）。
 */
class AccountDeactivationPushCleanupTest {

    private static final String REQUEST_ID = "DR-008";
    private static final String USER_ID = "U-008-DEACT";

    private DeactivationRequestRepository deactivationRequestRepository;
    private SessionRepository sessionRepository;
    private RefreshTokenRepository refreshTokenRepository;
    private UserRepository userRepository;
    private UserIdentityRepository identityRepository;
    private DevicePushAppService devicePushAppService;
    private AccountLifecycleAppService service;

    @BeforeEach
    void setUp() {
        deactivationRequestRepository = mock(DeactivationRequestRepository.class);
        sessionRepository = mock(SessionRepository.class);
        refreshTokenRepository = mock(RefreshTokenRepository.class);
        userRepository = mock(UserRepository.class);
        identityRepository = mock(UserIdentityRepository.class);
        devicePushAppService = mock(DevicePushAppService.class);
        service = new AccountLifecycleAppService(
                mock(VerificationCodeService.class), mock(IdentityDomainService.class),
                mock(UserDomainService.class), mock(PasswordChangeAppService.class),
                deactivationRequestRepository, userRepository, identityRepository,
                mock(UserCredentialRepository.class), mock(UserProfileRepository.class),
                sessionRepository, refreshTokenRepository, devicePushAppService,
                mock(AuditLogger.class), mock(SecurityEventLogger.class));

        when(deactivationRequestRepository.findByDeactivationRequestId(REQUEST_ID))
                .thenReturn(Optional.of(DeactivationRequest.builder()
                        .deactivationRequestId(REQUEST_ID).userId(USER_ID).build()));
    }

    @Test
    @DisplayName("注销执行时清空推送端点，且先于会话/令牌失效")
    void deactivationClearsPushEndpoints() {
        service.executeDeactivation(REQUEST_ID);

        var order = inOrder(devicePushAppService, sessionRepository, refreshTokenRepository,
                identityRepository, userRepository);
        order.verify(devicePushAppService).clearEndpointsForUser(USER_ID);
        order.verify(sessionRepository).invalidateAllByUserId(USER_ID);
        order.verify(refreshTokenRepository).revokeAllByUserId(USER_ID);
        order.verify(identityRepository).physicalDeleteByUserId(USER_ID);
        order.verify(userRepository).physicalDeleteByUserId(USER_ID);
    }

    @Test
    @DisplayName("清理失败则注销不继续（同事务回滚）")
    void cleanupFailureStopsDeactivation() {
        doThrow(new IllegalStateException("db down"))
                .when(devicePushAppService).clearEndpointsForUser(USER_ID);

        assertThrows(IllegalStateException.class, () -> service.executeDeactivation(REQUEST_ID));
        verify(sessionRepository, never()).invalidateAllByUserId(anyString());
        verify(refreshTokenRepository, never()).revokeAllByUserId(anyString());
        verify(identityRepository, never()).physicalDeleteByUserId(anyString());
        verify(userRepository, never()).physicalDeleteByUserId(anyString());
        verify(deactivationRequestRepository, never()).updateByDeactivationRequestId(any());
    }

    @Test
    @DisplayName("注销申请不存在时不清理")
    void missingRequestDoesNotClean() {
        assertThrows(RuntimeException.class, () -> service.executeDeactivation("UNKNOWN"));
        verify(devicePushAppService, never()).clearEndpointsForUser(anyString());
    }
}
