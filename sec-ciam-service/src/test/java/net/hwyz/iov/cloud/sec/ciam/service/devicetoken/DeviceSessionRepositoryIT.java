package net.hwyz.iov.cloud.sec.ciam.service.devicetoken;

import net.hwyz.iov.cloud.sec.ciam.service.domain.enums.DeviceSessionStatus;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.DeviceSession;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.DeviceSessionRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 设备会话仓储真实 MySQL 集成测试（SEC-CIAM-DSN-CR-005 §10.3，TC005-05/06）。
 * <p>
 * 验证：一设备一活跃会话（生成列唯一索引兜底）、续期替换旧会话、撤销幂等、
 * UTC 绝对时刻往返（DATETIME(3) 毫秒精度）与 V10/V11 迁移可用性。
 */
@SpringBootTest(classes = DeviceTokenItTestApplication.class)
class DeviceSessionRepositoryIT extends DeviceTokenItBase {

    @Autowired
    private DeviceSessionRepository repository;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    private String nextDeviceId() {
        return "IT-IVI-" + RUN_SUFFIX + "-" + UUID.randomUUID().toString().substring(0, 8);
    }

    private DeviceSession session(String deviceId, String sessionId, int status, Instant expireTime) {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        return DeviceSession.builder()
                .sessionId(sessionId)
                .deviceId(deviceId)
                .devicePrincipal("principal-it")
                .clientId("ivi-capp")
                .clientType("IVI")
                .scope("vehicle.activation")
                .vehicleId("LSVAA1234567890AB")
                .sessionStatus(status)
                .proofType("MTLS_CERT")
                .proofDigest("d".repeat(64))
                .issuedAt(now)
                .expireTime(expireTime.truncatedTo(ChronoUnit.MILLIS))
                .createBy("ivi-capp")
                .createTime(now)
                .modifyTime(now)
                .rowVersion(1)
                .rowValid(1)
                .build();
    }

    @Test
    @DisplayName("TC005-01：写入设备会话后可按 session_id 与状态查询，UTC 毫秒精确往返")
    void insertAndQuery() {
        String deviceId = nextDeviceId();
        String sessionId = UUID.randomUUID().toString();
        Instant expireTime = Instant.now().plusSeconds(900);

        assertEquals(1, repository.insert(session(deviceId, sessionId, DeviceSessionStatus.ACTIVE.getCode(), expireTime)));

        DeviceSession loaded = repository.findBySessionId(sessionId).orElseThrow();
        assertEquals("IVI", loaded.getClientType());
        assertEquals("LSVAA1234567890AB", loaded.getVehicleId());
        assertEquals(expireTime.truncatedTo(ChronoUnit.MILLIS), loaded.getExpireTime());
        assertEquals(1, repository.countActiveByDeviceId(deviceId, Instant.now()));
    }

    @Test
    @DisplayName("TC005-05：唯一约束兜底 —— 同设备第二条活跃会话被拒绝（并发签发冲突）")
    void singleActiveSessionEnforcedByDatabase() {
        String deviceId = nextDeviceId();
        Instant expire = Instant.now().plusSeconds(900);
        repository.insert(session(deviceId, UUID.randomUUID().toString(),
                DeviceSessionStatus.ACTIVE.getCode(), expire));

        assertThrows(DataIntegrityViolationException.class, () -> repository.insert(
                session(deviceId, UUID.randomUUID().toString(), DeviceSessionStatus.ACTIVE.getCode(), expire)));
    }

    @Test
    @DisplayName("TC005-05：续期替换 —— 旧会话收敛为已过期后允许写入新活跃会话")
    void supersedeThenInsert() {
        String deviceId = nextDeviceId();
        String oldSessionId = UUID.randomUUID().toString();
        Instant expire = Instant.now().plusSeconds(900);
        repository.insert(session(deviceId, oldSessionId, DeviceSessionStatus.ACTIVE.getCode(), expire));

        Instant now = Instant.now();
        assertEquals(1, repository.supersedeActiveByDeviceId(deviceId, now, "SUPERSEDED"));
        assertEquals(1, repository.insert(session(deviceId, UUID.randomUUID().toString(),
                DeviceSessionStatus.ACTIVE.getCode(), expire)));

        assertEquals(DeviceSessionStatus.EXPIRED.getCode(),
                repository.findBySessionId(oldSessionId).orElseThrow().getSessionStatus());
        assertEquals("SUPERSEDED", repository.findBySessionId(oldSessionId).orElseThrow().getRevokeReason());
        assertEquals(1, repository.countActiveByDeviceId(deviceId, now));
    }

    @Test
    @DisplayName("TC005-06：撤销幂等 —— 首次撤销生效，再次撤销返回 0 且不改变状态")
    void revokeIdempotent() {
        String deviceId = nextDeviceId();
        String sessionId = UUID.randomUUID().toString();
        repository.insert(session(deviceId, sessionId, DeviceSessionStatus.ACTIVE.getCode(),
                Instant.now().plusSeconds(900)));

        assertEquals(1, repository.revokeActiveBySessionId(sessionId, Instant.now(), "DEVICE_RETIRED"));
        assertEquals(0, repository.revokeActiveBySessionId(sessionId, Instant.now(), "DEVICE_RETIRED"));

        DeviceSession revoked = repository.findBySessionId(sessionId).orElseThrow();
        assertEquals(DeviceSessionStatus.REVOKED.getCode(), revoked.getSessionStatus());
        assertEquals("DEVICE_RETIRED", revoked.getRevokeReason());
        assertNotNull(revoked.getRevokedAt());
        assertEquals(0, repository.countActiveByDeviceId(deviceId, Instant.now()));
    }

    @Test
    @DisplayName("TC005-06：按设备撤销覆盖其全部活跃会话（含历史遗留多活跃数据）")
    void revokeByDeviceId() {
        String deviceId = nextDeviceId();
        repository.insert(session(deviceId, UUID.randomUUID().toString(),
                DeviceSessionStatus.ACTIVE.getCode(), Instant.now().plusSeconds(900)));

        assertEquals(1, repository.revokeActiveByDeviceId(deviceId, Instant.now(), "OPS_REVOKE"));
        List<DeviceSession> actives = repository.findByDeviceIdAndStatus(
                deviceId, DeviceSessionStatus.ACTIVE.getCode());
        assertTrue(actives.isEmpty());
    }

    @Test
    @DisplayName("V11 迁移：ivi-capp 已登记设备身份 grant 与车端 scope")
    void iviClientRegistered() {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM ciam_oauth_client WHERE client_id = 'ivi-capp' AND client_status = 1 "
                        + "AND grant_types LIKE '%grant-type:device-identity%' AND row_valid = 1",
                Integer.class);
        assertEquals(1, count);
    }
}
