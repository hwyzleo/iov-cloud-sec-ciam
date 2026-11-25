package net.hwyz.iov.cloud.sec.ciam.service.bindingrevoke;

import net.hwyz.iov.cloud.sec.ciam.service.application.service.IviUserSessionRevokeAppService;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.RevokeBindingCommand;
import net.hwyz.iov.cloud.sec.ciam.service.domain.enums.SessionStatus;
import net.hwyz.iov.cloud.sec.ciam.service.domain.enums.TokenStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 绑定关系解除后的 IVI 用户凭证撤销集成测试（SEC-CIAM-DSN-CR-007 AC007-02～06/10）。
 * <p>
 * 真实 MySQL（V12 关联列 + V13）+ 真实仓储与本地事务：验证精确范围、会话与 refresh 同事务撤销、
 * 其它车辆/关系/手机/设备会话零影响、重试幂等、零匹配、并发不死锁不漏撤、撤销后令牌状态。
 */
@SpringBootTest(classes = BindingRevokeItTestApplication.class)
class BindingRevokeIT extends BindingRevokeItBase {

    private static final String ACCOUNT = "IT-CR007-ACC-" + RUN_SUFFIX;
    private static final String VIN = ("LSVAA" + RUN_SUFFIX + "0000000").substring(0, 17);
    private static final String VIN_OTHER = ("LSVBB" + RUN_SUFFIX + "0000000").substring(0, 17);
    private static final String RELATION = "REL-T-" + RUN_SUFFIX;
    private static final String RELATION_OTHER = "REL-O-" + RUN_SUFFIX;

    @Autowired
    private IviUserSessionRevokeAppService revokeAppService;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    private final List<String> operationIds = new ArrayList<>();

    private String targetSessionA;
    private String targetSessionB;
    private String otherVehicleSession;
    private String otherRelationSession;
    private String mobileSession;
    private String deviceSessionId;

    @BeforeEach
    void setUp() {
        cleanup();
        deviceSessionId = UUID.randomUUID().toString();
        targetSessionA = "IT-CR007-S1-" + RUN_SUFFIX;
        targetSessionB = "IT-CR007-S2-" + RUN_SUFFIX;
        otherVehicleSession = "IT-CR007-S3-" + RUN_SUFFIX;
        otherRelationSession = "IT-CR007-S4-" + RUN_SUFFIX;
        mobileSession = "IT-CR007-S5-" + RUN_SUFFIX;

        insertDeviceSession(deviceSessionId, "IT-CR007-DEV-" + RUN_SUFFIX, VIN);
        // 目标：同关系/账号/车辆的两条会话（例如换票重签产生的历史活跃会话）
        insertSession(targetSessionA, RELATION, "IVI", deviceSessionId);
        insertSession(targetSessionB, RELATION, "IVI", null);
        // 干扰：同关系其它车辆、其它关系同车辆、手机会话（无关系）
        insertSession(otherVehicleSession, RELATION, "IVI", null);
        insertSession(otherRelationSession, RELATION_OTHER, "IVI", null);
        insertSession(mobileSession, null, "MOBILE", null);

        // 目标会话的历史已轮换令牌先插入：VIN 关联仍应可判定，且最后一次插入保持为 ACTIVE
        insertRefresh(targetSessionA, VIN, "IVI", TokenStatus.ROTATED.getCode(), "h");
        insertRefresh(targetSessionA, VIN, "IVI", TokenStatus.ACTIVE.getCode());
        insertRefresh(targetSessionB, VIN, "IVI", TokenStatus.ACTIVE.getCode());
        insertRefresh(otherVehicleSession, VIN_OTHER, "IVI", TokenStatus.ACTIVE.getCode());
        insertRefresh(otherRelationSession, VIN, "IVI", TokenStatus.ACTIVE.getCode());
        insertRefresh(mobileSession, null, null, TokenStatus.ACTIVE.getCode());
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    @Test
    @DisplayName("AC007-02/03：精确撤销目标会话与 refresh，其它车辆/关系/手机/设备会话不受影响")
    void revokesExactTargetsOnly() {
        int revoked = revokeAppService.revokeBinding(command("UBO-A-" + RUN_SUFFIX, RELATION, VIN));

        assertEquals(2, revoked, "同关系同车辆的两条活跃会话都应撤销");
        assertEquals(SessionStatus.INVALID.getCode(), sessionStatus(targetSessionA));
        assertEquals(SessionStatus.INVALID.getCode(), sessionStatus(targetSessionB));
        assertNotNull(sessionLogoutTime(targetSessionA), "撤销必须写入 logout_time");
        assertEquals(TokenStatus.REVOKED.getCode(), tokenStatus(targetSessionA));
        assertEquals(TokenStatus.REVOKED.getCode(), tokenStatus(targetSessionB));

        // 干扰项零影响（AC007-03）
        assertEquals(SessionStatus.ACTIVE.getCode(), sessionStatus(otherVehicleSession));
        assertEquals(SessionStatus.ACTIVE.getCode(), sessionStatus(otherRelationSession));
        assertEquals(SessionStatus.ACTIVE.getCode(), sessionStatus(mobileSession));
        assertEquals(TokenStatus.ACTIVE.getCode(), tokenStatus(otherVehicleSession));
        assertEquals(TokenStatus.ACTIVE.getCode(), tokenStatus(otherRelationSession));
        assertEquals(TokenStatus.ACTIVE.getCode(), tokenStatus(mobileSession));
        // 不改 ciam_device_session
        Integer deviceStatus = jdbcTemplate.queryForObject(
                "SELECT session_status FROM ciam_device_session WHERE session_id = ?", Integer.class, deviceSessionId);
        assertEquals(1, deviceStatus);
        assertNull(jdbcTemplate.queryForObject(
                "SELECT revoked_at FROM ciam_device_session WHERE session_id = ?", Timestamp.class, deviceSessionId));

        assertEquals(1, auditCount("UBO-A-" + RUN_SUFFIX), "一次成功操作写一条审计");
    }

    @Test
    @DisplayName("AC007-06/08：同 operationId 重试幂等（0 会话、不重复审计），提交后丢响应可重试")
    void retryIsIdempotent() {
        String operationId = "UBO-B-" + RUN_SUFFIX;
        assertEquals(2, revokeAppService.revokeBinding(command(operationId, RELATION, VIN)));
        // 模拟“CIAM 已提交但 TSP 丢失响应”：TSP 用原 operationId 重试
        assertEquals(0, revokeAppService.revokeBinding(command(operationId, RELATION, VIN)));
        assertEquals(0, revokeAppService.revokeBinding(command(operationId, RELATION, VIN)));

        assertEquals(SessionStatus.INVALID.getCode(), sessionStatus(targetSessionA));
        assertEquals(1, auditCount(operationId), "重试不得生成第二套撤销事实/审计");
    }

    @Test
    @DisplayName("AC007-06：零匹配（关系不存在/已撤销）返回 0 且视为目标态已满足")
    void zeroMatchIsSuccess() {
        String operationId = "UBO-C-" + RUN_SUFFIX;
        int revoked = revokeAppService.revokeBinding(
                command(operationId, "REL-NONE-" + RUN_SUFFIX, VIN));

        assertEquals(0, revoked);
        assertEquals(1, auditCount(operationId), "零匹配也要留痕，但不是失败");
        assertEquals(SessionStatus.ACTIVE.getCode(), sessionStatus(targetSessionA));
    }

    @Test
    @DisplayName("AC007-05：并发同关系撤销不死锁、不漏撤、不重复计数")
    void concurrentRevokesAreSafe() throws Exception {
        String operationId = "UBO-D-" + RUN_SUFFIX;
        CyclicBarrier barrier = new CyclicBarrier(2);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        Callable<Integer> task = () -> {
            barrier.await();
            return revokeAppService.revokeBinding(command(operationId, RELATION, VIN));
        };
        try {
            Future<Integer> first = executor.submit(task);
            Future<Integer> second = executor.submit(task);
            int sum = first.get() + second.get();
            assertEquals(2, sum, "并发下目标会话恰好撤销一次（不漏撤、不重复计数）");
        } finally {
            executor.shutdownNow();
        }
        assertEquals(SessionStatus.INVALID.getCode(), sessionStatus(targetSessionA));
        assertEquals(SessionStatus.INVALID.getCode(), sessionStatus(targetSessionB));
        assertEquals(1, auditCount(operationId), "同一 operationId 只留一条成功审计");
    }

    @Test
    @DisplayName("AC007-10：撤销后 refresh 令牌族失效、会话不可续期；其它车辆令牌仍有效")
    void revokedSessionCannotRenew() {
        revokeAppService.revokeBinding(command("UBO-E-" + RUN_SUFFIX, RELATION, VIN));

        // 续期前置条件：会话必须 ACTIVE 且 refresh 必须 ACTIVE（OAuthAppService.requireRefreshSession）
        assertEquals(SessionStatus.INVALID.getCode(), sessionStatus(targetSessionA));
        Integer activeTokens = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM ciam_refresh_token WHERE session_id = ? AND token_status = ?",
                Integer.class, targetSessionA, TokenStatus.ACTIVE.getCode());
        assertEquals(0, activeTokens);
        assertEquals(TokenStatus.ACTIVE.getCode(), tokenStatus(otherRelationSession),
                "同账号其它关系/车辆的令牌不因本关系释放而失效");
    }

    private RevokeBindingCommand command(String operationId, String relationId, String vin) {
        operationIds.add(operationId);
        return RevokeBindingCommand.builder()
                .operationId(operationId)
                .relationId(relationId)
                .accountId(ACCOUNT)
                .vin(vin)
                .occurredAt(Instant.parse("2026-11-25T02:00:00Z"))
                .reason("CUSTOMER_VERIFIED_REQUEST")
                .build();
    }

    private void insertSession(String sessionId, String relationId, String clientType, String deviceSessionId) {
        Timestamp now = Timestamp.from(Instant.now());
        jdbcTemplate.update("""
                        INSERT INTO ciam_session (session_id, user_id, client_id, device_session_id,
                                                  binding_relation_id, client_type, scope, login_time,
                                                  last_active_time, expire_time, modify_time, row_valid)
                        VALUES (?, ?, 'ivi-capp', ?, ?, ?, 'ivi.user.session', ?, ?, ?, ?, 1)
                        """,
                sessionId, ACCOUNT, deviceSessionId, relationId, clientType, now, now,
                Timestamp.from(Instant.now().plusSeconds(3600)), now);
    }

    private void insertRefresh(String sessionId, String vehicleId, String clientType, int status) {
        insertRefresh(sessionId, vehicleId, clientType, status, "");
    }

    private void insertRefresh(String sessionId, String vehicleId, String clientType, int status, String suffix) {
        String tokenId = "IT-CR007-T-" + UUID.randomUUID();
        String fingerprint = String.format("%-64s", UUID.randomUUID().toString().replace("-", "") + suffix)
                .replace(' ', '0');
        jdbcTemplate.update("""
                        INSERT INTO ciam_refresh_token (refresh_token_id, user_id, session_id, client_id,
                                                        device_session_id, vehicle_id, client_type,
                                                        token_fingerprint, token_status, issue_time, expire_time, row_valid)
                        VALUES (?, ?, ?, 'ivi-capp', ?, ?, ?, ?, ?, ?, ?, 1)
                        """,
                tokenId, ACCOUNT, sessionId, deviceSessionId, vehicleId, clientType, fingerprint, status,
                Timestamp.from(Instant.now()), Timestamp.from(Instant.now().plusSeconds(3600)));
    }

    private void insertDeviceSession(String sessionId, String deviceId, String vin) {
        Timestamp now = Timestamp.from(Instant.now());
        jdbcTemplate.update("""
                        INSERT INTO ciam_device_session (session_id, device_id, device_principal, client_id,
                                                         client_type, scope, vehicle_id, session_status,
                                                         proof_type, proof_digest, issued_at, expire_time, row_valid)
                        VALUES (?, ?, 'IT-PRINCIPAL', 'ivi-capp', 'IVI', 'vehicle.activation', ?, 1,
                                'KEY_SIGNATURE', ?, ?, ?, 1)
                        """,
                sessionId, deviceId, vin, "a".repeat(64), now, Timestamp.from(Instant.now().plusSeconds(900)));
    }

    private int sessionStatus(String sessionId) {
        return jdbcTemplate.queryForObject(
                "SELECT session_status FROM ciam_session WHERE session_id = ?", Integer.class, sessionId);
    }

    private Timestamp sessionLogoutTime(String sessionId) {
        return jdbcTemplate.queryForObject(
                "SELECT logout_time FROM ciam_session WHERE session_id = ?", Timestamp.class, sessionId);
    }

    private int tokenStatus(String sessionId) {
        return jdbcTemplate.queryForObject(
                "SELECT token_status FROM ciam_refresh_token WHERE session_id = ? ORDER BY id DESC LIMIT 1",
                Integer.class, sessionId);
    }

    private int auditCount(String operationId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM ciam_audit_log WHERE trace_id = ? AND event_type = 'BINDING_RELATION'"
                        + " AND operation_result = 1",
                Integer.class, operationId);
        return count == null ? 0 : count;
    }

    private void cleanup() {
        jdbcTemplate.update("DELETE FROM ciam_session WHERE user_id = ?", ACCOUNT);
        jdbcTemplate.update("DELETE FROM ciam_refresh_token WHERE user_id = ?", ACCOUNT);
        jdbcTemplate.update("DELETE FROM ciam_device_session WHERE device_id = ?", "IT-CR007-DEV-" + RUN_SUFFIX);
        jdbcTemplate.update("DELETE FROM ciam_audit_log WHERE user_id = ?", mask(ACCOUNT));
        if (!operationIds.isEmpty()) {
            operationIds.forEach(id -> jdbcTemplate.update(
                    "DELETE FROM ciam_audit_log WHERE trace_id = ?", id));
            operationIds.clear();
        }
    }

    private static String mask(String value) {
        if (value.length() <= 8) {
            return "****";
        }
        return value.substring(0, 4) + "****" + value.substring(value.length() - 4);
    }
}
