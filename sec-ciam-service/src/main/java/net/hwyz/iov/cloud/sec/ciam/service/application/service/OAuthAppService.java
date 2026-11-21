package net.hwyz.iov.cloud.sec.ciam.service.application.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.hwyz.iov.cloud.framework.common.exception.BusinessException;
import net.hwyz.iov.cloud.framework.common.util.DateTimeUtil;
import net.hwyz.iov.cloud.sec.ciam.service.common.audit.AuditEvent;
import net.hwyz.iov.cloud.sec.ciam.service.common.audit.AuditEventType;
import net.hwyz.iov.cloud.sec.ciam.service.common.audit.AuditLogger;
import net.hwyz.iov.cloud.sec.ciam.service.common.exception.CiamErrorCode;
import net.hwyz.iov.cloud.sec.ciam.service.common.security.TokenDigest;
import net.hwyz.iov.cloud.sec.ciam.service.domain.gateway.DeviceProofVerification;
import net.hwyz.iov.cloud.sec.ciam.service.domain.gateway.DeviceProofVerifier;
import net.hwyz.iov.cloud.sec.ciam.service.domain.gateway.DeviceTokenRateLimiter;
import net.hwyz.iov.cloud.sec.ciam.service.domain.gateway.VehicleBindingFact;
import net.hwyz.iov.cloud.sec.ciam.service.domain.gateway.VehicleBindingResolver;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.DeviceSession;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.OAuthClient;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.*;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.RefreshToken;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.config.CiamDeviceTokenProperties;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * OAuth & OIDC 应用服务 — 封装授权码流程、令牌交换、设备授权、OIDC 信息等逻辑。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OAuthAppService {

    /** 设备令牌 sub 前缀（D005-08：与用户令牌隔离） */
    static final String DEVICE_SUBJECT_PREFIX = "device:";
    /** 设备证明类型：mTLS 证书 */
    private static final String PROOF_TYPE_MTLS_CERT = "MTLS_CERT";
    /** 设备证明类型：私钥签名 */
    private static final String PROOF_TYPE_KEY_SIGNATURE = "KEY_SIGNATURE";
    /** nonce 长度约束（与 VIAM 契约对齐） */
    private static final int NONCE_MIN_LENGTH = 16;
    private static final int NONCE_MAX_LENGTH = 128;
    /** 设备阻断/退役状态（即使 VIAM 返回 valid 也不得签发） */
    private static final List<String> UNUSABLE_DEVICE_STATUS = List.of("BLOCKED", "RETIRED");
    /** VMD 绑定查询的设备类别（SEC-CIAM-DSN-CR-005 §10.7） */
    private static final String DEVICE_CATEGORY = "IVI";

    private final OAuthAuthorizationService oAuthAuthorizationService;
    private final DeviceAuthorizationService deviceAuthorizationService;
    private final RefreshTokenDomainService refreshTokenDomainService;
    private final JwtTokenService jwtTokenService;
    private final OidcService oidcService;
    private final OAuthClientDomainService oAuthClientDomainService;
    private final DeviceSessionDomainService deviceSessionDomainService;
    private final DeviceProofVerifier deviceProofVerifier;
    private final VehicleBindingResolver vehicleBindingResolver;
    private final DeviceTokenRateLimiter deviceTokenRateLimiter;
    private final CiamDeviceTokenProperties deviceTokenProperties;
    private final AuditLogger auditLogger;

    /** 签发授权码 */
    public String createAuthorizationCode(String clientId, String userId, String sessionId,
                                          String redirectUri, String scope,
                                          String codeChallenge, String challengeMethod) {
        return oAuthAuthorizationService.createAuthorizationCode(
                clientId, userId, sessionId, redirectUri, scope, codeChallenge, challengeMethod);
    }

    /** 处理授权码授权 */
    public Map<String, Object> handleAuthorizationCodeGrant(String code, String clientId, String clientSecret,
                                                            String redirectUri, String codeVerifier) {
        AuthCodeExchangeResult exchangeResult = oAuthAuthorizationService.exchangeCode(
                code, clientId, clientSecret, redirectUri, codeVerifier);

        int accessTokenTtl = 1800;
        String accessToken = jwtTokenService.generateAccessToken(
                exchangeResult.getUserId(), null, exchangeResult.getClientId(),
                exchangeResult.getScope(), exchangeResult.getSessionId(), accessTokenTtl);

        String refreshToken = refreshTokenDomainService.issueRefreshToken(
                exchangeResult.getUserId(), exchangeResult.getSessionId(),
                exchangeResult.getClientId(), 2592000);

        return buildTokenResponse(accessToken, refreshToken, accessTokenTtl, exchangeResult.getScope());
    }

    /** 处理客户端凭据授权 */
    public Map<String, Object> handleClientCredentialsGrant(String clientId, String clientSecret, String scope) {
        ClientCredentialsResult result = oAuthAuthorizationService.clientCredentialsGrant(clientId, clientSecret, scope);

        String accessToken = jwtTokenService.generateAccessToken(
                null, null, result.getClientId(), result.getScope(), null, result.getAccessTokenTtl());

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("access_token", accessToken);
        data.put("token_type", "Bearer");
        data.put("expires_in", result.getAccessTokenTtl());
        data.put("scope", result.getScope());
        return data;
    }

    /**
     * 处理刷新令牌授权。
     * <p>
     * SEC-CIAM-DSN-CR-003 §9.4：共享轮换方法的事务边界与异常映射保持一致，不扩展 OAuth 功能。
     * 重放路径需提交撤销结果，因此重放异常不触发回滚。
     */
    @Transactional(rollbackFor = Exception.class, noRollbackFor = RefreshTokenReplayException.class)
    public Map<String, Object> handleRefreshTokenGrant(String refreshToken, String clientId) {
        RefreshToken current = refreshTokenDomainService.loadForRotation(refreshToken, clientId);
        RefreshTokenRotationResult rotationResult = refreshTokenDomainService.rotate(current, null);

        int accessTokenTtl = 1800;
        String accessToken = jwtTokenService.generateAccessToken(AccessTokenContext.builder()
                .userId(rotationResult.getUserId())
                .deviceId(rotationResult.getDeviceId())
                .clientId(rotationResult.getClientId())
                .clientType(rotationResult.getClientType())
                .scope(rotationResult.getScope())
                .sessionId(rotationResult.getSessionId())
                .ttlSeconds(accessTokenTtl)
                .expireBound(rotationResult.getExpireTime())
                .build());

        return buildTokenResponse(accessToken, rotationResult.getNewRefreshToken(), accessTokenTtl, rotationResult.getScope());
    }

    /** 处理设备码授权 */
    public Map<String, Object> handleDeviceCodeGrant(String deviceCode, String clientId) {
        DeviceAuthorizationResult result = deviceAuthorizationService.pollDeviceAuthorization(deviceCode, clientId);

        int accessTokenTtl = 1800;
        String accessToken = jwtTokenService.generateAccessToken(
                result.getUserId(), null, result.getClientId(), result.getScope(), null, accessTokenTtl);

        String newRefreshToken = refreshTokenDomainService.issueRefreshToken(
                result.getUserId(), null, result.getClientId(), 2592000);

        return buildTokenResponse(accessToken, newRefreshToken, accessTokenTtl, result.getScope());
    }

    /** 发起设备授权 */
    public DeviceAuthorizationResponse initiateDeviceAuthorization(String clientId, String scope) {
        return deviceAuthorizationService.initiateDeviceAuthorization(clientId, scope);
    }

    /** 用户确认设备授权 */
    public void approveDeviceAuthorization(String userCode, String userId) {
        deviceAuthorizationService.approveDeviceAuthorization(userCode, userId);
    }

    /** 令牌撤销 */
    public void revokeToken(String token) {
        refreshTokenDomainService.revokeRefreshToken(token);
    }

    /**
     * 处理设备身份令牌 grant（SEC-CIAM-DSN-CR-005 §10.4 签发流程）。
     * <p>
     * 顺序：开关 → 客户端与 grant → 参数语义 → VIAM 证明校验（fail-closed）→
     * 限流（device+client）→ VMD 取 VIN（fail-closed）→ scope 双约束 →
     * 事务内关闭旧会话并写新会话 + 签发 JWT → 提交后审计。
     * <p>
     * 不签发 refresh_token；续期与首次签发走同一入口（续期=重新执行设备证明）。
     *
     * @param clientId  客户端标识（请求声明，属于允许清单）
     * @param deviceId  设备标识线索（MTLS_CERT 可空，KEY_SIGNATURE 必填）
     * @param proofType 证明类型
     * @param proof     证明体（Base64）
     * @param nonce     单次随机串
     * @param scope     申请的 scope（可空）
     * @return 令牌响应（无 refresh_token）
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> handleDeviceIdentityGrant(String clientId, String deviceId,
                                                         String proofType, String proof,
                                                         String nonce, String scope) {
        long start = System.currentTimeMillis();
        String normalizedProofType = proofType == null ? null
                : proofType.trim().toUpperCase(Locale.ROOT);
        String maskedDeviceId = maskDeviceId(deviceId);
        try {
            requireEnabledGrant();
            OAuthClient client = oAuthClientDomainService.requireDeviceTokenClient(
                    clientId, deviceTokenProperties.effectiveAllowedClientIds(),
                    deviceTokenProperties.effectiveGrantType());
            validateDeviceProofRequest(deviceId, normalizedProofType, proof, nonce);

            DeviceProofVerification verification = deviceProofVerifier.verify(
                    deviceId == null ? null : deviceId.trim(), normalizedProofType, proof, nonce);
            assertProofValid(verification);

            String resolvedDeviceId = resolveDeviceId(verification, deviceId);
            maskedDeviceId = maskDeviceId(resolvedDeviceId);
            assertDeviceUsable(verification);
            assertRateLimit(resolvedDeviceId, clientId);

            VehicleBindingFact binding = vehicleBindingResolver.resolve(resolvedDeviceId, DEVICE_CATEGORY);
            assertBinding(binding);

            String normalizedScope = DeviceScopePolicy.resolve(
                    OAuthScopeNormalizer.split(scope),
                    OAuthScopeNormalizer.split(client.getScopes()),
                    deviceTokenProperties.effectiveDeviceScopes());

            int ttlSeconds = deviceTokenProperties.tokenTtlSeconds();
            DeviceSession session = deviceSessionDomainService.issue(DeviceTokenIssueCommand.builder()
                    .deviceId(resolvedDeviceId)
                    .devicePrincipal(verification.getDevicePrincipal())
                    .clientId(clientId)
                    .clientType(deviceTokenProperties.effectiveClientType())
                    .scope(normalizedScope)
                    .vehicleId(binding.getVin())
                    .proofType(normalizedProofType)
                    .proofDigest(TokenDigest.fingerprint(normalizedProofType + ":" + proof + ":" + nonce))
                    .ttlSeconds(ttlSeconds)
                    .build());

            String accessToken = jwtTokenService.generateAccessToken(AccessTokenContext.builder()
                    .userId(verification.getDevicePrincipal())
                    .subject(DEVICE_SUBJECT_PREFIX + verification.getDevicePrincipal())
                    .deviceId(resolvedDeviceId)
                    .clientId(clientId)
                    .clientType(session.getClientType())
                    .scope(normalizedScope)
                    .sessionId(session.getSessionId())
                    .vehicleId(binding.getVin())
                    .ttlSeconds(ttlSeconds)
                    .expireBound(session.getExpireTime())
                    .build());

            Map<String, Object> data = new LinkedHashMap<>();
            data.put("access_token", accessToken);
            data.put("token_type", "Bearer");
            data.put("expires_in", ttlSeconds);
            data.put("scope", normalizedScope);
            data.put("session_id", session.getSessionId());

            String auditDeviceId = maskedDeviceId;
            String auditSessionId = session.getSessionId();
            long cost = System.currentTimeMillis() - start;
            afterCommit(() -> logDeviceTokenAudit(AuditEventType.DEVICE_TOKEN_ISSUED, true,
                    null, auditDeviceId, clientId, auditSessionId, cost));
            return data;
        } catch (BusinessException e) {
            long cost = System.currentTimeMillis() - start;
            logDeviceTokenAudit(AuditEventType.DEVICE_TOKEN_FAILED, false,
                    e.getErrorCode() == null ? null : e.getErrorCode().getCode(),
                    maskedDeviceId, clientId, null, cost);
            throw e;
        } catch (RuntimeException e) {
            long cost = System.currentTimeMillis() - start;
            log.error("[device-token] 设备令牌签发异常 clientId={} deviceId={} err={}",
                    clientId, maskedDeviceId, e.getClass().getSimpleName());
            logDeviceTokenAudit(AuditEventType.DEVICE_TOKEN_FAILED, false,
                    CiamErrorCode.INTERNAL_ERROR.getCode(), maskedDeviceId, clientId, null, cost);
            throw e;
        }
    }

    /**
     * 撤销设备会话（受信服务调用，幂等）。
     *
     * @param deviceId  设备标识（与 sessionId 二选一）
     * @param sessionId 会话业务唯一标识（与 deviceId 二选一）
     * @param reason    撤销原因码
     * @return 实际撤销的活跃会话数
     */
    public int revokeDeviceSession(String deviceId, String sessionId, String reason) {
        int affected = deviceSessionDomainService.revoke(deviceId, sessionId, reason);
        logDeviceTokenAudit(AuditEventType.DEVICE_TOKEN_REVOKED, true, null,
                maskDeviceId(deviceId), null, sessionId, 0L);
        return affected;
    }

    private void requireEnabledGrant() {
        if (!deviceTokenProperties.isEnabled()) {
            throw new BusinessException(CiamErrorCode.DEVICE_GRANT_NOT_ALLOWED,
                    "设备身份令牌能力未启用");
        }
        if (deviceTokenProperties.effectiveAllowedClientIds().isEmpty()) {
            throw new BusinessException(CiamErrorCode.DEVICE_GRANT_NOT_ALLOWED,
                    "未配置允许使用设备身份令牌的客户端");
        }
    }

    private void validateDeviceProofRequest(String deviceId, String proofType, String proof, String nonce) {
        if (proofType == null
                || !(PROOF_TYPE_MTLS_CERT.equals(proofType) || PROOF_TYPE_KEY_SIGNATURE.equals(proofType))) {
            throw new BusinessException(CiamErrorCode.INVALID_PARAM, "不支持的证明类型");
        }
        if (proof == null || proof.isBlank()) {
            throw new BusinessException(CiamErrorCode.INVALID_PARAM, "设备证明不能为空");
        }
        if (nonce == null || nonce.length() < NONCE_MIN_LENGTH || nonce.length() > NONCE_MAX_LENGTH) {
            throw new BusinessException(CiamErrorCode.INVALID_PARAM, "nonce 长度非法（16～128）");
        }
        if (PROOF_TYPE_KEY_SIGNATURE.equals(proofType) && (deviceId == null || deviceId.isBlank())) {
            throw new BusinessException(CiamErrorCode.INVALID_PARAM,
                    "KEY_SIGNATURE 证明必须提供 device_id");
        }
    }

    private void assertProofValid(DeviceProofVerification verification) {
        if (verification == null) {
            throw new BusinessException(CiamErrorCode.DEVICE_PROOF_UNAVAILABLE);
        }
        if (verification.isValid()
                && verification.getDevicePrincipal() != null
                && !verification.getDevicePrincipal().isBlank()) {
            return;
        }
        String reason = verification.getReasonCode();
        String normalized = reason == null ? "" : reason.trim().toUpperCase(Locale.ROOT);
        if (verification.isValid()) {
            // 契约违约：VIAM 声称有效但缺少主体，按依赖不可用 fail-closed
            throw new BusinessException(CiamErrorCode.DEVICE_PROOF_UNAVAILABLE);
        }
        switch (normalized) {
            case "PROOF_INVALID" -> throw new BusinessException(CiamErrorCode.DEVICE_PROOF_INVALID);
            case "SUBJECT_UNAVAILABLE" -> throw new BusinessException(CiamErrorCode.DEVICE_DISABLED);
            case "RATE_LIMITED" -> throw new BusinessException(CiamErrorCode.RATE_LIMITED);
            default -> throw new BusinessException(CiamErrorCode.DEVICE_PROOF_UNAVAILABLE);
        }
    }

    private void assertDeviceUsable(DeviceProofVerification verification) {
        String status = verification.getDeviceStatus();
        if (status != null && UNUSABLE_DEVICE_STATUS.contains(status.trim().toUpperCase(Locale.ROOT))) {
            throw new BusinessException(CiamErrorCode.DEVICE_DISABLED);
        }
    }

    private String resolveDeviceId(DeviceProofVerification verification, String requestDeviceId) {
        String resolved = verification.getDeviceSn();
        if (resolved == null || resolved.isBlank()) {
            resolved = requestDeviceId;
        }
        if (resolved == null || resolved.isBlank()) {
            throw new BusinessException(CiamErrorCode.DEVICE_PROOF_INVALID, "无法确定设备标识");
        }
        return resolved.trim();
    }

    private void assertRateLimit(String deviceId, String clientId) {
        DeviceTokenRateLimiter.Result result = deviceTokenRateLimiter.tryAcquire(deviceId, clientId);
        if (result == DeviceTokenRateLimiter.Result.LIMITED) {
            throw new BusinessException(CiamErrorCode.RATE_LIMITED);
        }
        if (result == DeviceTokenRateLimiter.Result.UNAVAILABLE) {
            throw new BusinessException(CiamErrorCode.DEVICE_PROOF_UNAVAILABLE, "限流依赖不可用");
        }
    }

    private void assertBinding(VehicleBindingFact binding) {
        if (binding == null) {
            throw new BusinessException(CiamErrorCode.DEVICE_PROOF_UNAVAILABLE);
        }
        if (binding.getState() == VehicleBindingFact.State.UNAVAILABLE) {
            throw new BusinessException(CiamErrorCode.DEVICE_PROOF_UNAVAILABLE, "车辆绑定查询依赖不可用");
        }
        if (binding.getState() != VehicleBindingFact.State.BOUND
                || binding.getVin() == null || binding.getVin().isBlank()) {
            throw new BusinessException(CiamErrorCode.DEVICE_NOT_BOUND,
                    "bindingState=" + binding.getState());
        }
    }

    private void afterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }

    private void logDeviceTokenAudit(AuditEventType type, boolean success, String responseCode,
                                     String maskedDeviceId, String clientId,
                                     String sessionId, long costMillis) {
        try {
            auditLogger.log(AuditEvent.builder()
                    .eventType(type.getCategory())
                    .eventName(type.getDescription())
                    .success(success)
                    .deviceId(maskedDeviceId)
                    .clientId(clientId)
                    .sessionId(sessionId)
                    .responseCode(responseCode)
                    .requestSnapshot("cost=" + costMillis + "ms")
                    .eventTime(DateTimeUtil.getNowInstant())
                    .build());
        } catch (RuntimeException e) {
            // 审计失败不影响安全决策，但必须留痕
            log.error("[device-token] 设备令牌审计写入失败 type={} err={}",
                    type.getDescription(), e.getClass().getSimpleName());
        }
    }

    private static String maskDeviceId(String deviceId) {
        if (deviceId == null || deviceId.length() <= 8) {
            return "****";
        }
        return deviceId.substring(0, 4) + "****" + deviceId.substring(deviceId.length() - 4);
    }

    /** 获取 OIDC UserInfo */
    public OidcUserInfo getUserInfo(String userId) {
        return oidcService.getUserInfo(userId);
    }

    /** 获取 OIDC Discovery Document */
    public OidcDiscoveryDocument getDiscoveryDocument() {
        return oidcService.getDiscoveryDocument();
    }

    private Map<String, Object> buildTokenResponse(String accessToken, String refreshToken,
                                                   int expiresIn, String scope) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("access_token", accessToken);
        data.put("token_type", "Bearer");
        data.put("expires_in", expiresIn);
        data.put("refresh_token", refreshToken);
        data.put("scope", scope);
        return data;
    }
}
