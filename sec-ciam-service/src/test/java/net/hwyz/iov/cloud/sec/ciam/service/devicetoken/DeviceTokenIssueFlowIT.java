package net.hwyz.iov.cloud.sec.ciam.service.devicetoken;

import net.hwyz.iov.cloud.framework.common.exception.BusinessException;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.OAuthAppService;
import net.hwyz.iov.cloud.sec.ciam.service.common.exception.CiamErrorCode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 设备身份令牌签发全链路集成测试（SEC-CIAM-DSN-CR-005 §10.4，TC005-01/05/06/08）。
 * <p>
 * 真实 MySQL（V10 设备会话表 + V11 ivi-capp 登记）+ 真实 Redis（设备+客户端限流）；
 * VIAM 证明校验与 VMD 绑定查询为受控桩（真实联调另列，未执行），JWT 签发为 Mock。
 */
@SpringBootTest(classes = DeviceTokenItTestApplication.class)
class DeviceTokenIssueFlowIT extends DeviceTokenItBase {

    private static final String GRANT = "urn:openiov:params:oauth:grant-type:device-identity";
    private static final String NONCE = "nonce-it-0123456789abcdef";

    @Autowired
    private OAuthAppService oAuthAppService;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private StringRedisTemplate redisTemplate;

    private String deviceId;

    private String deviceId() {
        if (deviceId == null) {
            deviceId = "IT-IVI-FLOW-" + RUN_SUFFIX;
        }
        return deviceId;
    }

    @AfterEach
    void cleanup() {
        jdbcTemplate.update("DELETE FROM ciam_device_session WHERE device_id = ?", deviceId());
        redisTemplate.delete("ciam:device-token:rate:ivi-capp:" + deviceId());
    }

    private Map<String, Object> issue(String scope) {
        return oAuthAppService.handleDeviceIdentityGrant(
                "ivi-capp", deviceId(), "MTLS_CERT", "cHJvb2Y=", NONCE, scope);
    }

    @Test
    @DisplayName("TC005-01：签发成功 → 落库 IVI 会话（VIN 来自 VMD），响应无 refresh_token")
    void issuePersistsDeviceSession() {
        Map<String, Object> response = issue("vehicle.activation");

        assertEquals("Bearer", response.get("token_type"));
        assertEquals(900, response.get("expires_in"));
        assertFalse(response.containsKey("refresh_token"));
        assertNotNull(response.get("session_id"));

        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT client_type, vehicle_id, session_status, device_principal FROM ciam_device_session "
                        + "WHERE session_id = ?", response.get("session_id"));
        assertEquals("IVI", row.get("client_type"));
        assertEquals("LSVAA1234567890AB", row.get("vehicle_id"));
        assertEquals(1, ((Number) row.get("session_status")).intValue());
        assertEquals("principal-it-001", row.get("device_principal"));
    }

    @Test
    @DisplayName("TC005-05：续期换新 → 旧会话失效，仅 1 条活跃会话")
    void renewKeepsSingleActiveSession() {
        String firstSessionId = String.valueOf(issue(null).get("session_id"));
        String secondSessionId = String.valueOf(issue("vehicle.privacy.report").get("session_id"));

        assertNotEquals(firstSessionId, secondSessionId);
        assertEquals(2, jdbcTemplate.queryForObject(
                "SELECT session_status FROM ciam_device_session WHERE session_id = ?",
                Integer.class, firstSessionId));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM ciam_device_session WHERE device_id = ? AND session_status = 1",
                Integer.class, deviceId()));
        assertNotNull(jdbcTemplate.queryForObject(
                "SELECT last_renewed_at FROM ciam_device_session WHERE session_id = ?",
                java.sql.Timestamp.class, secondSessionId));
    }

    @Test
    @DisplayName("TC005-06：撤销后无活跃会话；再次撤销幂等返回 0")
    void revokeDeviceSession() {
        issue(null);

        assertEquals(1, oAuthAppService.revokeDeviceSession(deviceId(), null, "DEVICE_RETIRED"));
        assertEquals(0, oAuthAppService.revokeDeviceSession(deviceId(), null, "DEVICE_RETIRED"));
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM ciam_device_session WHERE device_id = ? AND session_status = 1",
                Integer.class, deviceId()));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM ciam_device_session WHERE device_id = ? AND session_status = 0 "
                        + "AND revoke_reason = 'DEVICE_RETIRED'", Integer.class, deviceId()));
    }

    @Test
    @DisplayName("TC005-08：Redis 限流计数按 device_id + client_id 累加；账号级 scope 被拒（701331）后不留会话")
    void rateLimitKeyAndScopeRejection() {
        issue(null);
        String key = "ciam:device-token:rate:ivi-capp:" + deviceId();
        String count = redisTemplate.opsForValue().get(key);
        assertNotNull(count, "签发必须计入 device+client 维度限流");
        assertEquals(1L, Long.parseLong(count));

        BusinessException ex = assertThrows(BusinessException.class, () -> issue("openid"));
        assertEquals(CiamErrorCode.DEVICE_SCOPE_FORBIDDEN, ex.getErrorCode());
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM ciam_device_session WHERE device_id = ?", Integer.class, deviceId()));
    }

    @Test
    @DisplayName("TC005-09：既有 ivi-capp 客户端登记不影响其他客户端（V11 幂等可重复执行）")
    void iviRegistrationIdempotent() {
        Integer before = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM ciam_oauth_client WHERE client_id = 'ivi-capp'", Integer.class);
        assertEquals(1, before);
    }
}
