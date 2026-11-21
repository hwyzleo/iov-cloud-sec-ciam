package net.hwyz.iov.cloud.sec.ciam.service.devicetoken;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.AccessTokenContext;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.JwkDomainService;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.JwtTokenService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 设备 Access Token 契约测试（SEC-CIAM-DSN-CR-005 §10.2 D005-03，TC005-01）。
 * <p>
 * 断言 SGW {@code CiamTokenVerifier} 对车辆类令牌的要求：
 * {@code sub/client_id/client_type/device_id/session_id/vehicle_id} 齐备，
 * 且设备令牌以 {@code device:} 前缀与用户令牌隔离。
 */
class JwtDeviceTokenContractTest {

    private static final String KID = "kid-device-contract-001";
    private static final String ISSUER = "https://account.openiov.top";

    private JwtTokenService jwtTokenService;
    private RSAPublicKey publicKey;

    @BeforeEach
    void setUp() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair keyPair = generator.generateKeyPair();
        RSAPrivateKey privateKey = (RSAPrivateKey) keyPair.getPrivate();
        publicKey = (RSAPublicKey) keyPair.getPublic();

        JwkDomainService jwkDomainService = mock(JwkDomainService.class);
        when(jwkDomainService.getPrimaryPrivateKey()).thenReturn(privateKey);
        when(jwkDomainService.getPrimaryPublicKey()).thenReturn(publicKey);
        when(jwkDomainService.getPublicKeyByKeyId(anyString())).thenReturn(publicKey);
        when(jwkDomainService.getKeyId()).thenReturn(KID);

        jwtTokenService = new JwtTokenService(jwkDomainService);
    }

    @Test
    @DisplayName("TC005-01：设备令牌携带 IVI 车辆会话所需全部声明（含 vehicle_id）")
    void deviceTokenContainsVehicleClaims() {
        String token = jwtTokenService.generateAccessToken(AccessTokenContext.builder()
                .userId("principal-ivi-001")
                .subject("device:principal-ivi-001")
                .deviceId("IVI-SN-000001")
                .clientId("ivi-capp")
                .clientType("IVI")
                .scope("vehicle.activation")
                .sessionId("session-device-1")
                .vehicleId("LSVAA1234567890AB")
                .ttlSeconds(900)
                .build());

        Claims claims = Jwts.parser().verifyWith(publicKey).requireIssuer(ISSUER)
                .build().parseSignedClaims(token).getPayload();

        assertEquals("device:principal-ivi-001", claims.getSubject());
        assertEquals("ivi-capp", claims.get("client_id", String.class));
        assertEquals("IVI", claims.get("client_type", String.class));
        assertEquals("IVI-SN-000001", claims.get("device_id", String.class));
        assertEquals("session-device-1", claims.get("session_id", String.class));
        assertEquals("vehicle.activation", claims.get("scope", String.class));
        assertEquals("LSVAA1234567890AB", claims.get("vehicle_id", String.class));
        assertNull(claims.get("user_id", String.class), "设备令牌不得携带用户标识");
    }

    @Test
    @DisplayName("TC005-01：TTL 15 分钟且受会话绝对到期约束（exp = min(now+ttl, expireBound)）")
    void deviceTokenExpiryBoundedBySession() {
        Instant expireBound = Instant.now().plusSeconds(120);
        String token = jwtTokenService.generateAccessToken(AccessTokenContext.builder()
                .userId("principal-ivi-001")
                .subject("device:principal-ivi-001")
                .deviceId("IVI-SN-000001")
                .clientId("ivi-capp")
                .clientType("IVI")
                .scope("vehicle.activation")
                .sessionId("session-device-1")
                .vehicleId("LSVAA1234567890AB")
                .ttlSeconds(900)
                .expireBound(expireBound)
                .build());

        Claims claims = Jwts.parser().verifyWith(publicKey).requireIssuer(ISSUER)
                .build().parseSignedClaims(token).getPayload();

        assertFalse(claims.getExpiration().toInstant().isAfter(expireBound.plusSeconds(1)));
    }

    @Test
    @DisplayName("TC005-09：既有用户令牌（无 subject 覆盖）sub 仍为用户标识、无 vehicle_id")
    void userTokenUnchanged() {
        String token = jwtTokenService.generateAccessToken(AccessTokenContext.builder()
                .userId("user-001")
                .deviceId("device-001")
                .clientId("iphone-capp")
                .clientType("MOBILE")
                .scope("openid profile")
                .sessionId("session-mobile-1")
                .ttlSeconds(1800)
                .build());

        Claims claims = Jwts.parser().verifyWith(publicKey).requireIssuer(ISSUER)
                .build().parseSignedClaims(token).getPayload();

        assertEquals("user-001", claims.getSubject());
        assertNull(claims.get("vehicle_id", String.class));
    }
}
