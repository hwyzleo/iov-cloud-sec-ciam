package net.hwyz.iov.cloud.sec.ciam.service.domain.service;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.hwyz.iov.cloud.framework.common.constant.SecurityConstants;
import net.hwyz.iov.cloud.framework.common.exception.BusinessException;
import net.hwyz.iov.cloud.sec.ciam.service.common.exception.CiamErrorCode;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.Jwk;
import org.springframework.stereotype.Service;

import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.*;

/**
 * JWT Access Token 签发与校验领域服务。
 * <p>
 * 使用 RS256 签名算法，密钥持久化至数据库。
 * 启动时从数据库加载主密钥，如无则生成新密钥并存储。
 * 提供 Access Token 签发、校验与 JWKS 公钥输出能力。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class JwtTokenService {

    static final String ISSUER = "https://account.openiov.top";

    /**
     * 车架号声明（SEC-CIAM-DSN-CR-005）。
     * <p>
     * SGW 对车辆类型（TBOX/IVI/ADCM）强制要求该声明并据此注入可信 {@code X-Vin}；
     * framework-common 尚未定义该常量，故在 CIAM 内固定字面量，不改动框架仓库。
     */
    static final String CLAIM_VEHICLE_ID = "vehicle_id";

    /**
     * 车辆绑定关系声明（SEC-CIAM-DSN-CR-006 D006-03）。
     */
    static final String CLAIM_BINDING_RELATION_ID = "binding_relation_id";

    /**
     * 设备会话声明（SEC-CIAM-DSN-CR-006 D006-03）。
     */
    static final String CLAIM_DEVICE_SESSION_ID = "device_session_id";

    private final JwkDomainService jwkDomainService;

    /**
     * 签发 JWT Access Token。
     *
     * @param userId     用户业务唯一标识
     * @param deviceId   设备标识（具体设备，用于设备管理和风控）
     * @param clientId   客户端标识（应用类型，用于OAuth和权限控制）
     * @param scope      授权范围
     * @param sessionId  会话业务唯一标识
     * @param ttlSeconds 令牌有效期（秒）
     * @return JWT 字符串
     */
    public String generateAccessToken(String userId,
                                      String deviceId,
                                      String clientId,
                                      String scope,
                                      String sessionId,
                                      int ttlSeconds) {
        // 保留旧入口（RD-003-5）：范围外流程不伪造终端身份，不写 client_type
        return generateAccessToken(AccessTokenContext.builder()
                .userId(userId)
                .deviceId(deviceId)
                .clientId(clientId)
                .scope(scope)
                .sessionId(sessionId)
                .ttlSeconds(ttlSeconds)
                .build());
    }

    /**
     * 按完整认证上下文签发 JWT Access Token（SEC-CIAM-DSN-CR-003 RD-003-5，§4.1/§4.4）。
     * <p>
     * 手机链路必须使用本入口，使 Token 携带与持久会话一致的
     * {@code sub/client_id/client_type/device_id/session_id/scope}。
     * 有效期取 {@code min(now + ttlSeconds, expireBound)}，不延长绝对到期边界。
     *
     * @param context 签发上下文
     * @return JWT 字符串
     * @throws BusinessException SESSION_EXPIRED 当绝对到期边界已不足 1 秒时
     */
    public String generateAccessToken(AccessTokenContext context) {
        Instant now = Instant.now();
        Instant expiration = now.plusSeconds(context.getTtlSeconds());
        if (context.getExpireBound() != null && context.getExpireBound().isBefore(expiration)) {
            expiration = context.getExpireBound();
        }
        long effectiveTtl = expiration.getEpochSecond() - now.getEpochSecond();
        if (effectiveTtl <= 0) {
            throw new BusinessException(CiamErrorCode.SESSION_EXPIRED,
                    "会话剩余有效期不足，无法签发 Access Token");
        }

        RSAPrivateKey privateKey = jwkDomainService.getPrimaryPrivateKey();
        String keyId = jwkDomainService.getKeyId();

        String subject = context.getSubject() == null || context.getSubject().isBlank()
                ? context.getUserId() : context.getSubject();

        var builder = Jwts.builder()
                .header().keyId(keyId).and()
                .subject(subject)
                .issuer(ISSUER)
                .issuedAt(Date.from(now))
                .expiration(Date.from(expiration))
                .claim(SecurityConstants.DEVICE_ID, context.getDeviceId())
                .claim(SecurityConstants.CLIENT_ID, context.getClientId())
                .claim(SecurityConstants.SCOPE, context.getScope())
                .claim(SecurityConstants.SESSION_ID, context.getSessionId());

        if (context.getClientType() != null && !context.getClientType().isBlank()) {
            builder.claim(SecurityConstants.CLIENT_TYPE, context.getClientType());
        }

        if (context.getVehicleId() != null && !context.getVehicleId().isBlank()) {
            builder.claim(CLAIM_VEHICLE_ID, context.getVehicleId());
        }

        if (context.getBindingRelationId() != null && !context.getBindingRelationId().isBlank()) {
            builder.claim(CLAIM_BINDING_RELATION_ID, context.getBindingRelationId());
        }

        if (context.getDeviceSessionId() != null && !context.getDeviceSessionId().isBlank()) {
            builder.claim(CLAIM_DEVICE_SESSION_ID, context.getDeviceSessionId());
        }

        return builder.signWith(privateKey, Jwts.SIG.RS256).compact();
    }

    /**
     * 签发 JWT Refresh Token。
     *
     * @param userId    用户业务唯一标识
     * @param deviceId  设备标识（具体设备）
     * @param clientId  客户端标识（应用类型）
     * @param scope     授权范围
     * @param sessionId 会话业务唯一标识
     * @return JWT 字符串
     */
    public String generateRefreshToken(String userId, String deviceId, String clientId, String scope, String sessionId) {
        Instant now = Instant.now();
        int ttlSeconds = 7 * 24 * 60 * 60;
        RSAPrivateKey privateKey = jwkDomainService.getPrimaryPrivateKey();
        String keyId = jwkDomainService.getKeyId();

        return Jwts.builder()
                .header().keyId(keyId).and()
                .subject(userId)
                .issuer(ISSUER)
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusSeconds(ttlSeconds)))
                .claim(SecurityConstants.DEVICE_ID, deviceId)
                .claim(SecurityConstants.CLIENT_ID, clientId)
                .claim(SecurityConstants.SESSION_ID, sessionId)
                .claim(SecurityConstants.SCOPE, scope)
                .claim(SecurityConstants.TYPE, "refresh")
                .signWith(privateKey, Jwts.SIG.RS256)
                .compact();
    }

    /**
     * 校验并解析 JWT Access Token。
     *
     * @param token JWT 字符串
     * @return 解析后的标准声明集
     * @throws BusinessException TOKEN_INVALID 签名无效、已过期或格式错误
     */
    public TokenClaims validateAccessToken(String token) {
        try {
            Claims claims = Jwts.parser()
                    .verifyWith(getPublicKeyForVerification(token))
                    .requireIssuer(ISSUER)
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();

            return TokenClaims.builder()
                    .sub(claims.getSubject())
                    .deviceId(claims.get(SecurityConstants.DEVICE_ID, String.class))
                    .clientId(claims.get(SecurityConstants.CLIENT_ID, String.class))
                    .clientType(claims.get(SecurityConstants.CLIENT_TYPE, String.class))
                    .scope(claims.get(SecurityConstants.SCOPE, String.class))
                    .sessionId(claims.get(SecurityConstants.SESSION_ID, String.class))
                    .vehicleId(claims.get(CLAIM_VEHICLE_ID, String.class))
                    .bindingRelationId(claims.get(CLAIM_BINDING_RELATION_ID, String.class))
                    .deviceSessionId(claims.get(CLAIM_DEVICE_SESSION_ID, String.class))
                    .iss(claims.getIssuer())
                    .iat(claims.getIssuedAt().toInstant())
                    .exp(claims.getExpiration().toInstant())
                    .build();
        } catch (JwtException | IllegalArgumentException e) {
            throw new BusinessException(CiamErrorCode.TOKEN_INVALID, e);
        } catch (NoSuchElementException e) {
            throw new BusinessException(CiamErrorCode.TOKEN_INVALID, "密钥不存在：" + e.getMessage());
        }
    }

    /**
     * 获取 JWKS（JSON Web Key Set）表示，用于 {@code /.well-known/jwks.json} 端点。
     *
     * @return JWKS 结构的 Map
     */
    public Map<String, Object> getJwks() {
        List<Jwk> activeKeys = jwkDomainService.getAllActiveKeys();
        List<Map<String, Object>> keys = activeKeys.stream()
                .map(this::convertToJwk)
                .toList();

        Map<String, Object> jwks = new LinkedHashMap<>();
        jwks.put("keys", keys);
        return jwks;
    }

    // ---- 内部方法 ----

    /**
     * 根据 token header 中的 kid 获取对应的公钥。
     */
    private RSAPublicKey getPublicKeyForVerification(String token) {
        try {
            String keyId = extractKeyId(token);
            if (keyId != null) {
                return jwkDomainService.getPublicKeyByKeyId(keyId);
            }
            return jwkDomainService.getPrimaryPublicKey();
        } catch (Exception e) {
            throw new JwtException("无法提取密钥 ID", e);
        }
    }

    /**
     * 从 token 中提取密钥 ID (kid)。
     */
    private String extractKeyId(String token) {
        String[] parts = token.split("\\.");
        if (parts.length < 1) {
            return null;
        }
        try {
            String headerJson = new String(java.util.Base64.getUrlDecoder().decode(parts[0]));
            com.fasterxml.jackson.databind.JsonNode header =
                    new com.fasterxml.jackson.databind.ObjectMapper().readTree(headerJson);
            return header.has("kid") ? header.get("kid").asText() : null;
        } catch (Exception e) {
            throw new JwtException("无法解析 token header", e);
        }
    }

    /**
     * 将 Jwk 转换为 JWK 格式。
     */
    private Map<String, Object> convertToJwk(Jwk entity) {
        Map<String, Object> jwk = new LinkedHashMap<>();
        jwk.put("kty", "RSA");
        jwk.put("use", "sig");
        jwk.put("alg", "RS256");
        jwk.put("kid", entity.getKeyId());

        byte[] modulusBytes = Base64.getMimeDecoder().decode(entity.getPublicKeyPem());
        try {
            java.security.KeyFactory keyFactory = java.security.KeyFactory.getInstance("RSA");
            java.security.spec.X509EncodedKeySpec keySpec =
                    new java.security.spec.X509EncodedKeySpec(modulusBytes);
            RSAPublicKey publicKey = (RSAPublicKey) keyFactory.generatePublic(keySpec);

            jwk.put("n", base64UrlEncode(publicKey.getModulus().toByteArray()));
            jwk.put("e", base64UrlEncode(publicKey.getPublicExponent().toByteArray()));
        } catch (Exception e) {
            throw new IllegalStateException("JWK 转换失败：keyId=" + entity.getKeyId(), e);
        }

        return jwk;
    }

    private static String base64UrlEncode(byte[] bytes) {
        if (bytes.length > 0 && bytes[0] == 0) {
            byte[] trimmed = new byte[bytes.length - 1];
            System.arraycopy(bytes, 1, trimmed, 0, trimmed.length);
            bytes = trimmed;
        }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
