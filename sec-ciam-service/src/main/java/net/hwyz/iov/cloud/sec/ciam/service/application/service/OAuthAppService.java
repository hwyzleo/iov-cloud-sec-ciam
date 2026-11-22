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
import net.hwyz.iov.cloud.sec.ciam.service.domain.gateway.LoginTicketConsumer;
import net.hwyz.iov.cloud.sec.ciam.service.domain.gateway.LoginTicketFact;
import net.hwyz.iov.cloud.sec.ciam.service.domain.gateway.VehicleBindingFact;
import net.hwyz.iov.cloud.sec.ciam.service.domain.gateway.VehicleBindingResolver;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.DeviceSession;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.OAuthClient;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.Session;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.User;
import net.hwyz.iov.cloud.sec.ciam.service.domain.enums.SessionStatus;
import net.hwyz.iov.cloud.sec.ciam.service.domain.enums.UserStatus;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.*;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.RefreshToken;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.config.CiamBindingTicketProperties;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.config.CiamDeviceTokenProperties;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;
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
    /** 既有链路（手机/开放平台）access token 默认有效期（秒） */
    private static final int DEFAULT_ACCESS_TOKEN_TTL = 1800;

    private final OAuthAuthorizationService oAuthAuthorizationService;
    private final DeviceAuthorizationService deviceAuthorizationService;
    private final RefreshTokenDomainService refreshTokenDomainService;
    private final JwtTokenService jwtTokenService;
    private final OidcService oidcService;
    private final OAuthClientDomainService oAuthClientDomainService;
    private final DeviceSessionDomainService deviceSessionDomainService;
    private final SessionDomainService sessionDomainService;
    private final DeviceProofVerifier deviceProofVerifier;
    private final VehicleBindingResolver vehicleBindingResolver;
    private final DeviceTokenRateLimiter deviceTokenRateLimiter;
    private final LoginTicketConsumer loginTicketConsumer;
    private final IviSessionDomainService iviSessionDomainService;
    private final UserDomainService userDomainService;
    private final CiamDeviceTokenProperties deviceTokenProperties;
    private final CiamBindingTicketProperties bindingTicketProperties;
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
     * 处理刷新令牌授权（非设备绑定链路）。
     *
     * @param refreshToken 原始 refresh token
     * @param clientId     客户端标识
     * @return 令牌响应
     */
    public Map<String, Object> handleRefreshTokenGrant(String refreshToken, String clientId) {
        return handleRefreshTokenGrant(refreshToken, clientId, null);
    }

    /**
     * 处理刷新令牌授权。
     * <p>
     * SEC-CIAM-DSN-CR-003 §9.4：共享轮换方法的事务边界与异常映射保持一致，不扩展 OAuth 功能。
     * 重放路径需提交撤销结果，因此重放异常不触发回滚。
     * <p>
     * SEC-CIAM-DSN-CR-006 D006-03：设备绑定令牌（{@code client_type=IVI}）续期必须携带
     * 同一车辆的有效 IVI 设备令牌；缺失或不一致即撤销该令牌族并拒绝（不返回任何账号事实）。
     *
     * @param refreshToken 原始 refresh token
     * @param clientId     客户端标识
     * @param deviceToken  请求携带的 IVI 设备令牌（可为 null，手机链路不使用）
     * @return 令牌响应
     */
    @Transactional(rollbackFor = Exception.class, noRollbackFor = RefreshTokenReplayException.class)
    public Map<String, Object> handleRefreshTokenGrant(String refreshToken, String clientId,
                                                       String deviceToken) {
        RefreshToken current = refreshTokenDomainService.loadForRotation(refreshToken, clientId);
        boolean deviceBound = current.getClientType() != null && !current.getClientType().isBlank();

        Session session = null;
        if (deviceBound) {
            String presentedVehicleId = resolveDeviceVehicleIdForRefresh(deviceToken);
            if (refreshTokenDomainService.isDeviceBindingViolated(current, presentedVehicleId)) {
                iviSessionDomainService.revokeCompromisedFamily(current);
                log.warn("[binding-ticket] 设备绑定不一致，拒绝续期 clientId={}", clientId);
                throw new BusinessException(CiamErrorCode.TOKEN_INVALID, "设备绑定不一致");
            }
            session = requireRefreshSession(current);
        }

        RefreshTokenRotationResult rotationResult = refreshTokenDomainService.rotate(current, session);

        int accessTokenTtl = deviceBound
                ? bindingTicketProperties.accessTtlSeconds() : DEFAULT_ACCESS_TOKEN_TTL;
        String accessToken = jwtTokenService.generateAccessToken(AccessTokenContext.builder()
                .userId(rotationResult.getUserId())
                .deviceId(rotationResult.getDeviceId())
                .clientId(rotationResult.getClientId())
                .clientType(rotationResult.getClientType())
                .scope(rotationResult.getScope())
                .sessionId(rotationResult.getSessionId())
                .vehicleId(rotationResult.getVehicleId())
                .bindingRelationId(rotationResult.getBindingRelationId())
                .deviceSessionId(rotationResult.getDeviceSessionId())
                .ttlSeconds(accessTokenTtl)
                .expireBound(rotationResult.getExpireTime())
                .build());

        if (deviceBound) {
            String auditSessionId = rotationResult.getSessionId();
            String auditClientId = rotationResult.getClientId();
            String auditDeviceId = rotationResult.getDeviceId();
            afterCommit(() -> logBindingLoginAudit(AuditEventType.BINDING_LOGIN_REFRESHED, true,
                    null, auditDeviceId, auditClientId, auditSessionId, 0L));
        }

        return buildTokenResponse(accessToken, rotationResult.getNewRefreshToken(), accessTokenTtl, rotationResult.getScope());
    }

    /**
     * 续期链路要求会话存在、ACTIVE 且未到期，否则视为令牌无效并撤销令牌族。
     */
    private Session requireRefreshSession(RefreshToken current) {
        Session session = sessionDomainService.findBySessionId(current.getSessionId()).orElse(null);
        boolean usable = session != null
                && session.getSessionStatus() != null
                && session.getSessionStatus() == SessionStatus.ACTIVE.getCode()
                && session.getExpireTime() != null
                && DateTimeUtil.getNowInstant().isBefore(session.getExpireTime());
        if (!usable) {
            iviSessionDomainService.revokeCompromisedFamily(current);
            throw new BusinessException(CiamErrorCode.TOKEN_INVALID, "会话已失效");
        }
        return session;
    }

    /**
     * 从请求携带的设备令牌中解析车辆标识（仅 IVI 设备令牌有效）。
     *
     * @param deviceToken 原始 Bearer 令牌（可空）
     * @return 设备令牌声明的 vehicle_id；未携带/非设备令牌/验签失败返回 null
     */
    private String resolveDeviceVehicleIdForRefresh(String deviceToken) {
        if (deviceToken == null || deviceToken.isBlank()) {
            return null;
        }
        try {
            TokenClaims claims = jwtTokenService.validateAccessToken(deviceToken.trim());
            if (!isIviDeviceClaims(claims)) {
                return null;
            }
            return claims.getVehicleId();
        } catch (BusinessException e) {
            return null;
        }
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
     * <p>
     * SEC-CIAM-DSN-CR-006 D006-05：撤销后按设备会话标识联动失效关联的车机用户会话与 refresh；
     * 不影响其它设备，也不实时吊销已签发令牌（存量令牌最大失效时延 = TTL）。
     *
     * @param deviceId  设备标识（与 sessionId 二选一）
     * @param sessionId 会话业务唯一标识（与 deviceId 二选一）
     * @param reason    撤销原因码
     * @return 实际撤销的活跃会话数
     */
    @Transactional(rollbackFor = Exception.class)
    public int revokeDeviceSession(String deviceId, String sessionId, String reason) {
        List<String> deviceSessionIds = deviceSessionDomainService.collectActiveSessionIds(deviceId, sessionId);
        int affected = deviceSessionDomainService.revoke(deviceId, sessionId, reason);
        for (String deviceSessionId : deviceSessionIds) {
            iviSessionDomainService.invalidateByDeviceSessionId(
                    deviceSessionId, IviSessionDomainService.REASON_DEVICE_SESSION_REVOKED);
        }
        logDeviceTokenAudit(AuditEventType.DEVICE_TOKEN_REVOKED, true, null,
                maskDeviceId(deviceId), null, sessionId, 0L);
        return affected;
    }

    /**
     * 处理车机绑定票据换用户令牌 grant（SEC-CIAM-DSN-CR-006 D006-02）。
     * <p>
     * 严格顺序：开关与客户端白名单 → 设备令牌验签与声明校验 → 限流（device+client）→
     * TSP 票据原子消费（fail-closed）→ 票据与设备/车辆一致性 → 账号状态 → scope 双约束 →
     * 事务内关闭同设备旧会话 + 写 ciam_session(client_type=IVI) + 签发双令牌 → 提交后审计。
     * <p>
     * 不接受 {@code client_secret}，不接受请求体自报 user/vehicle；任一校验失败一律不签发。
     *
     * @param bearerToken 请求携带的 IVI 设备令牌（Authorization: Bearer）
     * @param clientId    客户端标识（请求声明，属于允许清单）
     * @param ticket      TSP 一次性登录票据
     * @return 令牌响应（含 refresh_token、vehicle_id、client_type）
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> handleBindingTicketGrant(String bearerToken, String clientId, String ticket) {
        long start = System.currentTimeMillis();
        String maskedDeviceId = "****";
        String auditSessionId = null;
        try {
            requireEnabledBindingTicketGrant();
            OAuthClient client = oAuthClientDomainService.requireDeviceTokenClient(
                    clientId, bindingTicketProperties.effectiveAllowedClientIds(),
                    bindingTicketProperties.effectiveGrantType());

            TokenClaims deviceClaims = requireIviDeviceToken(bearerToken, clientId);
            maskedDeviceId = maskDeviceId(deviceClaims.getDeviceId());
            assertRateLimit(deviceClaims.getDeviceId(), clientId);

            if (ticket == null || ticket.isBlank()) {
                throw new BusinessException(CiamErrorCode.INVALID_PARAM, "登录票据不能为空");
            }
            LoginTicketFact fact = loginTicketConsumer.consume(ticket.trim());
            assertTicketConsumed(fact);

            String ticketVin = fact.getVin();
            if (ticketVin == null || !ticketVin.equals(deviceClaims.getVehicleId())) {
                throw new BusinessException(CiamErrorCode.LOGIN_TICKET_MISMATCH);
            }

            User user = userDomainService.findByUserId(fact.getAccountId())
                    .orElseThrow(() -> new BusinessException(CiamErrorCode.USER_NOT_FOUND));
            assertAccountUsable(user);

            String scope = IviUserScopePolicy.resolve(
                    OAuthScopeNormalizer.split(client.getScopes()),
                    bindingTicketProperties.effectiveUserScopes());

            String clientType = bindingTicketProperties.effectiveClientType();
            Instant expireTime = DateTimeUtil.getNowInstant()
                    .plusSeconds(bindingTicketProperties.refreshTtlSeconds());
            Session session = iviSessionDomainService.openIviSession(IviUserSessionCommand.builder()
                    .userId(fact.getAccountId())
                    .clientId(clientId)
                    .clientType(clientType)
                    .deviceId(deviceClaims.getDeviceId())
                    .deviceSessionId(deviceClaims.getSessionId())
                    .bindingRelationId(fact.getRelationId())
                    .scope(scope)
                    .expireTime(expireTime)
                    .build());
            auditSessionId = session.getSessionId();

            int accessTtl = bindingTicketProperties.accessTtlSeconds();
            String accessToken = jwtTokenService.generateAccessToken(AccessTokenContext.builder()
                    .userId(fact.getAccountId())
                    .deviceId(deviceClaims.getDeviceId())
                    .clientId(clientId)
                    .clientType(clientType)
                    .scope(scope)
                    .sessionId(session.getSessionId())
                    .vehicleId(ticketVin)
                    .bindingRelationId(fact.getRelationId())
                    .deviceSessionId(deviceClaims.getSessionId())
                    .ttlSeconds(accessTtl)
                    .expireBound(session.getExpireTime())
                    .build());
            String refreshToken = refreshTokenDomainService.issueRefreshToken(
                    fact.getAccountId(), session.getSessionId(), clientId,
                    session.getExpireTime(), deviceClaims.getSessionId(), ticketVin, clientType);

            int effectiveTtl = effectiveTtlSeconds(session, accessTtl);
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("access_token", accessToken);
            data.put("token_type", "Bearer");
            data.put("expires_in", effectiveTtl);
            data.put("refresh_token", refreshToken);
            data.put("scope", scope);
            data.put("vehicle_id", ticketVin);
            data.put("client_type", clientType);

            String auditDeviceId = maskedDeviceId;
            String auditClientId = clientId;
            String auditSession = auditSessionId;
            long cost = System.currentTimeMillis() - start;
            afterCommit(() -> logBindingLoginAudit(AuditEventType.BINDING_LOGIN_ISSUED, true,
                    null, auditDeviceId, auditClientId, auditSession, cost));
            return data;
        } catch (BusinessException e) {
            long cost = System.currentTimeMillis() - start;
            logBindingLoginAudit(AuditEventType.BINDING_LOGIN_REJECTED, false,
                    e.getErrorCode() == null ? null : e.getErrorCode().getCode(),
                    maskedDeviceId, clientId, auditSessionId, cost);
            throw e;
        } catch (RuntimeException e) {
            long cost = System.currentTimeMillis() - start;
            log.error("[binding-ticket] 绑定票据换令牌异常 clientId={} deviceId={} err={}",
                    clientId, maskedDeviceId, e.getClass().getSimpleName());
            logBindingLoginAudit(AuditEventType.BINDING_LOGIN_REJECTED, false,
                    CiamErrorCode.INTERNAL_ERROR.getCode(), maskedDeviceId, clientId, auditSessionId, cost);
            throw e;
        }
    }

    private void requireEnabledBindingTicketGrant() {
        if (!bindingTicketProperties.isEnabled()) {
            throw new BusinessException(CiamErrorCode.DEVICE_GRANT_NOT_ALLOWED,
                    "绑定票据换令牌能力未启用");
        }
        if (bindingTicketProperties.effectiveAllowedClientIds().isEmpty()) {
            throw new BusinessException(CiamErrorCode.DEVICE_GRANT_NOT_ALLOWED,
                    "未配置允许使用绑定票据的客户端");
        }
        if (bindingTicketProperties.effectiveUserScopes().isEmpty()) {
            throw new BusinessException(CiamErrorCode.SCOPE_EXCEEDED, "未配置车机用户授权范围目录");
        }
    }

    /**
     * 校验 Bearer 设备令牌：必须为 CIAM 签发、sub 带 device: 前缀、client_type=IVI、
     * 且声明 vehicle_id/device_id/session_id 齐备（D006-02 步骤 2）。
     */
    private TokenClaims requireIviDeviceToken(String bearerToken, String clientId) {
        if (bearerToken == null || bearerToken.isBlank()) {
            throw new BusinessException(CiamErrorCode.TOKEN_INVALID, "缺少 IVI 设备令牌");
        }
        TokenClaims claims = jwtTokenService.validateAccessToken(bearerToken.trim());
        if (!isIviDeviceClaims(claims)) {
            throw new BusinessException(CiamErrorCode.TOKEN_INVALID, "非 IVI 设备令牌");
        }
        if (claims.getVehicleId() == null || claims.getVehicleId().isBlank()
                || claims.getDeviceId() == null || claims.getDeviceId().isBlank()
                || claims.getSessionId() == null || claims.getSessionId().isBlank()) {
            throw new BusinessException(CiamErrorCode.TOKEN_INVALID, "设备令牌声明不完整");
        }
        if (claims.getClientId() == null || !claims.getClientId().equals(clientId)) {
            throw new BusinessException(CiamErrorCode.TOKEN_INVALID, "设备令牌与请求客户端不一致");
        }
        return claims;
    }

    private static boolean isIviDeviceClaims(TokenClaims claims) {
        return claims != null
                && claims.getSub() != null && claims.getSub().startsWith(DEVICE_SUBJECT_PREFIX)
                && claims.getClientType() != null
                && bindingClientTypeMatchesIvi(claims.getClientType());
    }

    private static boolean bindingClientTypeMatchesIvi(String clientType) {
        return "IVI".equalsIgnoreCase(clientType == null ? null : clientType.trim());
    }

    /**
     * 票据消费结论映射为可区分错误（D006-06）：任一失败一律不签发。
     */
    private void assertTicketConsumed(LoginTicketFact fact) {
        if (fact == null || fact.getState() == null) {
            throw new BusinessException(CiamErrorCode.LOGIN_TICKET_SERVICE_UNAVAILABLE);
        }
        switch (fact.getState()) {
            case CONSUMED -> {
                if (isBlank(fact.getAccountId()) || isBlank(fact.getVin())
                        || isBlank(fact.getSessionId()) || isBlank(fact.getBindingOperationId())
                        || isBlank(fact.getRelationId())) {
                    throw new BusinessException(CiamErrorCode.LOGIN_TICKET_SERVICE_UNAVAILABLE,
                            "票据消费响应缺少必要绑定事实");
                }
            }
            case INVALID -> throw new BusinessException(CiamErrorCode.LOGIN_TICKET_INVALID);
            case ALREADY_CONSUMED -> throw new BusinessException(CiamErrorCode.LOGIN_TICKET_ALREADY_CONSUMED);
            case EXPIRED -> throw new BusinessException(CiamErrorCode.LOGIN_TICKET_EXPIRED);
            default -> throw new BusinessException(CiamErrorCode.LOGIN_TICKET_SERVICE_UNAVAILABLE);
        }
    }

    /**
     * 账号状态校验（沿用既有口径：锁定 701103，非正常 701104）。
     */
    private void assertAccountUsable(User user) {
        UserStatus status = UserStatus.fromCode(user.getUserStatus());
        if (status == UserStatus.LOCKED) {
            throw new BusinessException(CiamErrorCode.ACCOUNT_LOCKED);
        }
        if (status != UserStatus.ACTIVE) {
            throw new BusinessException(CiamErrorCode.ACCOUNT_DISABLED);
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static int effectiveTtlSeconds(Session session, int accessTtl) {
        if (session == null || session.getExpireTime() == null) {
            return accessTtl;
        }
        long remaining = session.getExpireTime().getEpochSecond()
                - DateTimeUtil.getNowInstant().getEpochSecond();
        long effective = Math.min(accessTtl, remaining);
        return effective > 0 ? (int) effective : accessTtl;
    }

    private void logBindingLoginAudit(AuditEventType type, boolean success, String responseCode,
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
            log.error("[binding-ticket] 审计写入失败 type={} err={}",
                    type.getDescription(), e.getClass().getSimpleName());
        }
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
