package net.hwyz.iov.cloud.sec.ciam.service.devicetoken;

import net.hwyz.iov.cloud.framework.common.exception.BusinessException;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.OAuthAppService;
import net.hwyz.iov.cloud.sec.ciam.service.common.audit.AuditEvent;
import net.hwyz.iov.cloud.sec.ciam.service.common.audit.AuditLogger;
import net.hwyz.iov.cloud.sec.ciam.service.common.exception.CiamErrorCode;
import net.hwyz.iov.cloud.sec.ciam.service.domain.gateway.DeviceProofVerification;
import net.hwyz.iov.cloud.sec.ciam.service.domain.gateway.DeviceProofVerifier;
import net.hwyz.iov.cloud.sec.ciam.service.domain.gateway.DeviceTokenRateLimiter;
import net.hwyz.iov.cloud.sec.ciam.service.domain.gateway.LoginTicketConsumer;
import net.hwyz.iov.cloud.sec.ciam.service.domain.gateway.VehicleBindingFact;
import net.hwyz.iov.cloud.sec.ciam.service.domain.gateway.VehicleBindingResolver;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.DeviceSession;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.OAuthClient;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.*;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.config.CiamBindingTicketProperties;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.config.CiamDeviceTokenProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 设备身份令牌签发用例测试（SEC-CIAM-DSN-CR-005 §10.4，TC005-01～TC005-08）。
 * <p>
 * 外部依赖（VIAM 证明校验 / VMD 绑定查询 / 限流）使用端口桩，
 * 断言错误码映射、fail-closed、无 refresh_token、以及断言的认证上下文。
 */
class DeviceTokenGrantAppServiceTest {

    private static final String CLIENT_ID = "ivi-capp";
    private static final String PRINCIPAL = "principal-ivi-001";
    private static final String DEVICE_SN = "IVI-SN-000001";
    private static final String VIN = "LSVAA1234567890AB";
    private static final String NONCE = "nonce-0123456789abcdef";

    private OAuthAppService appService;
    private OAuthAuthorizationService oAuthAuthorizationService;
    private OAuthClientDomainService clientDomainService;
    private DeviceSessionDomainService deviceSessionDomainService;
    private DeviceProofVerifier deviceProofVerifier;
    private VehicleBindingResolver vehicleBindingResolver;
    private DeviceTokenRateLimiter rateLimiter;
    private JwtTokenService jwtTokenService;
    private AuditLogger auditLogger;
    private CiamDeviceTokenProperties properties;

    @BeforeEach
    void setUp() {
        oAuthAuthorizationService = mock(OAuthAuthorizationService.class);
        clientDomainService = mock(OAuthClientDomainService.class);
        deviceSessionDomainService = mock(DeviceSessionDomainService.class);
        deviceProofVerifier = mock(DeviceProofVerifier.class);
        vehicleBindingResolver = mock(VehicleBindingResolver.class);
        rateLimiter = mock(DeviceTokenRateLimiter.class);
        jwtTokenService = mock(JwtTokenService.class);
        auditLogger = mock(AuditLogger.class);

        properties = new CiamDeviceTokenProperties();
        appService = new OAuthAppService(
                oAuthAuthorizationService,
                mock(DeviceAuthorizationService.class),
                mock(RefreshTokenDomainService.class),
                jwtTokenService,
                mock(OidcService.class),
                clientDomainService,
                deviceSessionDomainService,
                mock(SessionDomainService.class),
                deviceProofVerifier,
                vehicleBindingResolver,
                rateLimiter,
                mock(LoginTicketConsumer.class),
                mock(IviSessionDomainService.class),
                mock(UserDomainService.class),
                properties,
                new CiamBindingTicketProperties(),
                auditLogger);

        when(clientDomainService.requireDeviceTokenClient(eq(CLIENT_ID), anyCollection(), anyString()))
                .thenReturn(OAuthClient.builder()
                        .clientId(CLIENT_ID)
                        .clientType("public")
                        .clientStatus(1)
                        .grantTypes("urn:openiov:params:oauth:grant-type:device-identity")
                        .scopes("vehicle.activation vehicle.privacy.report")
                        .build());
        when(deviceProofVerifier.verify(any(), anyString(), anyString(), anyString()))
                .thenReturn(validProof(DEVICE_SN, "ACTIVE"));
        when(vehicleBindingResolver.resolve(eq(DEVICE_SN), anyString()))
                .thenReturn(VehicleBindingFact.builder()
                        .state(VehicleBindingFact.State.BOUND).vin(VIN).factRef("fact").build());
        when(rateLimiter.tryAcquire(anyString(), anyString())).thenReturn(DeviceTokenRateLimiter.Result.ALLOWED);
        when(deviceSessionDomainService.issue(any(DeviceTokenIssueCommand.class)))
                .thenReturn(DeviceSession.builder()
                        .sessionId("session-device-1")
                        .clientType("IVI")
                        .scope("vehicle.activation")
                        .vehicleId(VIN)
                        .expireTime(Instant.now().plusSeconds(900))
                        .build());
        when(jwtTokenService.generateAccessToken(any(AccessTokenContext.class))).thenReturn("jwt-device-token");
    }

    private static DeviceProofVerification validProof(String deviceSn, String deviceStatus) {
        return DeviceProofVerification.builder()
                .valid(true)
                .devicePrincipal(PRINCIPAL)
                .deviceSn(deviceSn)
                .deviceStatus(deviceStatus)
                .reasonCode("PROOF_VALID")
                .verifiedAt(Instant.now())
                .build();
    }

    private static DeviceProofVerification rejected(String reasonCode) {
        return DeviceProofVerification.builder()
                .valid(false)
                .reasonCode(reasonCode)
                .verifiedAt(Instant.now())
                .build();
    }

    private Map<String, Object> issue(String proofType) {
        return appService.handleDeviceIdentityGrant(
                CLIENT_ID, "request-device-id", proofType, "cHJvb2Y=", NONCE, "vehicle.activation");
    }

    // ---- TC005-01 ----

    @Test
    @DisplayName("TC005-01：有效证明 + 有效绑定 → 签发令牌，IVI/VIN 来自服务端，无 refresh_token")
    void issueSuccessfully() {
        Map<String, Object> response = issue("MTLS_CERT");

        assertEquals("jwt-device-token", response.get("access_token"));
        assertEquals("Bearer", response.get("token_type"));
        assertEquals(900, response.get("expires_in"));
        assertEquals("vehicle.activation", response.get("scope"));
        assertEquals("session-device-1", response.get("session_id"));
        assertFalse(response.containsKey("refresh_token"), "设备令牌不得下发 refresh_token");

        verify(deviceSessionDomainService).issue(argThat(command ->
                DEVICE_SN.equals(command.getDeviceId())
                        && "IVI".equals(command.getClientType())
                        && VIN.equals(command.getVehicleId())
                        && PRINCIPAL.equals(command.getDevicePrincipal())
                        && "MTLS_CERT".equals(command.getProofType())
                        && 64 == command.getProofDigest().length()));
        verify(jwtTokenService).generateAccessToken(argThat(context ->
                ("device:" + PRINCIPAL).equals(context.getSubject())
                        && "IVI".equals(context.getClientType())
                        && VIN.equals(context.getVehicleId())
                        && DEVICE_SN.equals(context.getDeviceId())
                        && "session-device-1".equals(context.getSessionId())
                        && 900 == context.getTtlSeconds()));
    }

    // ---- TC005-02 ----

    @Test
    @DisplayName("TC005-02：MTLS_CERT 缺 device_id 时以 VIAM deviceSn 作为服务端设备标识")
    void deviceIdResolvedFromViamWhenAbsent() {
        appService.handleDeviceIdentityGrant(CLIENT_ID, null, "MTLS_CERT", "cHJvb2Y=", NONCE, null);

        verify(deviceSessionDomainService).issue(argThat(command -> DEVICE_SN.equals(command.getDeviceId())));
    }

    @Test
    @DisplayName("TC005-02：KEY_SIGNATURE 缺 device_id → 参数错误，不调用外部依赖")
    void keySignatureRequiresDeviceId() {
        BusinessException ex = assertThrows(BusinessException.class, () ->
                appService.handleDeviceIdentityGrant(CLIENT_ID, null, "KEY_SIGNATURE", "cHJvb2Y=", NONCE, null));

        assertEquals(CiamErrorCode.INVALID_PARAM, ex.getErrorCode());
        verifyNoInteractions(deviceProofVerifier, vehicleBindingResolver, deviceSessionDomainService);
    }

    @Test
    @DisplayName("TC005-02：非 MTLS_CERT/KEY_SIGNATURE 的证明类型 → 参数错误")
    void unsupportedProofTypeRejected() {
        BusinessException ex = assertThrows(BusinessException.class, () -> issue("MAGIC_PROOF"));
        assertEquals(CiamErrorCode.INVALID_PARAM, ex.getErrorCode());
    }

    @Test
    @DisplayName("TC005-02：nonce 长度非法 → 参数错误")
    void shortNonceRejected() {
        BusinessException ex = assertThrows(BusinessException.class, () ->
                appService.handleDeviceIdentityGrant(CLIENT_ID, "d-1", "MTLS_CERT", "cHJvb2Y=", "short", null));
        assertEquals(CiamErrorCode.INVALID_PARAM, ex.getErrorCode());
    }

    // ---- TC005-03 ----

    @Test
    @DisplayName("TC005-03：证明无效 → 701325，不建会话")
    void invalidProofRejected() {
        when(deviceProofVerifier.verify(any(), anyString(), anyString(), anyString()))
                .thenReturn(rejected("PROOF_INVALID"));

        BusinessException ex = assertThrows(BusinessException.class, () -> issue("MTLS_CERT"));
        assertEquals(CiamErrorCode.DEVICE_PROOF_INVALID, ex.getErrorCode());
        verifyNoInteractions(vehicleBindingResolver, deviceSessionDomainService);
    }

    @Test
    @DisplayName("TC005-03：设备阻断/退役（VIAM 主体不可用）→ 701328")
    void subjectUnavailableRejected() {
        when(deviceProofVerifier.verify(any(), anyString(), anyString(), anyString()))
                .thenReturn(rejected("SUBJECT_UNAVAILABLE"));

        BusinessException ex = assertThrows(BusinessException.class, () -> issue("MTLS_CERT"));
        assertEquals(CiamErrorCode.DEVICE_DISABLED, ex.getErrorCode());
    }

    @Test
    @DisplayName("TC005-03：VIAM 返回 valid 但设备状态 BLOCKED → 701328（纵深防御）")
    void blockedDeviceStatusRejectedEvenIfValid() {
        when(deviceProofVerifier.verify(any(), anyString(), anyString(), anyString()))
                .thenReturn(validProof(DEVICE_SN, "BLOCKED"));

        BusinessException ex = assertThrows(BusinessException.class, () -> issue("MTLS_CERT"));
        assertEquals(CiamErrorCode.DEVICE_DISABLED, ex.getErrorCode());
        verifyNoInteractions(vehicleBindingResolver, deviceSessionDomainService);
    }

    @Test
    @DisplayName("TC005-03：设备无有效绑定 → 701327，不建会话")
    void notBoundRejected() {
        when(vehicleBindingResolver.resolve(anyString(), anyString()))
                .thenReturn(VehicleBindingFact.builder()
                        .state(VehicleBindingFact.State.NO_ACTIVE_BINDING).build());

        BusinessException ex = assertThrows(BusinessException.class, () -> issue("MTLS_CERT"));
        assertEquals(CiamErrorCode.DEVICE_NOT_BOUND, ex.getErrorCode());
        verifyNoInteractions(deviceSessionDomainService);
    }

    @Test
    @DisplayName("TC005-03：绑定冲突 → 701327，且不使用任何 VIN")
    void bindingConflictRejected() {
        when(vehicleBindingResolver.resolve(anyString(), anyString()))
                .thenReturn(VehicleBindingFact.builder()
                        .state(VehicleBindingFact.State.BINDING_CONFLICT).vin(VIN).build());

        BusinessException ex = assertThrows(BusinessException.class, () -> issue("MTLS_CERT"));
        assertEquals(CiamErrorCode.DEVICE_NOT_BOUND, ex.getErrorCode());
        verifyNoInteractions(deviceSessionDomainService);
    }

    // ---- TC005-04 ----

    @Test
    @DisplayName("TC005-04：VIAM 依赖不可用 → 701326，fail-closed 不降级")
    void proofDependencyUnavailable() {
        when(deviceProofVerifier.verify(any(), anyString(), anyString(), anyString()))
                .thenReturn(DeviceProofVerification.unavailable());

        BusinessException ex = assertThrows(BusinessException.class, () -> issue("MTLS_CERT"));
        assertEquals(CiamErrorCode.DEVICE_PROOF_UNAVAILABLE, ex.getErrorCode());
        verifyNoInteractions(vehicleBindingResolver, deviceSessionDomainService);
    }

    @Test
    @DisplayName("TC005-04：VMD 超时/异常 → 701326，不缓存负结果、不签发")
    void bindingDependencyUnavailable() {
        when(vehicleBindingResolver.resolve(anyString(), anyString()))
                .thenReturn(VehicleBindingFact.unavailable());

        BusinessException ex = assertThrows(BusinessException.class, () -> issue("MTLS_CERT"));
        assertEquals(CiamErrorCode.DEVICE_PROOF_UNAVAILABLE, ex.getErrorCode());
        verifyNoInteractions(deviceSessionDomainService);
    }

    @Test
    @DisplayName("TC005-04：VIAM 限流 → 701003")
    void viamRateLimited() {
        when(deviceProofVerifier.verify(any(), anyString(), anyString(), anyString()))
                .thenReturn(rejected("RATE_LIMITED"));

        BusinessException ex = assertThrows(BusinessException.class, () -> issue("MTLS_CERT"));
        assertEquals(CiamErrorCode.RATE_LIMITED, ex.getErrorCode());
    }

    // ---- TC005-05/06 ----

    @Test
    @DisplayName("TC005-05：续期走同一入口（重新证明），旧会话失效由领域服务保证")
    void renewUsesSameEntry() {
        issue("MTLS_CERT");
        issue("MTLS_CERT");

        verify(deviceSessionDomainService, times(2)).issue(any(DeviceTokenIssueCommand.class));
        verify(jwtTokenService, times(2)).generateAccessToken(any(AccessTokenContext.class));
    }

    @Test
    @DisplayName("TC005-06：撤销委托领域服务并写审计，幂等语义由领域服务保证")
    void revokeDelegatesToDomainService() {
        when(deviceSessionDomainService.revoke(DEVICE_SN, null, "DEVICE_RETIRED")).thenReturn(1);

        assertEquals(1, appService.revokeDeviceSession(DEVICE_SN, null, "DEVICE_RETIRED"));
        verify(deviceSessionDomainService).revoke(DEVICE_SN, null, "DEVICE_RETIRED");
        verify(auditLogger, atLeastOnce()).log(any(AuditEvent.class));
    }

    // ---- TC005-08 ----

    @Test
    @DisplayName("TC005-08：设备+客户端限流超限 → 701003，不建会话")
    void rateLimitedRejected() {
        when(rateLimiter.tryAcquire(anyString(), anyString())).thenReturn(DeviceTokenRateLimiter.Result.LIMITED);

        BusinessException ex = assertThrows(BusinessException.class, () -> issue("MTLS_CERT"));
        assertEquals(CiamErrorCode.RATE_LIMITED, ex.getErrorCode());
        verifyNoInteractions(deviceSessionDomainService);
    }

    @Test
    @DisplayName("TC005-08：限流依赖不可用 → 701326（fail-closed）")
    void rateLimiterUnavailableFailClosed() {
        when(rateLimiter.tryAcquire(anyString(), anyString()))
                .thenReturn(DeviceTokenRateLimiter.Result.UNAVAILABLE);

        BusinessException ex = assertThrows(BusinessException.class, () -> issue("MTLS_CERT"));
        assertEquals(CiamErrorCode.DEVICE_PROOF_UNAVAILABLE, ex.getErrorCode());
    }

    @Test
    @DisplayName("TC005-08：审计不含 proof 原文与完整 VIN，设备标识脱敏")
    void auditContainsNoSecrets() {
        issue("MTLS_CERT");

        verify(auditLogger, atLeastOnce()).log(argThat(event ->
                event.getDeviceId() != null
                        && event.getDeviceId().contains("****")
                        && !event.getDeviceId().contains(DEVICE_SN)
                        && !String.valueOf(event.getRequestSnapshot()).contains("cHJvb2Y=")
                        && !String.valueOf(event.getRequestSnapshot()).contains(VIN)));
    }

    // ---- 开关与客户端准入 ----

    @Test
    @DisplayName("TC005-01：功能开关关闭 → 701330，不影响既有 grant")
    void disabledGrantRejected() {
        properties.setEnabled(false);

        BusinessException ex = assertThrows(BusinessException.class, () -> issue("MTLS_CERT"));
        assertEquals(CiamErrorCode.DEVICE_GRANT_NOT_ALLOWED, ex.getErrorCode());
        verifyNoInteractions(deviceProofVerifier, vehicleBindingResolver, deviceSessionDomainService);
    }

    @Test
    @DisplayName("TC005-01：客户端未登记该 grant → 701330")
    void clientGrantNotAllowed() {
        when(clientDomainService.requireDeviceTokenClient(anyString(), anyCollection(), anyString()))
                .thenThrow(new BusinessException(CiamErrorCode.DEVICE_GRANT_NOT_ALLOWED));

        BusinessException ex = assertThrows(BusinessException.class, () -> issue("MTLS_CERT"));
        assertEquals(CiamErrorCode.DEVICE_GRANT_NOT_ALLOWED, ex.getErrorCode());
        verifyNoInteractions(deviceSessionDomainService);
    }

    @Test
    @DisplayName("TC005-02：请求体自报 scope 中的账号级 scope → 701331")
    void accountScopeRejected() {
        BusinessException ex = assertThrows(BusinessException.class, () ->
                appService.handleDeviceIdentityGrant(
                        CLIENT_ID, "request-device-id", "MTLS_CERT", "cHJvb2Y=", NONCE, "openid"));
        assertEquals(CiamErrorCode.DEVICE_SCOPE_FORBIDDEN, ex.getErrorCode());
        verifyNoInteractions(deviceSessionDomainService);
    }

    @Test
    @DisplayName("TC005-09：既有 client_credentials 授权路径不读取设备令牌配置（无回归）")
    void existingGrantUnaffected() {
        // 仅验证设备令牌开关关闭后，既有 grant 方法签名与调用链未被注入设备令牌依赖
        properties.setEnabled(false);
        when(oAuthAuthorizationService.clientCredentialsGrant(eq(CLIENT_ID), isNull(), eq("openid")))
                .thenReturn(new ClientCredentialsResult(CLIENT_ID, "openid", 900));

        assertDoesNotThrow(() -> appService.handleClientCredentialsGrant(CLIENT_ID, null, "openid"));
        verifyNoInteractions(deviceSessionDomainService, deviceProofVerifier, vehicleBindingResolver);
    }

    @Test
    @DisplayName("审计写入失败不影响签发决策")
    void auditFailureDoesNotBreakIssuance() {
        doThrow(new RuntimeException("db down")).when(auditLogger).log(any(AuditEvent.class));

        Map<String, Object> response = issue("MTLS_CERT");

        assertEquals("jwt-device-token", response.get("access_token"));
        assertEquals(List.of("vehicle.activation"), List.of(String.valueOf(response.get("scope"))));
    }
}
