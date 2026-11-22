package net.hwyz.iov.cloud.sec.ciam.service.bindingticket;

import net.hwyz.iov.cloud.framework.common.exception.BusinessException;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.OAuthAppService;
import net.hwyz.iov.cloud.sec.ciam.service.common.audit.AuditEvent;
import net.hwyz.iov.cloud.sec.ciam.service.common.audit.AuditLogger;
import net.hwyz.iov.cloud.sec.ciam.service.common.exception.CiamErrorCode;
import net.hwyz.iov.cloud.sec.ciam.service.domain.enums.SessionStatus;
import net.hwyz.iov.cloud.sec.ciam.service.domain.gateway.DeviceProofVerifier;
import net.hwyz.iov.cloud.sec.ciam.service.domain.gateway.DeviceTokenRateLimiter;
import net.hwyz.iov.cloud.sec.ciam.service.domain.gateway.LoginTicketConsumer;
import net.hwyz.iov.cloud.sec.ciam.service.domain.gateway.VehicleBindingResolver;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.RefreshToken;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.Session;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.AccessTokenContext;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.DeviceAuthorizationService;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.DeviceSessionDomainService;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.IviSessionDomainService;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.JwtTokenService;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.OAuthAuthorizationService;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.OAuthClientDomainService;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.OidcService;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.RefreshTokenDomainService;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.RefreshTokenRotationResult;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.SessionDomainService;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.TokenClaims;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.UserDomainService;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.config.CiamBindingTicketProperties;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.config.CiamDeviceTokenProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 设备绑定 refresh 续期用例测试（SEC-CIAM-DSN-CR-006 D006-03，A006-03）。
 * <p>
 * 断言：绑定令牌续期必须携带同一车辆的设备令牌；跨设备/跨车辆或缺设备令牌即撤销令牌族并拒绝；
 * 轮换后的 access token 继续携带车辆/绑定关系/设备会话声明；未绑定令牌行为不变。
 */
class BindingTicketRefreshGrantTest {

    private static final String CLIENT_ID = "ivi-capp";
    private static final String VIN = "LSVAA1234567890AB";
    private static final String DEVICE_SESSION_ID = "device-session-1";
    private static final String DEVICE_TOKEN = "jwt-device-token";
    private static final String REFRESH_TOKEN = "raw-refresh-token";

    private OAuthAppService appService;
    private RefreshTokenDomainService refreshTokenDomainService;
    private SessionDomainService sessionDomainService;
    private IviSessionDomainService iviSessionDomainService;
    private JwtTokenService jwtTokenService;
    private AuditLogger auditLogger;

    @BeforeEach
    void setUp() {
        refreshTokenDomainService = mock(RefreshTokenDomainService.class);
        sessionDomainService = mock(SessionDomainService.class);
        iviSessionDomainService = mock(IviSessionDomainService.class);
        jwtTokenService = mock(JwtTokenService.class);
        auditLogger = mock(AuditLogger.class);

        appService = new OAuthAppService(
                mock(OAuthAuthorizationService.class),
                mock(DeviceAuthorizationService.class),
                refreshTokenDomainService,
                jwtTokenService,
                mock(OidcService.class),
                mock(OAuthClientDomainService.class),
                mock(DeviceSessionDomainService.class),
                sessionDomainService,
                mock(DeviceProofVerifier.class),
                mock(VehicleBindingResolver.class),
                mock(DeviceTokenRateLimiter.class),
                mock(LoginTicketConsumer.class),
                iviSessionDomainService,
                mock(UserDomainService.class),
                new CiamDeviceTokenProperties(),
                new CiamBindingTicketProperties(),
                auditLogger);

        when(jwtTokenService.validateAccessToken(DEVICE_TOKEN)).thenReturn(TokenClaims.builder()
                .sub("device:principal-ivi-001")
                .deviceId("IVI-SN-000001")
                .clientId(CLIENT_ID)
                .clientType("IVI")
                .sessionId(DEVICE_SESSION_ID)
                .vehicleId(VIN)
                .build());
        when(jwtTokenService.generateAccessToken(any(AccessTokenContext.class))).thenReturn("jwt-user-token");
        when(sessionDomainService.findBySessionId("session-ivi-1")).thenReturn(Optional.of(Session.builder()
                .sessionId("session-ivi-1")
                .userId("user-001")
                .deviceId("IVI-SN-000001")
                .clientId(CLIENT_ID)
                .clientType("IVI")
                .deviceSessionId(DEVICE_SESSION_ID)
                .bindingRelationId("relation-1")
                .scope("ivi.user.session")
                .sessionStatus(SessionStatus.ACTIVE.getCode())
                .expireTime(Instant.now().plusSeconds(3600))
                .build()));
        when(refreshTokenDomainService.rotate(any(RefreshToken.class), any(Session.class)))
                .thenReturn(new RefreshTokenRotationResult(
                        "new-refresh-token", "user-001", "session-ivi-1", CLIENT_ID,
                        "IVI", "IVI-SN-000001", "ivi.user.session",
                        Instant.now().plusSeconds(3600), DEVICE_SESSION_ID, VIN, "relation-1"));
    }

    private static RefreshToken boundToken() {
        return RefreshToken.builder()
                .refreshTokenId("token-1")
                .userId("user-001")
                .sessionId("session-ivi-1")
                .clientId(CLIENT_ID)
                .deviceSessionId(DEVICE_SESSION_ID)
                .vehicleId(VIN)
                .clientType("IVI")
                .tokenStatus(1)
                .expireTime(Instant.now().plusSeconds(3600))
                .build();
    }

    @Test
    @DisplayName("A006-03：同一车辆续期成功，轮换后的 access token 保留车辆/绑定关系/设备会话声明")
    void refreshWithMatchingDevice() {
        when(refreshTokenDomainService.loadForRotation(REFRESH_TOKEN, CLIENT_ID)).thenReturn(boundToken());
        when(refreshTokenDomainService.isDeviceBindingViolated(any(RefreshToken.class), eq(VIN)))
                .thenReturn(false);

        Map<String, Object> response = appService.handleRefreshTokenGrant(
                REFRESH_TOKEN, CLIENT_ID, DEVICE_TOKEN);

        assertEquals("new-refresh-token", response.get("refresh_token"));
        ArgumentCaptor<AccessTokenContext> captor = ArgumentCaptor.forClass(AccessTokenContext.class);
        verify(jwtTokenService).generateAccessToken(captor.capture());
        AccessTokenContext context = captor.getValue();
        assertEquals("IVI", context.getClientType());
        assertEquals(VIN, context.getVehicleId());
        assertEquals("relation-1", context.getBindingRelationId());
        assertEquals(DEVICE_SESSION_ID, context.getDeviceSessionId());
        assertEquals(3600, context.getTtlSeconds());
        verify(auditLogger).log(argThat((AuditEvent event) -> event.isSuccess()
                && "BINDING_LOGIN".equals(event.getEventType())));
    }

    @Test
    @DisplayName("A006-03：跨车辆/缺设备令牌 → 撤销令牌族 + 701304，不轮换")
    void refreshWithMismatchRevokesFamily() {
        when(refreshTokenDomainService.loadForRotation(REFRESH_TOKEN, CLIENT_ID)).thenReturn(boundToken());
        when(refreshTokenDomainService.isDeviceBindingViolated(any(RefreshToken.class), any()))
                .thenReturn(true);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> appService.handleRefreshTokenGrant(REFRESH_TOKEN, CLIENT_ID, null));

        assertEquals(CiamErrorCode.TOKEN_INVALID, ex.getErrorCode());
        verify(iviSessionDomainService).revokeCompromisedFamily(any(RefreshToken.class));
        verify(refreshTokenDomainService, never()).rotate(any(), any());
    }

    @Test
    @DisplayName("A006-04：会话已失效 → 撤销令牌族 + 701304")
    void refreshWithInactiveSession() {
        when(refreshTokenDomainService.loadForRotation(REFRESH_TOKEN, CLIENT_ID)).thenReturn(boundToken());
        when(refreshTokenDomainService.isDeviceBindingViolated(any(RefreshToken.class), eq(VIN)))
                .thenReturn(false);
        when(sessionDomainService.findBySessionId("session-ivi-1")).thenReturn(Optional.of(Session.builder()
                .sessionId("session-ivi-1")
                .sessionStatus(SessionStatus.INVALID.getCode())
                .expireTime(Instant.now().plusSeconds(3600))
                .build()));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> appService.handleRefreshTokenGrant(REFRESH_TOKEN, CLIENT_ID, DEVICE_TOKEN));

        assertEquals(CiamErrorCode.TOKEN_INVALID, ex.getErrorCode());
        verify(iviSessionDomainService).revokeCompromisedFamily(any(RefreshToken.class));
        verify(refreshTokenDomainService, never()).rotate(any(), any());
    }

    @Test
    @DisplayName("既有手机链路（未绑定设备）续期行为不变：不要求设备令牌")
    void legacyRefreshUnchanged() {
        RefreshToken legacy = RefreshToken.builder()
                .refreshTokenId("token-mobile")
                .userId("user-001")
                .sessionId("session-mobile-1")
                .clientId("ciam-mobile-app")
                .tokenStatus(1)
                .expireTime(Instant.now().plusSeconds(3600))
                .build();
        when(refreshTokenDomainService.loadForRotation(REFRESH_TOKEN, "ciam-mobile-app")).thenReturn(legacy);
        when(refreshTokenDomainService.rotate(eq(legacy), isNull()))
                .thenReturn(new RefreshTokenRotationResult(
                        "new-refresh-token", "user-001", "session-mobile-1", "ciam-mobile-app",
                        null, null, null, legacy.getExpireTime()));

        Map<String, Object> response = appService.handleRefreshTokenGrant(
                REFRESH_TOKEN, "ciam-mobile-app", null);

        assertEquals("new-refresh-token", response.get("refresh_token"));
        verify(iviSessionDomainService, never()).revokeCompromisedFamily(any());
        verifyNoInteractions(auditLogger);
    }
}
