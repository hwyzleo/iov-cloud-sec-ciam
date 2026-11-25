package net.hwyz.iov.cloud.sec.ciam.service.bindingrevoke;

import net.hwyz.iov.cloud.sec.ciam.service.application.service.IviUserSessionRevokeAppService;
import net.hwyz.iov.cloud.sec.ciam.service.domain.enums.SessionStatus;
import net.hwyz.iov.cloud.sec.ciam.service.domain.enums.TokenStatus;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.AuditLog;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.AuditLogRepository;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.RevokeBindingCommand;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 绑定关系解除撤销的事务回滚测试（SEC-CIAM-DSN-CR-007 AC007-04/FR-CIAM-007-03）。
 * <p>
 * 通过注入“审计写入必失败”的 {@link AuditLogRepository} 制造同事务内的失败点，验证：
 * 会话状态与 refresh 撤销随审计失败整体回滚，接口不返回部分成功。
 */
@SpringBootTest(classes = {BindingRevokeItTestApplication.class,
        BindingRevokeRollbackIT.FailingAuditConfig.class})
class BindingRevokeRollbackIT extends BindingRevokeItBase {

    private static final String ACCOUNT = "IT-CR007-RB-" + RUN_SUFFIX;
    private static final String VIN = ("LSVCC" + RUN_SUFFIX + "0000000").substring(0, 17);
    private static final String RELATION = "REL-RB-" + RUN_SUFFIX;
    private static final String SESSION_ID = "IT-CR007-RBS-" + RUN_SUFFIX;

    @Autowired
    private IviUserSessionRevokeAppService revokeAppService;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Configuration
    static class FailingAuditConfig {

        @Bean
        @Primary
        AuditLogRepository failingAuditLogRepository() {
            return new AuditLogRepository() {
                @Override
                public Optional<AuditLog> findByAuditId(String auditId) {
                    return Optional.empty();
                }

                @Override
                public List<AuditLog> findByUserIdAndTimeRange(String userId, java.time.LocalDateTime startTime,
                                                               java.time.LocalDateTime endTime) {
                    return List.of();
                }

                @Override
                public List<AuditLog> findByEventTypeAndTimeRange(String eventType, java.time.LocalDateTime startTime,
                                                                  java.time.LocalDateTime endTime) {
                    return List.of();
                }

                @Override
                public List<AuditLog> findByTraceId(String traceId) {
                    return List.of();
                }

                @Override
                public int insert(AuditLog entity) {
                    throw new IllegalStateException("simulated audit insert failure");
                }
            };
        }
    }

    @BeforeEach
    void setUp() {
        cleanup();
        Timestamp now = Timestamp.from(Instant.now());
        jdbcTemplate.update("""
                        INSERT INTO ciam_session (session_id, user_id, client_id, binding_relation_id, client_type,
                                                  scope, login_time, last_active_time, expire_time, modify_time, row_valid)
                        VALUES (?, ?, 'ivi-capp', ?, 'IVI', 'ivi.user.session', ?, ?, ?, ?, 1)
                        """,
                SESSION_ID, ACCOUNT, RELATION, now, now, Timestamp.from(Instant.now().plusSeconds(3600)), now);
        jdbcTemplate.update("""
                        INSERT INTO ciam_refresh_token (refresh_token_id, user_id, session_id, client_id,
                                                        vehicle_id, client_type, token_fingerprint, token_status,
                                                        issue_time, expire_time, row_valid)
                        VALUES (?, ?, ?, 'ivi-capp', ?, 'IVI', ?, 1, ?, ?, 1)
                        """,
                "IT-CR007-RBT-" + RUN_SUFFIX, ACCOUNT, SESSION_ID, VIN,
                String.format("%-64s", "rb" + RUN_SUFFIX).replace(' ', '0'),
                now, Timestamp.from(Instant.now().plusSeconds(3600)));
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    @Test
    @DisplayName("AC007-04：审计失败 → 会话与 refresh 撤销整体回滚，抛出显式失败")
    void auditFailureRollsBackRevocation() {
        RevokeBindingCommand command = RevokeBindingCommand.builder()
                .operationId("UBO-RB-" + RUN_SUFFIX)
                .relationId(RELATION)
                .accountId(ACCOUNT)
                .vin(VIN)
                .occurredAt(Instant.parse("2026-11-25T02:00:00Z"))
                .reason("CUSTOMER_VERIFIED_REQUEST")
                .build();

        assertThrows(IllegalStateException.class, () -> revokeAppService.revokeBinding(command));

        Integer sessionStatus = jdbcTemplate.queryForObject(
                "SELECT session_status FROM ciam_session WHERE session_id = ?", Integer.class, SESSION_ID);
        assertEquals(SessionStatus.ACTIVE.getCode(), sessionStatus, "会话撤销必须随审计失败回滚");
        Integer tokenStatus = jdbcTemplate.queryForObject(
                "SELECT token_status FROM ciam_refresh_token WHERE session_id = ?", Integer.class, SESSION_ID);
        assertEquals(TokenStatus.ACTIVE.getCode(), tokenStatus, "refresh 撤销必须随审计失败回滚");
    }

    private void cleanup() {
        jdbcTemplate.update("DELETE FROM ciam_session WHERE user_id = ?", ACCOUNT);
        jdbcTemplate.update("DELETE FROM ciam_refresh_token WHERE user_id = ?", ACCOUNT);
        jdbcTemplate.update("DELETE FROM ciam_audit_log WHERE trace_id = ?", "UBO-RB-" + RUN_SUFFIX);
    }
}
