package net.hwyz.iov.cloud.sec.ciam.service.appkey;

import net.hwyz.iov.cloud.framework.common.exception.BusinessException;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.AppKeyAppService;
import net.hwyz.iov.cloud.sec.ciam.service.common.exception.CiamErrorCode;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.AppKey;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.AppKeyRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.*;

/**
 * AppKey 真实 MySQL 集成测试（SEC-CIAM-DSN-CR-010 AC010-05、AC010-09、AC010-10、AC010-11）。
 * <p>
 * 覆盖 V1→V16 迁移、签发→查询→轮换→吊销→过期闭环、库内仅密文（含列宽）、
 * 唯一键并发兜底、并发轮换单成功与 UTC 毫秒往返；托管端口以内存 Fake 替代，
 * 真实 OpenBao 联调不在本 IT 范围（保持阻断，不以本地 Fake 替代生产证据）。
 */
@SpringBootTest(classes = AppKeyItTestApplication.class)
class AppKeyLifecycleIT extends AppKeyItBase {

    private static final String CLIENT = "android-capp";
    private static final String TYPE = "MOBILE";
    private static final String FINGERPRINT = "it-fp-" + RUN_SUFFIX + "-abcdef";

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private AppKeyAppService appKeyAppService;

    @Autowired
    private AppKeyRepository appKeyRepository;

    // ---- 迁移 ----

    @Test
    @DisplayName("AC010-11 V1→V16 迁移成功：ciam_app_key 列宽/唯一键/索引符合设计")
    void v16MigrationApplied() {
        Integer applied = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE version = '16' AND success = 1",
                Integer.class);
        assertEquals(1, applied, "V16 未成功应用");

        List<Map<String, Object>> columns = jdbcTemplate.queryForList(
                "SELECT column_name, data_type, character_maximum_length, datetime_precision, is_nullable "
                        + "FROM information_schema.columns WHERE table_schema = DATABASE() "
                        + "AND table_name = 'ciam_app_key'");
        Map<String, Map<String, Object>> byName = new java.util.HashMap<>();
        columns.forEach(row -> byName.put(text(row, "COLUMN_NAME").toLowerCase(), row));
        assertEquals(20, columns.size(), "ciam_app_key 列数与设计不符: " + byName.keySet());

        assertEquals(64, numberOf(byName.get("app_id"), "CHARACTER_MAXIMUM_LENGTH"));
        assertEquals(512, numberOf(byName.get("app_secret_ciphertext"), "CHARACTER_MAXIMUM_LENGTH"));
        assertEquals("NO", text(byName.get("app_secret_ciphertext"), "IS_NULLABLE"));
        assertEquals("YES", text(byName.get("device_fingerprint"), "IS_NULLABLE"));
        for (String timeColumn : List.of("issued_at", "expires_at", "revoked_at", "modify_time")) {
            assertEquals("datetime", text(byName.get(timeColumn), "DATA_TYPE").toLowerCase());
            assertEquals(3, numberOf(byName.get(timeColumn), "DATETIME_PRECISION"),
                    timeColumn + " 必须为 DATETIME(3)（UTC 毫秒）");
        }

        List<Map<String, Object>> indexes = jdbcTemplate.queryForList(
                "SELECT index_name, non_unique, column_name FROM information_schema.statistics "
                        + "WHERE table_schema = DATABASE() AND table_name = 'ciam_app_key'");
        List<String> uniqueIndexes = indexes.stream()
                .filter(row -> numberOf(row, "NON_UNIQUE") == 0)
                .map(row -> text(row, "INDEX_NAME").toLowerCase())
                .distinct()
                .toList();
        assertTrue(uniqueIndexes.contains("uk_app_id"), "缺少 uk_app_id: " + indexes);
        assertTrue(uniqueIndexes.contains("uk_active_app"), "缺少 uk_active_app: " + indexes);
        assertTrue(indexes.stream().anyMatch(row -> "idx_status_expire".equalsIgnoreCase(
                text(row, "INDEX_NAME"))), "缺少 idx_status_expire");
    }

    // ---- 签发 → 查询 → 轮换 → 吊销闭环 ----

    @Test
    @DisplayName("AC010-01/07/09 签发落库仅密文，查询取回原明文；轮换后旧 Secret 立即不可用")
    void issueQueryRotateRevoke() {
        String userId = "IT-CR010-U1-" + RUN_SUFFIX;
        String deviceId = "IT-CR010-D1-" + RUN_SUFFIX;

        AppKeyAppService.AppKeyIssued issued = appKeyAppService.issue(userId, CLIENT, TYPE, deviceId, FINGERPRINT);
        assertTrue(issued.appId().matches("^app_[0-9a-f]{32}$"));
        assertEquals(1, issued.secretVersion());

        Map<String, Object> row = row(issued.appId());
        String cipher = String.valueOf(row.get("app_secret_ciphertext"));
        assertNotEquals(issued.appSecret(), cipher, "数据库不得保存 Secret 明文");
        assertFalse(cipher.contains(issued.appSecret()));
        assertTrue(cipher.startsWith("vault:v1:"), "应保存托管密文");
        assertTrue(cipher.length() <= 512, "密文超出列宽: " + cipher.length());
        assertEquals("ACTIVE", String.valueOf(row.get("status")));
        assertEquals(1, ((Number) row.get("secret_version")).intValue());

        AppKeyAppService.AppKeySecretView queried = appKeyAppService.querySecret(issued.appId(), "edd-sgw");
        assertEquals(issued.appSecret(), queried.secret(), "查询应返回当前活跃明文");
        assertEquals(1, queried.secretVersion());

        AppKeyAppService.AppKeyIssued rotated = appKeyAppService.rotate(userId, CLIENT, TYPE, deviceId,
                issued.appId(), FINGERPRINT);
        assertEquals(2, rotated.secretVersion());
        assertNotEquals(issued.appSecret(), rotated.appSecret());

        AppKeyAppService.AppKeySecretView afterRotate = appKeyAppService.querySecret(issued.appId(), "edd-sgw");
        assertEquals(rotated.appSecret(), afterRotate.secret());
        assertNotEquals(issued.appSecret(), afterRotate.secret(), "旧 Secret 必须立即作废（单一活跃）");

        Map<String, Object> rotatedRow = row(issued.appId());
        assertEquals(2, ((Number) rotatedRow.get("secret_version")).intValue());
        assertNotEquals(cipher, String.valueOf(rotatedRow.get("app_secret_ciphertext")));

        AppKeyAppService.AppKeyRevokeResult revokeResult = appKeyAppService.revoke(
                issued.appId(), "LEAK_SUSPECTED", "edd-mpt");
        assertEquals("REVOKED", revokeResult.status());
        Map<String, Object> revokedRow = row(issued.appId());
        assertEquals("REVOKED", String.valueOf(revokedRow.get("status")));
        assertNotNull(revokedRow.get("revoked_at"));
        assertEquals("LEAK_SUSPECTED", String.valueOf(revokedRow.get("revoke_reason")));

        assertCode(CiamErrorCode.APP_KEY_REVOKED,
                () -> appKeyAppService.querySecret(issued.appId(), "edd-sgw"));
        assertCode(CiamErrorCode.APP_KEY_REVOKED,
                () -> appKeyAppService.rotate(userId, CLIENT, TYPE, deviceId, issued.appId(), null));
        // 幂等：重复吊销仍返回 REVOKED
        assertEquals("REVOKED", appKeyAppService.revoke(issued.appId(), "LEAK_SUSPECTED", "edd-mpt").status());
        // 已吊销不可再签发
        assertCode(CiamErrorCode.APP_KEY_REVOKED,
                () -> appKeyAppService.issue(userId, CLIENT, TYPE, deviceId, FINGERPRINT));
    }

    @Test
    @DisplayName("AC010-03 重复签发返回 701343；不存在 AppId 吊销幂等 REVOKED")
    void duplicateIssueAndIdempotentRevoke() {
        String userId = "IT-CR010-U2-" + RUN_SUFFIX;
        String deviceId = "IT-CR010-D2-" + RUN_SUFFIX;

        AppKeyAppService.AppKeyIssued issued = appKeyAppService.issue(userId, CLIENT, TYPE, deviceId, FINGERPRINT);
        assertCode(CiamErrorCode.APP_KEY_ALREADY_ACTIVE,
                () -> appKeyAppService.issue(userId, CLIENT, TYPE, deviceId, FINGERPRINT));

        assertEquals(1, countByOwner(userId, CLIENT, deviceId), "不得产生第二个活跃 AppKey");
        assertEquals("REVOKED", appKeyAppService.revoke("app_notexists" + RUN_SUFFIX, null, "edd-mpt").status());
        assertEquals(issued.appId(), appKeyRepository.findByOwner(userId, CLIENT, deviceId)
                .orElseThrow().getAppId());
    }

    @Test
    @DisplayName("AC010-05 到期惰性判定置 EXPIRED，查询 701338；过期后签发在原 AppId 下重签新版本")
    void expiryLazyAndReissue() {
        String userId = "IT-CR010-U3-" + RUN_SUFFIX;
        String deviceId = "IT-CR010-D3-" + RUN_SUFFIX;
        AppKeyAppService.AppKeyIssued issued = appKeyAppService.issue(userId, CLIENT, TYPE, deviceId, FINGERPRINT);

        jdbcTemplate.update("UPDATE ciam_app_key SET expires_at = DATE_SUB(UTC_TIMESTAMP(3), INTERVAL 1 SECOND) "
                + "WHERE app_id = ?", issued.appId());

        assertCode(CiamErrorCode.APP_KEY_EXPIRED,
                () -> appKeyAppService.querySecret(issued.appId(), "edd-sgw"));
        assertEquals("EXPIRED", String.valueOf(row(issued.appId()).get("status")));

        AppKeyAppService.AppKeyIssued reissued = appKeyAppService.issue(userId, CLIENT, TYPE, deviceId,
                FINGERPRINT);
        assertEquals(issued.appId(), reissued.appId(), "重新签发保持 AppId 稳定");
        assertEquals(2, reissued.secretVersion());
        assertEquals("ACTIVE", String.valueOf(row(issued.appId()).get("status")));

        AppKeyAppService.AppKeySecretView queried = appKeyAppService.querySecret(issued.appId(), "edd-sgw");
        assertEquals(reissued.appSecret(), queried.secret());
        assertNotEquals(issued.appSecret(), queried.secret());
    }

    @Test
    @DisplayName("AC010-11 UTC DATETIME(3) 毫秒往返：写入手动毫秒值读取不失真")
    void utcMillisRoundTrip() {
        String userId = "IT-CR010-U4-" + RUN_SUFFIX;
        String deviceId = "IT-CR010-D4-" + RUN_SUFFIX;
        AppKeyAppService.AppKeyIssued issued = appKeyAppService.issue(userId, CLIENT, TYPE, deviceId, FINGERPRINT);

        Instant expected = Instant.parse("2027-01-02T03:04:05.678Z");
        jdbcTemplate.update("UPDATE ciam_app_key SET expires_at = ? WHERE app_id = ?",
                java.sql.Timestamp.from(expected), issued.appId());

        AppKey reloaded = appKeyRepository.findByAppId(issued.appId()).orElseThrow();
        assertEquals(expected.toEpochMilli(), reloaded.getExpiresAt().toEpochMilli());
    }

    @Test
    @DisplayName("AC010-10 并发轮换条件更新只成功一个，最终仅一个活跃 Secret 版本")
    void concurrentRotateOnlyOneWins() throws Exception {
        String userId = "IT-CR010-U5-" + RUN_SUFFIX;
        String deviceId = "IT-CR010-D5-" + RUN_SUFFIX;
        AppKeyAppService.AppKeyIssued issued = appKeyAppService.issue(userId, CLIENT, TYPE, deviceId, FINGERPRINT);
        AppKey current = appKeyRepository.findByAppId(issued.appId()).orElseThrow();

        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        List<Callable<Integer>> tasks = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            tasks.add(() -> {
                start.await();
                return appKeyRepository.rotate(issued.appId(), current.getSecretVersion(),
                        "vault:v1:" + java.util.Base64.getEncoder().encodeToString(
                                ("concurrent-" + System.nanoTime()).getBytes()),
                        current.getSecretVersion() + 1,
                        Instant.now().plus(Duration.ofDays(7)), null, Instant.now(), "it");
            });
        }
        List<Future<Integer>> futures = new ArrayList<>();
        tasks.forEach(task -> futures.add(pool.submit(task)));
        start.countDown();
        int totalAffected = 0;
        for (Future<Integer> future : futures) {
            totalAffected += future.get();
        }
        pool.shutdown();

        assertEquals(1, totalAffected, "并发轮换必须只成功一个（条件更新 + 版本乐观锁）");
        AppKey after = appKeyRepository.findByAppId(issued.appId()).orElseThrow();
        assertEquals(2, after.getSecretVersion());
        assertEquals(1, countByOwner(userId, CLIENT, deviceId), "单活跃契约：同属主仅一行");
    }

    @Test
    @DisplayName("AC010-03 并发签发唯一键兜底：一成功一按已存在拒绝，库内仅一行")
    void concurrentIssueOnlyOneRow() throws Exception {
        String userId = "IT-CR010-U6-" + RUN_SUFFIX;
        String deviceId = "IT-CR010-D6-" + RUN_SUFFIX;

        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        List<Callable<String>> tasks = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            tasks.add(() -> {
                start.await();
                try {
                    return "OK:" + appKeyAppService.issue(userId, CLIENT, TYPE, deviceId, FINGERPRINT).appId();
                } catch (BusinessException e) {
                    return "FAIL:" + e.getErrorCode().getCode();
                }
            });
        }
        List<Future<String>> futures = new ArrayList<>();
        tasks.forEach(task -> futures.add(pool.submit(task)));
        start.countDown();
        List<String> results = new ArrayList<>();
        for (Future<String> future : futures) {
            results.add(future.get());
        }
        pool.shutdown();

        assertEquals(1, results.stream().filter(r -> r.startsWith("OK:")).count(),
                "并发签发只允许一个成功: " + results);
        assertEquals(1, results.stream().filter(r -> ("FAIL:" + CiamErrorCode.APP_KEY_ALREADY_ACTIVE.getCode())
                .equals(r)).count(), "失败方必须按已存在（701343）处理: " + results);
        assertEquals(1, countByOwner(userId, CLIENT, deviceId), "uk_active_app 必须兜底为一行");
    }

    @Test
    @DisplayName("AC010-09 审计不含 Secret 明文/密文（签发、轮换、查询、吊销）")
    void auditsNeverContainSecret() {
        AppKeyItTestApplication.AUDIT_EVENTS.clear();
        String userId = "IT-CR010-U7-" + RUN_SUFFIX;
        String deviceId = "IT-CR010-D7-" + RUN_SUFFIX;

        AppKeyAppService.AppKeyIssued issued = appKeyAppService.issue(userId, CLIENT, TYPE, deviceId, FINGERPRINT);
        AppKeyAppService.AppKeyIssued rotated = appKeyAppService.rotate(userId, CLIENT, TYPE, deviceId,
                issued.appId(), FINGERPRINT);
        appKeyAppService.querySecret(issued.appId(), "edd-sgw");
        appKeyAppService.revoke(issued.appId(), "CLEANUP", "edd-mpt");

        assertFalse(AppKeyItTestApplication.AUDIT_EVENTS.isEmpty(), "四个动作都必须留审计");
        for (var event : AppKeyItTestApplication.AUDIT_EVENTS) {
            String snapshot = event.getRequestSnapshot() == null ? "" : event.getRequestSnapshot();
            assertFalse(snapshot.contains(issued.appSecret()), "审计不得包含 Secret 明文");
            assertFalse(snapshot.contains(rotated.appSecret()), "审计不得包含轮换后 Secret 明文");
            assertFalse(snapshot.contains("vault:v1:"), "审计不得包含托管密文");
        }
    }

    // ---- helpers ----

    private Map<String, Object> row(String appId) {
        return jdbcTemplate.queryForMap("SELECT app_secret_ciphertext, status, secret_version, "
                + "revoked_at, revoke_reason, DATE_FORMAT(expires_at, '%Y-%m-%d %H:%i:%s.%f') AS expires_utc "
                + "FROM ciam_app_key WHERE app_id = ?", appId);
    }

    private int countByOwner(String userId, String clientId, String deviceId) {
        Integer count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM ciam_app_key "
                + "WHERE user_id = ? AND client_id = ? AND device_id = ?", Integer.class,
                userId, clientId, deviceId);
        return count == null ? 0 : count;
    }

    private static void assertCode(CiamErrorCode expected, org.junit.jupiter.api.function.Executable action) {
        BusinessException ex = assertThrows(BusinessException.class, action);
        assertEquals(expected.getCode(), ex.getErrorCode().getCode());
    }

    private static String text(Map<String, Object> row, String key) {
        Object value = row.get(key) != null ? row.get(key) : row.get(key.toLowerCase());
        assertNotNull(value, "information_schema 缺少列 " + key);
        return String.valueOf(value);
    }

    private static int numberOf(Map<String, Object> row, String key) {
        return Integer.parseInt(text(row, key));
    }
}
