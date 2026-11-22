package net.hwyz.iov.cloud.sec.ciam.service.bindingticket;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.AccessTokenContext;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.JwkDomainService;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.JwtTokenService;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.TokenClaims;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 车机用户令牌声明契约测试（SEC-CIAM-DSN-CR-006 D006-03，A006-02）。
 * <p>
 * 断言 access token 携带 {@code sub=accountId / client_type=IVI / vehicle_id /
 * binding_relation_id / device_session_id / scope}，且不含订单与客户隐私字段。
 */
class JwtBindingTicketClaimsTest {

    private static final String ISSUER = "https://account.openiov.top";
    private static final String VIN = "LSVAA1234567890AB";

    private JwtTokenService jwtTokenService;
    private RSAPublicKey publicKey;

    @BeforeEach
    void setUp() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair keyPair = generator.generateKeyPair();
        publicKey = (RSAPublicKey) keyPair.getPublic();

        JwkDomainService jwkDomainService = mock(JwkDomainService.class);
        when(jwkDomainService.getPrimaryPrivateKey()).thenReturn((RSAPrivateKey) keyPair.getPrivate());
        when(jwkDomainService.getPrimaryPublicKey()).thenReturn(publicKey);
        when(jwkDomainService.getPublicKeyByKeyId(anyString())).thenReturn(publicKey);
        when(jwkDomainService.getKeyId()).thenReturn("kid-binding-ticket-001");

        jwtTokenService = new JwtTokenService(jwkDomainService);
    }

    @Test
    @DisplayName("A006-02：用户令牌声明完整且无多余 PII")
    void userTokenClaims() {
        String token = jwtTokenService.generateAccessToken(AccessTokenContext.builder()
                .userId("user-001")
                .deviceId("IVI-SN-000001")
                .clientId("ivi-capp")
                .clientType("IVI")
                .scope("ivi.user.session")
                .sessionId("session-ivi-1")
                .vehicleId(VIN)
                .bindingRelationId("relation-1")
                .deviceSessionId("device-session-1")
                .ttlSeconds(3600)
                .build());

        Claims claims = Jwts.parser().verifyWith(publicKey).requireIssuer(ISSUER)
                .build().parseSignedClaims(token).getPayload();

        assertEquals("user-001", claims.getSubject());
        assertEquals("IVI", claims.get("client_type"));
        assertEquals("ivi-capp", claims.get("client_id"));
        assertEquals(VIN, claims.get("vehicle_id"));
        assertEquals("relation-1", claims.get("binding_relation_id"));
        assertEquals("device-session-1", claims.get("device_session_id"));
        assertEquals("session-ivi-1", claims.get("session_id"));
        assertEquals("ivi.user.session", claims.get("scope"));
        assertNull(claims.get("order_id"));
        assertNull(claims.get("phone"));
        assertNull(claims.get("email"));

        TokenClaims parsed = jwtTokenService.validateAccessToken(token);
        assertEquals(VIN, parsed.getVehicleId());
        assertEquals("relation-1", parsed.getBindingRelationId());
        assertEquals("device-session-1", parsed.getDeviceSessionId());
    }

    @Test
    @DisplayName("既有链路（无绑定上下文）不新增声明，不回归四类 grant")
    void legacyTokenHasNoBindingClaims() {
        String token = jwtTokenService.generateAccessToken(
                "user-001", null, "ciam-mobile-app", "openid profile", "session-mobile-1", 1800);

        Claims claims = Jwts.parser().verifyWith(publicKey).requireIssuer(ISSUER)
                .build().parseSignedClaims(token).getPayload();

        assertNull(claims.get("vehicle_id"));
        assertNull(claims.get("binding_relation_id"));
        assertNull(claims.get("device_session_id"));
        assertNull(claims.get("client_type"));
    }
}
