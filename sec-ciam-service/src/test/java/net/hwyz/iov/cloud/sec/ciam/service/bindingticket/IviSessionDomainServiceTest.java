package net.hwyz.iov.cloud.sec.ciam.service.bindingticket;

import net.hwyz.iov.cloud.sec.ciam.service.domain.enums.SessionStatus;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.RefreshToken;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.Session;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.RefreshTokenRepository;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.SessionRepository;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.IviSessionDomainService;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.IviUserSessionCommand;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/**
 * 车机用户会话领域服务测试（SEC-CIAM-DSN-CR-006 D006-04/D006-05，A006-03/A006-04）。
 */
class IviSessionDomainServiceTest {

    private static final String DEVICE_ID = "IVI-SN-000001";
    private static final String DEVICE_SESSION_ID = "device-session-1";

    private SessionRepository sessionRepository;
    private RefreshTokenRepository refreshTokenRepository;
    private IviSessionDomainService service;

    @BeforeEach
    void setUp() {
        sessionRepository = mock(SessionRepository.class);
        refreshTokenRepository = mock(RefreshTokenRepository.class);
        service = new IviSessionDomainService(sessionRepository, refreshTokenRepository);
    }

    private static IviUserSessionCommand command() {
        return IviUserSessionCommand.builder()
                .userId("user-001")
                .clientId("ivi-capp")
                .clientType("IVI")
                .deviceId(DEVICE_ID)
                .deviceSessionId(DEVICE_SESSION_ID)
                .bindingRelationId("relation-1")
                .scope("ivi.user.session")
                .expireTime(Instant.now().plusSeconds(3600))
                .build();
    }

    @Test
    @DisplayName("A006-03：建车机会话写入 IVI 类型与设备会话/绑定关系，同设备旧会话下线并撤销 refresh")
    void openIviSessionClosesPrevious() {
        Session previous = Session.builder()
                .sessionId("session-old")
                .userId("user-001")
                .deviceId(DEVICE_ID)
                .clientType("IVI")
                .sessionStatus(SessionStatus.ACTIVE.getCode())
                .build();
        when(sessionRepository.findByDeviceIdAndClientTypeAndStatus(
                DEVICE_ID, "IVI", SessionStatus.ACTIVE.getCode())).thenReturn(List.of(previous));

        Session created = service.openIviSession(command());

        assertEquals("IVI", created.getClientType());
        assertEquals(DEVICE_SESSION_ID, created.getDeviceSessionId());
        assertEquals("relation-1", created.getBindingRelationId());
        assertEquals(SessionStatus.ACTIVE.getCode(), created.getSessionStatus());

        ArgumentCaptor<Session> updated = ArgumentCaptor.forClass(Session.class);
        verify(sessionRepository).updateBySessionId(updated.capture());
        assertEquals("session-old", updated.getValue().getSessionId());
        assertEquals(SessionStatus.KICKED.getCode(), updated.getValue().getSessionStatus());
        verify(refreshTokenRepository).revokeAllBySessionId("session-old");

        verify(sessionRepository).insert(any(Session.class));
    }

    @Test
    @DisplayName("A006-04：设备会话撤销联动失效关联用户会话并撤销 refresh")
    void invalidateByDeviceSessionId() {
        Session session = Session.builder()
                .sessionId("session-ivi-1")
                .userId("user-001")
                .clientType("IVI")
                .deviceSessionId(DEVICE_SESSION_ID)
                .sessionStatus(SessionStatus.ACTIVE.getCode())
                .build();
        when(sessionRepository.findByDeviceSessionIdAndStatus(
                DEVICE_SESSION_ID, SessionStatus.ACTIVE.getCode())).thenReturn(List.of(session));

        int invalidated = service.invalidateByDeviceSessionId(DEVICE_SESSION_ID,
                IviSessionDomainService.REASON_DEVICE_SESSION_REVOKED);

        assertEquals(1, invalidated);
        ArgumentCaptor<Session> updated = ArgumentCaptor.forClass(Session.class);
        verify(sessionRepository).updateBySessionId(updated.capture());
        assertEquals(SessionStatus.INVALID.getCode(), updated.getValue().getSessionStatus());
        verify(refreshTokenRepository).revokeAllBySessionId("session-ivi-1");
        verify(refreshTokenRepository).revokeAllByDeviceSessionId(DEVICE_SESSION_ID);
    }

    @Test
    @DisplayName("设备会话标识为空 → 不做任何失效")
    void invalidateBlankDeviceSessionNoop() {
        assertEquals(0, service.invalidateByDeviceSessionId(" ", "REVOKED"));
        verifyNoInteractions(sessionRepository);
        verifyNoInteractions(refreshTokenRepository);
    }

    @Test
    @DisplayName("预留能力：按账号+车辆撤销车机会话与 refresh")
    void invalidateByAccountAndVehicle() {
        RefreshToken token = RefreshToken.builder()
                .refreshTokenId("token-1")
                .userId("user-001")
                .sessionId("session-ivi-1")
                .deviceSessionId(DEVICE_SESSION_ID)
                .vehicleId("LSVAA1234567890AB")
                .clientType("IVI")
                .tokenStatus(1)
                .build();
        when(refreshTokenRepository.findActiveByUserIdAndVehicleId("user-001", "LSVAA1234567890AB"))
                .thenReturn(List.of(token));
        when(sessionRepository.findBySessionId("session-ivi-1")).thenReturn(Optional.of(Session.builder()
                .sessionId("session-ivi-1")
                .sessionStatus(SessionStatus.ACTIVE.getCode())
                .build()));

        int invalidated = service.invalidateByAccountAndVehicle("user-001", "LSVAA1234567890AB");

        assertEquals(1, invalidated);
        verify(refreshTokenRepository).revokeAllBySessionId("session-ivi-1");
        verify(refreshTokenRepository).revokeAllByDeviceSessionId(DEVICE_SESSION_ID);
        verify(sessionRepository).updateBySessionId(any(Session.class));
    }

    @Test
    @DisplayName("设备绑定不一致即时撤销：会话失效 + 令牌族撤销")
    void revokeCompromisedFamily() {
        RefreshToken token = RefreshToken.builder()
                .refreshTokenId("token-1")
                .sessionId("session-ivi-1")
                .deviceSessionId(DEVICE_SESSION_ID)
                .clientType("IVI")
                .build();
        when(sessionRepository.findBySessionId("session-ivi-1")).thenReturn(Optional.of(Session.builder()
                .sessionId("session-ivi-1")
                .sessionStatus(SessionStatus.ACTIVE.getCode())
                .build()));
        when(sessionRepository.findByDeviceSessionIdAndStatus(
                DEVICE_SESSION_ID, SessionStatus.ACTIVE.getCode())).thenReturn(List.of());

        service.revokeCompromisedFamily(token);

        verify(refreshTokenRepository).revokeAllBySessionId("session-ivi-1");
        verify(refreshTokenRepository).revokeAllByDeviceSessionId(DEVICE_SESSION_ID);
        verify(sessionRepository).updateBySessionId(any(Session.class));
    }

    @Test
    @DisplayName("撤销前收集活跃设备会话标识（用于联动失效）")
    void collectActiveSessionIdsNotAffected() {
        // 收集逻辑位于 DeviceSessionDomainService，此处仅确保空入参不触发仓储查询
        assertEquals(0, service.invalidateByAccountAndVehicle(null, null));
        verifyNoInteractions(sessionRepository);
    }
}
