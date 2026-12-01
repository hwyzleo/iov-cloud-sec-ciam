package net.hwyz.iov.cloud.sec.ciam.service.devicepush;

import net.hwyz.iov.cloud.sec.ciam.service.application.service.AdminAccountAppService;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.DevicePushAppService;
import net.hwyz.iov.cloud.sec.ciam.service.common.audit.AuditLogger;
import net.hwyz.iov.cloud.sec.ciam.service.common.security.FieldEncryptor;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.User;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.UserCredentialRepository;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.UserIdentityRepository;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.UserProfileRepository;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/**
 * 账号删除时的推送端点清理测试（SEC-CIAM-DSN-CR-008 D008-07 / AC008-08）。
 */
class AdminAccountDeletionPushCleanupTest {

    private UserRepository userRepository;
    private UserIdentityRepository identityRepository;
    private UserProfileRepository profileRepository;
    private UserCredentialRepository credentialRepository;
    private DevicePushAppService devicePushAppService;
    private AdminAccountAppService service;

    @BeforeEach
    void setUp() {
        userRepository = mock(UserRepository.class);
        identityRepository = mock(UserIdentityRepository.class);
        profileRepository = mock(UserProfileRepository.class);
        credentialRepository = mock(UserCredentialRepository.class);
        devicePushAppService = mock(DevicePushAppService.class);
        service = new AdminAccountAppService(userRepository, identityRepository, profileRepository,
                credentialRepository, mock(AuditLogger.class), realFieldEncryptor(),
                devicePushAppService);
    }

    private static FieldEncryptor realFieldEncryptor() {
        return new FieldEncryptor(java.util.Base64.getEncoder()
                .encodeToString("0123456789abcdef0123456789abcdef"
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }

    @Test
    @DisplayName("单账号删除先清空推送端点，再物理删除")
    void deleteAccountClearsPushFirst() {
        when(userRepository.findByUserId("U-1")).thenReturn(Optional.of(new User()));

        service.deleteAccount("U-1", "admin");

        var order = inOrder(devicePushAppService, identityRepository, userRepository);
        order.verify(userRepository).findByUserId("U-1");
        order.verify(devicePushAppService).clearEndpointsForUser("U-1");
        order.verify(identityRepository).physicalDeleteByUserId("U-1");
        order.verify(userRepository).physicalDeleteByUserId("U-1");
    }

    @Test
    @DisplayName("清理失败则删除不继续（同事务回滚）")
    void cleanupFailureStopsDeletion() {
        when(userRepository.findByUserId("U-1")).thenReturn(Optional.of(new User()));
        doThrow(new IllegalStateException("db down"))
                .when(devicePushAppService).clearEndpointsForUser("U-1");

        assertThrows(IllegalStateException.class, () -> service.deleteAccount("U-1", "admin"));
        verify(identityRepository, never()).physicalDeleteByUserId(anyString());
        verify(userRepository, never()).physicalDeleteByUserId(anyString());
    }

    @Test
    @DisplayName("账号不存在时不清理、不删除")
    void missingUserDoesNothing() {
        when(userRepository.findByUserId("U-X")).thenReturn(Optional.empty());

        assertThrows(RuntimeException.class, () -> service.deleteAccount("U-X", "admin"));
        verify(devicePushAppService, never()).clearEndpointsForUser(anyString());
        verify(identityRepository, never()).physicalDeleteByUserId(anyString());
    }

    @Test
    @DisplayName("批量删除逐账号清空推送端点")
    void deleteAccountsClearsEach() {
        service.deleteAccounts(List.of("U-1", "U-2"), "admin");

        verify(devicePushAppService).clearEndpointsForUser("U-1");
        verify(devicePushAppService).clearEndpointsForUser("U-2");
        verify(identityRepository).physicalDeleteByUserId("U-1");
        verify(identityRepository).physicalDeleteByUserId("U-2");
        verify(userRepository, times(2)).physicalDeleteByUserId(anyString());
    }

    @Test
    @DisplayName("删除账号不影响未传账号的其它路径（回归：无额外仓储写入）")
    void noUnexpectedWrites() {
        when(userRepository.findByUserId("U-1")).thenReturn(Optional.of(new User()));

        service.deleteAccount("U-1", "admin");

        verify(profileRepository, times(1)).physicalDeleteByUserId("U-1");
        verify(credentialRepository, times(1)).physicalDeleteByUserId("U-1");
        verify(identityRepository, times(1)).physicalDeleteByUserId("U-1");
        verify(userRepository, times(1)).physicalDeleteByUserId("U-1");
    }
}
