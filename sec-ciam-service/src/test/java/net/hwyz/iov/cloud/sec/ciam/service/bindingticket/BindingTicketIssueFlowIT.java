package net.hwyz.iov.cloud.sec.ciam.service.bindingticket;

import net.hwyz.iov.cloud.framework.common.exception.BusinessException;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.OAuthAppService;
import net.hwyz.iov.cloud.sec.ciam.service.common.exception.CiamErrorCode;
import net.hwyz.iov.cloud.sec.ciam.service.domain.gateway.LoginTicketFact;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.TokenClaims;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 车机绑定票据换用户令牌全链路集成测试（SEC-CIAM-DSN-CR-006，A006-01～A006-06）。
 * <p>
 * 真实 MySQL（V12 绑定列 + V13 ivi-capp 登记）+ 真实会话/令牌仓储与事务；
 * TSP 票据消费与 JWT 签发为受控桩（TSP 侧 CR-019 未交付，fail-closed 路径由单测覆盖）。
 */
@SpringBootTest(classes = BindingTicketItTestApplication.class, properties = {
        "ciam.binding-ticket.enabled=true",
        "ciam.binding-ticket.access-ttl=PT60M",
        "ciam.binding-ticket.refresh-ttl=PT1H",
        "ciam.device-token.enabled=false"
})
class BindingTicketIssueFlowIT extends BindingTicketItBase {

    private static final String CLIENT_ID = "ivi-capp";

    @Autowired
    private OAuthAppService oAuthAppService;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    private String userId;
    private String deviceId;
    private String vin;
    private String deviceSessionId;

    @BeforeEach
    void setUp() {
        userId = "IT-CR006-USER-" + RUN_SUFFIX;
        deviceId = "IT-CR006-IVI-" + RUN_SUFFIX;
        vin = ("LSVAA" + RUN_SUFFIX + "0000000").substring(0, 17);
        deviceSessionId = UUID.randomUUID().toString();

        jdbcTemplate.update("DELETE FROM ciam_session WHERE user_id = ?", userId);
        jdbcTemplate.update("DELETE FROM ciam_refresh_token WHERE user_id = ?", userId);
        jdbcTemplate.update("DELETE FROM ciam_device_session WHERE device_id = ?", deviceId);
        jdbcTemplate.update("DELETE FROM ciam_user WHERE user_id = ?", userId);

        jdbcTemplate.update("INSERT INTO ciam_user (user_id, user_status, create_by) VALUES (?, 1, 'it')", userId);
        insertDeviceSession(deviceSessionId);

        BindingTicketItTestApplication.nextDeviceClaims = BindingTicketItTestApplication
                .deviceClaims(deviceId, deviceSessionId, vin, CLIENT_ID);
        BindingTicketItTestApplication.nextTicketFact = consumedTicket(userId, vin);
    }

    @AfterEach
    void cleanup() {
        jdbcTemplate.update("DELETE FROM ciam_session WHERE user_id = ?", userId);
        jdbcTemplate.update("DELETE FROM ciam_refresh_token WHERE user_id = ?", userId);
        jdbcTemplate.update("DELETE FROM ciam_device_session WHERE device_id = ?", deviceId);
        jdbcTemplate.update("DELETE FROM ciam_user WHERE user_id = ?", userId);
        BindingTicketItTestApplication.nextTicketFact = null;
        BindingTicketItTestApplication.nextDeviceClaims = null;
    }

    private void insertDeviceSession(String sessionId) {
        Instant now = Instant.now();
        jdbcTemplate.update("INSERT INTO ciam_device_session (session_id, device_id, device_principal, "
                        + "client_id, client_type, scope, vehicle_id, session_status, proof_type, proof_digest, "
                        + "issued_at, expire_time, create_time, row_version, row_valid) "
                        + "VALUES (?, ?, ?, ?, 'IVI', 'vehicle.activation', ?, 1, 'MTLS_CERT', ?, ?, ?, ?, 1, 1)",
                sessionId, deviceId, "principal-" + deviceId, CLIENT_ID, vin,
                "digest", Timestamp.from(now), Timestamp.from(now.plusSeconds(900)), Timestamp.from(now));
    }

    private static LoginTicketFact consumedTicket(String accountId, String vin) {
        return LoginTicketFact.builder()
                .state(LoginTicketFact.State.CONSUMED)
                .accountId(accountId)
                .vin(vin)
                .sessionId("activation-session-" + RUN_SUFFIX)
                .bindingOperationId("binding-op-" + RUN_SUFFIX)
                .relationId("relation-" + RUN_SUFFIX)
                .expiresAt(Instant.now().plusSeconds(180))
                .build();
    }

    private Map<String, Object> issue() {
        return oAuthAppService.handleBindingTicketGrant(
                BindingTicketItTestApplication.DEVICE_TOKEN, CLIENT_ID, "ticket-" + RUN_SUFFIX);
    }

    @Test
    @DisplayName("A006-01/A006-02：有效票据换令牌 → ciam_session(client_type=IVI) 与 refresh 绑定列落库")
    void issuePersistsBoundSessionAndRefresh() {
        Map<String, Object> response = issue();

        String accessToken = String.valueOf(response.get("access_token"));
        assertNotNull(response.get("refresh_token"));
        assertEquals(vin, response.get("vehicle_id"));
        assertEquals("IVI", response.get("client_type"));
        assertEquals("ivi.user.session", response.get("scope"));

        Map<String, Object> session = jdbcTemplate.queryForMap(
                "SELECT session_id, client_type, device_id, device_session_id, binding_relation_id, "
                        + "scope, session_status FROM ciam_session WHERE user_id = ?", userId);
        assertEquals("IVI", session.get("client_type"));
        assertEquals(deviceId, session.get("device_id"));
        assertEquals(deviceSessionId, session.get("device_session_id"));
        assertEquals("relation-" + RUN_SUFFIX, session.get("binding_relation_id"));
        assertEquals("ivi.user.session", session.get("scope"));
        assertEquals(1, ((Number) session.get("session_status")).intValue());
        assertNotNull(accessToken);

        Map<String, Object> refresh = jdbcTemplate.queryForMap(
                "SELECT device_session_id, vehicle_id, client_type, token_status, expire_time "
                        + "FROM ciam_refresh_token WHERE user_id = ?", userId);
        assertEquals(deviceSessionId, refresh.get("device_session_id"));
        assertEquals(vin, refresh.get("vehicle_id"));
        assertEquals("IVI", refresh.get("client_type"));
        assertEquals(1, ((Number) refresh.get("token_status")).intValue());
    }

    @Test
    @DisplayName("A006-03：同设备重复换票 → 旧会话置下线且旧 refresh 撤销，仅 1 条活跃 IVI 会话")
    void reissueClosesPreviousSession() {
        issue();
        String firstSessionId = jdbcTemplate.queryForObject(
                "SELECT session_id FROM ciam_session WHERE user_id = ?", String.class, userId);

        // 模拟车机设备令牌续期：旧设备会话被替换 + 新设备会话 + 新票据
        jdbcTemplate.update("UPDATE ciam_device_session SET session_status = 2 WHERE device_id = ?", deviceId);
        String renewedDeviceSessionId = UUID.randomUUID().toString();
        insertDeviceSession(renewedDeviceSessionId);
        BindingTicketItTestApplication.nextDeviceClaims = BindingTicketItTestApplication
                .deviceClaims(deviceId, renewedDeviceSessionId, vin, CLIENT_ID);
        BindingTicketItTestApplication.nextTicketFact = consumedTicket(userId, vin);

        issue();

        assertEquals(2, jdbcTemplate.queryForObject(
                "SELECT session_status FROM ciam_session WHERE session_id = ?", Integer.class, firstSessionId));
        assertEquals(3, jdbcTemplate.queryForObject(
                "SELECT token_status FROM ciam_refresh_token WHERE session_id = ?", Integer.class, firstSessionId));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM ciam_session WHERE user_id = ? AND session_status = 1",
                Integer.class, userId));
    }

    @Test
    @DisplayName("A006-04：设备会话撤销 → 关联车机用户会话失效且 refresh 撤销")
    void deviceSessionRevokeInvalidatesUserSession() {
        issue();
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM ciam_session WHERE user_id = ? AND session_status = 1",
                Integer.class, userId));

        int revoked = oAuthAppService.revokeDeviceSession(deviceId, null, "DEVICE_RETIRED");

        assertTrue(revoked >= 1);
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT session_status FROM ciam_session WHERE user_id = ?", Integer.class, userId));
        assertEquals(3, jdbcTemplate.queryForObject(
                "SELECT token_status FROM ciam_refresh_token WHERE user_id = ?", Integer.class, userId));
    }

    @Test
    @DisplayName("A006-03：同车辆设备令牌续期成功，子 refresh 继承绑定，旧令牌置已轮换")
    void refreshRotationKeepsBinding() {
        Map<String, Object> response = issue();
        String rawRefreshToken = String.valueOf(response.get("refresh_token"));

        Map<String, Object> rotated = oAuthAppService.handleRefreshTokenGrant(
                rawRefreshToken, CLIENT_ID, BindingTicketItTestApplication.DEVICE_TOKEN);

        assertNotNull(rotated.get("refresh_token"));
        assertNotEquals(rawRefreshToken, rotated.get("refresh_token"));
        assertEquals(2, jdbcTemplate.queryForObject(
                "SELECT token_status FROM ciam_refresh_token WHERE user_id = ? AND parent_token_id IS NULL",
                Integer.class, userId));
        Map<String, Object> child = jdbcTemplate.queryForMap(
                "SELECT device_session_id, vehicle_id, client_type, token_status FROM ciam_refresh_token "
                        + "WHERE user_id = ? AND parent_token_id IS NOT NULL", userId);
        assertEquals(deviceSessionId, child.get("device_session_id"));
        assertEquals(vin, child.get("vehicle_id"));
        assertEquals("IVI", child.get("client_type"));
        assertEquals(1, ((Number) child.get("token_status")).intValue());
    }

    @Test
    @DisplayName("A006-03：续期未携带设备令牌 → 701304 且令牌族与会话一并失效")
    void refreshWithoutDeviceTokenRevokesFamily() {
        Map<String, Object> response = issue();
        String rawRefreshToken = String.valueOf(response.get("refresh_token"));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> oAuthAppService.handleRefreshTokenGrant(rawRefreshToken, CLIENT_ID, null));

        assertEquals(CiamErrorCode.TOKEN_INVALID, ex.getErrorCode());
        assertEquals(3, jdbcTemplate.queryForObject(
                "SELECT token_status FROM ciam_refresh_token WHERE user_id = ?", Integer.class, userId));
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT session_status FROM ciam_session WHERE user_id = ?", Integer.class, userId));
    }

    @Test
    @DisplayName("A006-06：票据车辆与设备令牌不一致 → 701335，且不落任何会话/令牌")
    void vehicleMismatchRejected() {
        TokenClaims mismatched = BindingTicketItTestApplication.deviceClaims(
                deviceId, deviceSessionId, "LSVAA00000000000", CLIENT_ID);
        BindingTicketItTestApplication.nextDeviceClaims = mismatched;

        BusinessException ex = assertThrows(BusinessException.class, this::issue);

        assertEquals(CiamErrorCode.LOGIN_TICKET_MISMATCH, ex.getErrorCode());
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM ciam_session WHERE user_id = ?", Integer.class, userId));
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM ciam_refresh_token WHERE user_id = ?", Integer.class, userId));
    }

    @Test
    @DisplayName("A006-04：账号禁用后换票被拒（701104），不落会话")
    void disabledAccountRejected() {
        jdbcTemplate.update("UPDATE ciam_user SET user_status = 3 WHERE user_id = ?", userId);

        BusinessException ex = assertThrows(BusinessException.class, this::issue);

        assertEquals(CiamErrorCode.ACCOUNT_DISABLED, ex.getErrorCode());
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM ciam_session WHERE user_id = ?", Integer.class, userId));
    }
}
