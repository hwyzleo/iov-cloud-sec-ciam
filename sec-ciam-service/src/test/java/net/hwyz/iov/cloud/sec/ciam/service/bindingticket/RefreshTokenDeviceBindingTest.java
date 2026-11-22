package net.hwyz.iov.cloud.sec.ciam.service.bindingticket;

import net.hwyz.iov.cloud.sec.ciam.service.domain.model.RefreshToken;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.Session;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.RefreshTokenRepository;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.RefreshTokenDomainService;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.RefreshTokenRotationResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/**
 * 设备绑定 refresh token 测试（SEC-CIAM-DSN-CR-006 D006-03，A006-03）。
 * <p>
 * 断言：绑定期签发落库绑定列、轮换继承绑定、续期设备维度一致性判定，
 * 以及既有（未绑定）令牌行为不变。
 */
class RefreshTokenDeviceBindingTest {

    private static final String VIN = "LSVAA1234567890AB";
    private static final String DEVICE_SESSION_ID = "device-session-1";

    private RefreshTokenRepository repository;
    private RefreshTokenDomainService service;

    @BeforeEach
    void setUp() {
        repository = mock(RefreshTokenRepository.class);
        service = new RefreshTokenDomainService(repository);
    }

    @Test
    @DisplayName("绑定签发：device_session_id/vehicle_id/client_type 落库")
    void issueBoundTokenPersistsBinding() {
        String raw = service.issueRefreshToken("user-001", "session-1", "ivi-capp",
                Instant.now().plusSeconds(3600), DEVICE_SESSION_ID, VIN, "IVI");

        assertNotNull(raw);
        ArgumentCaptor<RefreshToken> captor = ArgumentCaptor.forClass(RefreshToken.class);
        verify(repository).insert(captor.capture());
        RefreshToken saved = captor.getValue();
        assertEquals(DEVICE_SESSION_ID, saved.getDeviceSessionId());
        assertEquals(VIN, saved.getVehicleId());
        assertEquals("IVI", saved.getClientType());
        assertEquals("user-001", saved.getUserId());
    }

    @Test
    @DisplayName("既有签发入口（无绑定参数）落库绑定列为 null，行为不变")
    void issueLegacyTokenHasNoBinding() {
        service.issueRefreshToken("user-001", "session-1", "ciam-mobile-app",
                Instant.now().plusSeconds(3600));

        ArgumentCaptor<RefreshToken> captor = ArgumentCaptor.forClass(RefreshToken.class);
        verify(repository).insert(captor.capture());
        assertNull(captor.getValue().getDeviceSessionId());
        assertNull(captor.getValue().getVehicleId());
        assertNull(captor.getValue().getClientType());
    }

    @Test
    @DisplayName("轮换：子令牌继承设备绑定，access token 上下文从会话补 binding_relation_id")
    void rotateInheritsBinding() {
        RefreshToken current = RefreshToken.builder()
                .refreshTokenId("token-1")
                .userId("user-001")
                .sessionId("session-1")
                .clientId("ivi-capp")
                .deviceSessionId(DEVICE_SESSION_ID)
                .vehicleId(VIN)
                .clientType("IVI")
                .tokenStatus(1)
                .expireTime(Instant.now().plusSeconds(3600))
                .build();
        when(repository.compareAndSetActiveToRotated(anyString(), any(Instant.class))).thenReturn(1);

        Session session = Session.builder()
                .sessionId("session-1")
                .userId("user-001")
                .deviceId("IVI-SN-000001")
                .clientId("ivi-capp")
                .clientType("IVI")
                .deviceSessionId(DEVICE_SESSION_ID)
                .bindingRelationId("relation-1")
                .scope("ivi.user.session")
                .sessionStatus(1)
                .expireTime(current.getExpireTime())
                .build();

        RefreshTokenRotationResult result = service.rotate(current, session);

        ArgumentCaptor<RefreshToken> captor = ArgumentCaptor.forClass(RefreshToken.class);
        verify(repository).insert(captor.capture());
        RefreshToken child = captor.getValue();
        assertEquals(DEVICE_SESSION_ID, child.getDeviceSessionId());
        assertEquals(VIN, child.getVehicleId());
        assertEquals("IVI", child.getClientType());
        assertEquals(current.getRefreshTokenId(), child.getParentTokenId());

        assertEquals(DEVICE_SESSION_ID, result.getDeviceSessionId());
        assertEquals(VIN, result.getVehicleId());
        assertEquals("relation-1", result.getBindingRelationId());
        assertEquals("IVI", result.getClientType());
        assertEquals(current.getExpireTime(), result.getExpireTime());
    }

    @Test
    @DisplayName("设备维度校验：未绑定令牌不受影响；绑定令牌缺车辆/车辆不一致即违规")
    void deviceBindingViolation() {
        RefreshToken legacy = RefreshToken.builder().clientType(null).build();
        assertFalse(service.isDeviceBindingViolated(legacy, null));
        assertFalse(service.isDeviceBindingViolated(legacy, "LSVAA00000000000"));

        RefreshToken bound = RefreshToken.builder().clientType("IVI").vehicleId(VIN).build();
        assertFalse(service.isDeviceBindingViolated(bound, VIN));
        assertTrue(service.isDeviceBindingViolated(bound, null), "未携带设备令牌必须拒绝");
        assertTrue(service.isDeviceBindingViolated(bound, "LSVAA00000000000"), "跨车辆必须拒绝");

        RefreshToken boundWithoutVehicle = RefreshToken.builder().clientType("IVI").build();
        assertTrue(service.isDeviceBindingViolated(boundWithoutVehicle, VIN));
    }
}
