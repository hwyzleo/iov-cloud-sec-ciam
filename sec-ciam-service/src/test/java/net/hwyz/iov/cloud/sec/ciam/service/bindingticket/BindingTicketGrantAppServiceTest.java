package net.hwyz.iov.cloud.sec.ciam.service.bindingticket;

import net.hwyz.iov.cloud.framework.common.exception.BusinessException;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.OAuthAppService;
import net.hwyz.iov.cloud.sec.ciam.service.common.audit.AuditEvent;
import net.hwyz.iov.cloud.sec.ciam.service.common.audit.AuditLogger;
import net.hwyz.iov.cloud.sec.ciam.service.common.exception.CiamErrorCode;
import net.hwyz.iov.cloud.sec.ciam.service.domain.enums.SessionStatus;
import net.hwyz.iov.cloud.sec.ciam.service.domain.enums.UserStatus;
import net.hwyz.iov.cloud.sec.ciam.service.domain.gateway.DeviceProofVerifier;
import net.hwyz.iov.cloud.sec.ciam.service.domain.gateway.DeviceTokenRateLimiter;
import net.hwyz.iov.cloud.sec.ciam.service.domain.gateway.LoginTicketConsumer;
import net.hwyz.iov.cloud.sec.ciam.service.domain.gateway.LoginTicketFact;
import net.hwyz.iov.cloud.sec.ciam.service.domain.gateway.VehicleBindingResolver;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.OAuthClient;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.RefreshToken;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.Session;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.User;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.AccessTokenContext;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.DeviceAuthorizationService;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.DeviceSessionDomainService;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.IviSessionDomainService;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.IviUserSessionCommand;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.JwtTokenService;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.OAuthAuthorizationService;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.OAuthClientDomainService;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.OidcService;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.RefreshTokenDomainService;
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
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 车机绑定票据换用户令牌用例测试（SEC-CIAM-DSN-CR-006 D006-02～D006-04，A006-01/A006-06）。
 * <p>
 * 外部依赖（TSP 票据消费 / 限流 / 账号仓储）使用桩，断言：校验顺序、错误码映射、
 * fail-closed、会话与令牌声明的绑定事实、以及“任一失败一律不签发”。
 */
class BindingTicketGrantAppServiceTest {

    private static final String CLIENT_ID = "ivi-capp";
    private static final String DEVICE_TOKEN = "jwt-device-token";
    private static final String TICKET = "ticket-raw-value";
    private static final String ACCOUNT_ID = "user-001";
    private static final String VIN = "LSVAA1234567890AB";
    private static final String DEVICE_ID = "IVI-SN-000001";
    private static final String DEVICE_SESSION_ID = "device-session-1";
    private static final String RELATION_ID = "relation-1";
    private static final String IVI_SCOPE = "ivi.user.session";

    private OAuthAppService appService;
    private OAuthClientDomainService clientDomainService;
    private JwtTokenService jwtTokenService;
    private RefreshTokenDomainService refreshTokenDomainService;
    private IviSessionDomainService iviSessionDomainService;
    private UserDomainService userDomainService;
    private LoginTicketConsumer loginTicketConsumer;
    private DeviceTokenRateLimiter rateLimiter;
    private AuditLogger auditLogger;
    private CiamBindingTicketProperties properties;

    @BeforeEach
    void setUp() {
        clientDomainService = mock(OAuthClientDomainService.class);
        jwtTokenService = mock(JwtTokenService.class);
        refreshTokenDomainService = mock(RefreshTokenDomainService.class);
        iviSessionDomainService = mock(IviSessionDomainService.class);
        userDomainService = mock(UserDomainService.class);
        loginTicketConsumer = mock(LoginTicketConsumer.class);
        rateLimiter = mock(DeviceTokenRateLimiter.class);
        auditLogger = mock(AuditLogger.class);

        properties = new CiamBindingTicketProperties();
        properties.setEnabled(true);

        appService = new OAuthAppService(
                mock(OAuthAuthorizationService.class),
                mock(DeviceAuthorizationService.class),
                refreshTokenDomainService,
                jwtTokenService,
                mock(OidcService.class),
                clientDomainService,
                mock(DeviceSessionDomainService.class),
                mock(SessionDomainService.class),
                mock(DeviceProofVerifier.class),
                mock(VehicleBindingResolver.class),
                rateLimiter,
                loginTicketConsumer,
                iviSessionDomainService,
                userDomainService,
                new CiamDeviceTokenProperties(),
                properties,
                auditLogger);

        when(clientDomainService.requireDeviceTokenClient(eq(CLIENT_ID), anyCollection(), anyString()))
                .thenReturn(OAuthClient.builder()
                        .clientId(CLIENT_ID)
                        .clientType("public")
                        .clientStatus(1)
                        .grantTypes("urn:openiov:params:oauth:grant-type:device-identity,"
                                + "urn:openiov:params:oauth:grant-type:binding-ticket")
                        .scopes("vehicle.activation vehicle.privacy.report " + IVI_SCOPE)
                        .build());
        when(rateLimiter.tryAcquire(anyString(), anyString())).thenReturn(DeviceTokenRateLimiter.Result.ALLOWED);
        when(jwtTokenService.validateAccessToken(DEVICE_TOKEN)).thenReturn(deviceClaims());
        when(jwtTokenService.generateAccessToken(any(AccessTokenContext.class))).thenReturn("jwt-user-token");
        when(loginTicketConsumer.consume(TICKET)).thenReturn(consumedTicket());
        when(userDomainService.findByUserId(ACCOUNT_ID))
                .thenReturn(Optional.of(User.builder().userId(ACCOUNT_ID)
                        .userStatus(UserStatus.ACTIVE.getCode()).build()));
        when(iviSessionDomainService.openIviSession(any(IviUserSessionCommand.class)))
                .thenAnswer(invocation -> {
                    IviUserSessionCommand command = invocation.getArgument(0);
                    return Session.builder()
                            .sessionId("session-ivi-1")
                            .userId(command.getUserId())
                            .deviceId(command.getDeviceId())
                            .clientId(command.getClientId())
                            .clientType(command.getClientType())
                            .deviceSessionId(command.getDeviceSessionId())
                            .bindingRelationId(command.getBindingRelationId())
                            .scope(command.getScope())
                            .sessionStatus(SessionStatus.ACTIVE.getCode())
                            .expireTime(command.getExpireTime())
                            .build();
                });
        when(refreshTokenDomainService.issueRefreshToken(anyString(), anyString(), anyString(),
                any(Instant.class), anyString(), anyString(), anyString())).thenReturn("raw-refresh-token");
    }

    private static TokenClaims deviceClaims() {
        return TokenClaims.builder()
                .sub("device:principal-ivi-001")
                .deviceId(DEVICE_ID)
                .clientId(CLIENT_ID)
                .clientType("IVI")
                .scope("vehicle.activation")
                .sessionId(DEVICE_SESSION_ID)
                .vehicleId(VIN)
                .build();
    }

    private static LoginTicketFact consumedTicket() {
        return LoginTicketFact.builder()
                .state(LoginTicketFact.State.CONSUMED)
                .accountId(ACCOUNT_ID)
                .vin(VIN)
                .sessionId("activation-session-1")
                .bindingOperationId("binding-op-1")
                .relationId(RELATION_ID)
                .expiresAt(Instant.now().plusSeconds(180))
                .build();
    }

    private Map<String, Object> issue() {
        return appService.handleBindingTicketGrant(DEVICE_TOKEN, CLIENT_ID, TICKET);
    }

    @Test
    @DisplayName("A006-01/A006-02：有效票据换令牌成功，响应含 refresh_token/vehicle_id/client_type，scope 为最小集合")
    void issueSucceeds() {
        Map<String, Object> response = issue();

        assertEquals("jwt-user-token", response.get("access_token"));
        assertEquals("Bearer", response.get("token_type"));
        assertEquals(3600, response.get("expires_in"));
        assertEquals("raw-refresh-token", response.get("refresh_token"));
        assertEquals(IVI_SCOPE, response.get("scope"));
        assertEquals(VIN, response.get("vehicle_id"));
        assertEquals("IVI", response.get("client_type"));

        ArgumentCaptor<IviUserSessionCommand> sessionCaptor =
                ArgumentCaptor.forClass(IviUserSessionCommand.class);
        verify(iviSessionDomainService).openIviSession(sessionCaptor.capture());
        IviUserSessionCommand command = sessionCaptor.getValue();
        assertEquals(ACCOUNT_ID, command.getUserId());
        assertEquals("IVI", command.getClientType());
        assertEquals(DEVICE_ID, command.getDeviceId());
        assertEquals(DEVICE_SESSION_ID, command.getDeviceSessionId());
        assertEquals(RELATION_ID, command.getBindingRelationId());
        assertEquals(IVI_SCOPE, command.getScope());

        ArgumentCaptor<AccessTokenContext> tokenCaptor = ArgumentCaptor.forClass(AccessTokenContext.class);
        verify(jwtTokenService).generateAccessToken(tokenCaptor.capture());
        AccessTokenContext context = tokenCaptor.getValue();
        assertEquals(ACCOUNT_ID, context.getUserId());
        assertNull(context.getSubject(), "用户令牌 sub 必须为账号，不得为 device: 主体");
        assertEquals("IVI", context.getClientType());
        assertEquals(VIN, context.getVehicleId());
        assertEquals(RELATION_ID, context.getBindingRelationId());
        assertEquals(DEVICE_SESSION_ID, context.getDeviceSessionId());
        assertEquals(3600, context.getTtlSeconds());

        verify(refreshTokenDomainService).issueRefreshToken(
                eq(ACCOUNT_ID), eq("session-ivi-1"), eq(CLIENT_ID), any(Instant.class),
                eq(DEVICE_SESSION_ID), eq(VIN), eq("IVI"));
        verify(auditLogger).log(argThat((AuditEvent event) -> event.isSuccess()
                && "BINDING_LOGIN".equals(event.getEventType())));
    }

    @Test
    @DisplayName("开关关闭 → 701330，且不消费票据")
    void disabledRejected() {
        properties.setEnabled(false);

        BusinessException ex = assertThrows(BusinessException.class, this::issue);

        assertEquals(CiamErrorCode.DEVICE_GRANT_NOT_ALLOWED, ex.getErrorCode());
        verifyNoInteractions(loginTicketConsumer);
        verify(iviSessionDomainService, never()).openIviSession(any());
    }

    @Test
    @DisplayName("客户端不在白名单/未登记 grant → 701330，且不消费票据")
    void clientNotAllowedRejected() {
        when(clientDomainService.requireDeviceTokenClient(eq(CLIENT_ID), anyCollection(), anyString()))
                .thenThrow(new BusinessException(CiamErrorCode.DEVICE_GRANT_NOT_ALLOWED));

        BusinessException ex = assertThrows(BusinessException.class, this::issue);

        assertEquals(CiamErrorCode.DEVICE_GRANT_NOT_ALLOWED, ex.getErrorCode());
        verifyNoInteractions(loginTicketConsumer);
    }

    @Test
    @DisplayName("缺少设备令牌 → 701304，且不消费票据")
    void missingDeviceTokenRejected() {
        BusinessException ex = assertThrows(BusinessException.class,
                () -> appService.handleBindingTicketGrant(" ", CLIENT_ID, TICKET));

        assertEquals(CiamErrorCode.TOKEN_INVALID, ex.getErrorCode());
        verifyNoInteractions(loginTicketConsumer);
    }

    @Test
    @DisplayName("用户令牌冒充设备令牌（sub 无 device: 前缀）→ 701304，且不消费票据")
    void userTokenRejected() {
        TokenClaims userClaims = TokenClaims.builder()
                .sub(ACCOUNT_ID)
                .deviceId(DEVICE_ID)
                .clientId(CLIENT_ID)
                .clientType("IVI")
                .sessionId("session-mobile-1")
                .vehicleId(VIN)
                .build();
        when(jwtTokenService.validateAccessToken(DEVICE_TOKEN)).thenReturn(userClaims);

        BusinessException ex = assertThrows(BusinessException.class, this::issue);

        assertEquals(CiamErrorCode.TOKEN_INVALID, ex.getErrorCode());
        verifyNoInteractions(loginTicketConsumer);
    }

    @Test
    @DisplayName("设备令牌 client_type 非 IVI → 701304")
    void nonIviDeviceTokenRejected() {
        TokenClaims claims = TokenClaims.builder()
                .sub("device:principal-ivi-001")
                .deviceId(DEVICE_ID)
                .clientId(CLIENT_ID)
                .clientType("TBOX")
                .sessionId(DEVICE_SESSION_ID)
                .vehicleId(VIN)
                .build();
        when(jwtTokenService.validateAccessToken(DEVICE_TOKEN)).thenReturn(claims);

        BusinessException ex = assertThrows(BusinessException.class, this::issue);

        assertEquals(CiamErrorCode.TOKEN_INVALID, ex.getErrorCode());
        verifyNoInteractions(loginTicketConsumer);
    }

    @Test
    @DisplayName("设备令牌缺 vehicle_id → 701304，且不消费票据")
    void missingVehicleClaimRejected() {
        TokenClaims claims = TokenClaims.builder()
                .sub("device:principal-ivi-001")
                .deviceId(DEVICE_ID)
                .clientId(CLIENT_ID)
                .clientType("IVI")
                .sessionId(DEVICE_SESSION_ID)
                .build();
        when(jwtTokenService.validateAccessToken(DEVICE_TOKEN)).thenReturn(claims);

        BusinessException ex = assertThrows(BusinessException.class, this::issue);

        assertEquals(CiamErrorCode.TOKEN_INVALID, ex.getErrorCode());
        verifyNoInteractions(loginTicketConsumer);
    }

    @Test
    @DisplayName("设备令牌与请求 client_id 不一致 → 701304")
    void clientMismatchRejected() {
        TokenClaims claims = TokenClaims.builder()
                .sub("device:principal-ivi-001")
                .deviceId(DEVICE_ID)
                .clientId("other-capp")
                .clientType("IVI")
                .sessionId(DEVICE_SESSION_ID)
                .vehicleId(VIN)
                .build();
        when(jwtTokenService.validateAccessToken(DEVICE_TOKEN)).thenReturn(claims);

        BusinessException ex = assertThrows(BusinessException.class, this::issue);

        assertEquals(CiamErrorCode.TOKEN_INVALID, ex.getErrorCode());
        verifyNoInteractions(loginTicketConsumer);
    }

    @Test
    @DisplayName("限流命中 → 701003，且不消费票据")
    void rateLimitedRejected() {
        when(rateLimiter.tryAcquire(anyString(), anyString()))
                .thenReturn(DeviceTokenRateLimiter.Result.LIMITED);

        BusinessException ex = assertThrows(BusinessException.class, this::issue);

        assertEquals(CiamErrorCode.RATE_LIMITED, ex.getErrorCode());
        verifyNoInteractions(loginTicketConsumer);
    }

    @Test
    @DisplayName("票据无效 → 701332")
    void ticketInvalid() {
        when(loginTicketConsumer.consume(TICKET))
                .thenReturn(LoginTicketFact.rejected(LoginTicketFact.State.INVALID));

        BusinessException ex = assertThrows(BusinessException.class, this::issue);

        assertEquals(CiamErrorCode.LOGIN_TICKET_INVALID, ex.getErrorCode());
        verify(iviSessionDomainService, never()).openIviSession(any());
        verify(auditLogger).log(argThat((AuditEvent event) -> !event.isSuccess()
                && "701332".equals(event.getResponseCode())));
    }

    @Test
    @DisplayName("票据已消费 → 701333")
    void ticketConsumed() {
        when(loginTicketConsumer.consume(TICKET))
                .thenReturn(LoginTicketFact.rejected(LoginTicketFact.State.ALREADY_CONSUMED));

        BusinessException ex = assertThrows(BusinessException.class, this::issue);

        assertEquals(CiamErrorCode.LOGIN_TICKET_ALREADY_CONSUMED, ex.getErrorCode());
    }

    @Test
    @DisplayName("票据过期 → 701334")
    void ticketExpired() {
        when(loginTicketConsumer.consume(TICKET))
                .thenReturn(LoginTicketFact.rejected(LoginTicketFact.State.EXPIRED));

        BusinessException ex = assertThrows(BusinessException.class, this::issue);

        assertEquals(CiamErrorCode.LOGIN_TICKET_EXPIRED, ex.getErrorCode());
    }

    @Test
    @DisplayName("票据服务不可用 → 701336（fail-closed，不降级签发）")
    void ticketServiceUnavailable() {
        when(loginTicketConsumer.consume(TICKET)).thenReturn(LoginTicketFact.unavailable());

        BusinessException ex = assertThrows(BusinessException.class, this::issue);

        assertEquals(CiamErrorCode.LOGIN_TICKET_SERVICE_UNAVAILABLE, ex.getErrorCode());
        verify(iviSessionDomainService, never()).openIviSession(any());
        verifyNoInteractions(refreshTokenDomainService);
    }

    @Test
    @DisplayName("票据响应缺少绑定事实（relationId 缺失）→ 701336")
    void ticketFactIncomplete() {
        when(loginTicketConsumer.consume(TICKET)).thenReturn(LoginTicketFact.builder()
                .state(LoginTicketFact.State.CONSUMED)
                .accountId(ACCOUNT_ID)
                .vin(VIN)
                .sessionId("activation-session-1")
                .bindingOperationId("binding-op-1")
                .build());

        BusinessException ex = assertThrows(BusinessException.class, this::issue);

        assertEquals(CiamErrorCode.LOGIN_TICKET_SERVICE_UNAVAILABLE, ex.getErrorCode());
    }

    @Test
    @DisplayName("票据车辆与设备令牌 vehicle_id 不一致 → 701335，且不建会话")
    void vehicleMismatchRejected() {
        when(loginTicketConsumer.consume(TICKET)).thenReturn(LoginTicketFact.builder()
                .state(LoginTicketFact.State.CONSUMED)
                .accountId(ACCOUNT_ID)
                .vin("LSVAA00000000000")
                .sessionId("activation-session-1")
                .bindingOperationId("binding-op-1")
                .relationId(RELATION_ID)
                .build());

        BusinessException ex = assertThrows(BusinessException.class, this::issue);

        assertEquals(CiamErrorCode.LOGIN_TICKET_MISMATCH, ex.getErrorCode());
        verify(iviSessionDomainService, never()).openIviSession(any());
        verifyNoInteractions(refreshTokenDomainService);
    }

    @Test
    @DisplayName("账号锁定 → 701103；账号禁用 → 701104；不存在 → 701101")
    void accountStateRejected() {
        when(userDomainService.findByUserId(ACCOUNT_ID))
                .thenReturn(Optional.of(User.builder().userId(ACCOUNT_ID)
                        .userStatus(UserStatus.LOCKED.getCode()).build()));
        BusinessException locked = assertThrows(BusinessException.class, this::issue);
        assertEquals(CiamErrorCode.ACCOUNT_LOCKED, locked.getErrorCode());

        when(userDomainService.findByUserId(ACCOUNT_ID))
                .thenReturn(Optional.of(User.builder().userId(ACCOUNT_ID)
                        .userStatus(UserStatus.DISABLED.getCode()).build()));
        BusinessException disabled = assertThrows(BusinessException.class, this::issue);
        assertEquals(CiamErrorCode.ACCOUNT_DISABLED, disabled.getErrorCode());

        when(userDomainService.findByUserId(ACCOUNT_ID)).thenReturn(Optional.empty());
        BusinessException notFound = assertThrows(BusinessException.class, this::issue);
        assertEquals(CiamErrorCode.USER_NOT_FOUND, notFound.getErrorCode());

        verify(iviSessionDomainService, never()).openIviSession(any());
    }

    @Test
    @DisplayName("客户端未登记 ivi.user.session → 701317（不隐式放大 scope）")
    void userScopeNotRegisteredRejected() {
        when(clientDomainService.requireDeviceTokenClient(eq(CLIENT_ID), anyCollection(), anyString()))
                .thenReturn(OAuthClient.builder()
                        .clientId(CLIENT_ID)
                        .clientType("public")
                        .clientStatus(1)
                        .grantTypes("urn:openiov:params:oauth:grant-type:binding-ticket")
                        .scopes("vehicle.activation vehicle.privacy.report")
                        .build());

        BusinessException ex = assertThrows(BusinessException.class, this::issue);

        assertEquals(CiamErrorCode.SCOPE_EXCEEDED, ex.getErrorCode());
        verify(iviSessionDomainService, never()).openIviSession(any());
    }

    @Test
    @DisplayName("A006-06：票据为空 → 701001，且不调用 TSP")
    void blankTicketRejected() {
        BusinessException ex = assertThrows(BusinessException.class,
                () -> appService.handleBindingTicketGrant(DEVICE_TOKEN, CLIENT_ID, "  "));

        assertEquals(CiamErrorCode.INVALID_PARAM, ex.getErrorCode());
        verifyNoInteractions(loginTicketConsumer);
    }

    @Test
    @DisplayName("请求体自报字段不参与签发：user/vehicle 仅取票据事实与设备令牌声明")
    void selfReportedFieldsIgnored() {
        Map<String, Object> response = issue();

        assertEquals(VIN, response.get("vehicle_id"));
        verify(userDomainService).findByUserId(ACCOUNT_ID);
        verify(userDomainService, never()).findByUserId("user-hacked");
    }
}
