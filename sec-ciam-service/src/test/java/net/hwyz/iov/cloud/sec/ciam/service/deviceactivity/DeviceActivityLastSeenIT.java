package net.hwyz.iov.cloud.sec.ciam.service.deviceactivity;

import net.hwyz.iov.cloud.framework.common.exception.BusinessException;
import net.hwyz.iov.cloud.sec.ciam.service.application.dto.DeviceInfoDto;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.DevicePushAppService;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.DeviceQueryAppService;
import net.hwyz.iov.cloud.sec.ciam.service.application.dto.query.DeviceQuery;
import net.hwyz.iov.cloud.sec.ciam.service.common.exception.CiamErrorCode;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.Device;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.Session;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.DeviceRepository;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.SessionRepository;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.DeviceDomainService;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.DevicePushReportCommand;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.SessionDomainService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 设备最近活跃事实真实 MySQL 集成测试（SEC-CIAM-DSN-CR-009 AC009-01～03，TC009-01～05）。
 * <p>
 * 覆盖 V1→V15 迁移与新列精度、历史 NULL、UTC 毫秒往返、登录→刷新→推送三事件推进、
 * 乱序单调保护、失败与普通查询零写入，以及 CR-008 推送列不被登录覆盖的回归。
 */
@SpringBootTest(classes = DeviceActivityItTestApplication.class)
class DeviceActivityLastSeenIT extends DeviceActivityItBase {

    private static final String USER_ID = "IT-CR009-U-" + RUN_SUFFIX;
    private static final String OTHER_USER = "IT-CR009-O-" + RUN_SUFFIX;
    private static final String CLIENT_ID = "iphone-capp";
    /** 每个测试方法独立设备，避免跨用例的单调时间互相干扰 */
    private String deviceId;
    private static final String TOKEN = "it-cr009-push-token-abcdefghij";

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DeviceRepository deviceRepository;

    @Autowired
    private SessionRepository sessionRepository;

    @Autowired
    private DeviceDomainService deviceDomainService;

    @Autowired
    private SessionDomainService sessionDomainService;

    @Autowired
    private DevicePushAppService devicePushAppService;

    @Autowired
    private DeviceQueryAppService deviceQueryAppService;

    @org.junit.jupiter.api.BeforeEach
    void setUpDeviceId() {
        deviceId = "IT-CR009-D-" + RUN_SUFFIX + "-" + java.util.UUID.randomUUID().toString().substring(0, 8);
    }

    // ---- helpers ----

    private DeviceInfoDto deviceInfo() {
        return DeviceInfoDto.builder()
                .clientId(CLIENT_ID)
                .clientType("MOBILE")
                .deviceId(deviceId)
                .deviceOs("iOS 18")
                .appVersion("2.1.0")
                .language("zh-CN")
                .deviceFingerprint("fp-" + RUN_SUFFIX)
                .build();
    }

    private DevicePushReportCommand pushCommand(String userId, String token) {
        return DevicePushReportCommand.builder()
                .userId(userId)
                .authenticatedClientId(CLIENT_ID)
                .authenticatedClientType("MOBILE")
                .deviceId(deviceId)
                .pushToken(token)
                .channel("APNS")
                .appId(CLIENT_ID)
                .os("iOS 18")
                .build();
    }

    private Device device() {
        return deviceRepository.findByDeviceId(deviceId)
                .orElseThrow(() -> new AssertionError("设备应存在：" + deviceId));
    }

    private String formattedLastSeen() {
        return jdbcTemplate.queryForObject(
                "SELECT DATE_FORMAT(last_seen_time, '%Y-%m-%d %H:%i:%s.%f') FROM ciam_device WHERE device_id = ?",
                String.class, deviceId);
    }

    private Map<String, Object> pushRow() {
        return jdbcTemplate.queryForMap("SELECT push_token, push_channel, push_app_id, "
                + "DATE_FORMAT(push_updated_time, '%Y-%m-%d %H:%i:%s.%f') AS updated_utc "
                + "FROM ciam_device WHERE device_id = ?", deviceId);
    }

    // ---- TC009-01 迁移与映射 ----

    @Test
    @DisplayName("AC009-01 V15 新增可空 DATETIME(3) 列，V1～V15 全部成功且 checksum 完整")
    void migrationAddsNullableDatetime3Column() {
        Map<String, Object> column = jdbcTemplate.queryForMap(
                "SELECT DATA_TYPE, COLUMN_TYPE, IS_NULLABLE, DATETIME_PRECISION, COLUMN_DEFAULT "
                        + "FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = ? "
                        + "AND TABLE_NAME = 'ciam_device' AND COLUMN_NAME = 'last_seen_time'",
                SCHEMA);

        assertEquals("datetime", column.get("DATA_TYPE"));
        assertEquals("datetime(3)", column.get("COLUMN_TYPE"));
        assertEquals("YES", column.get("IS_NULLABLE"));
        assertEquals(3, ((Number) column.get("DATETIME_PRECISION")).intValue());
        assertNull(column.get("COLUMN_DEFAULT"));

        List<Map<String, Object>> history = jdbcTemplate.queryForList(
                "SELECT version, checksum, success FROM flyway_schema_history "
                        + "WHERE version IS NOT NULL ORDER BY installed_rank");
        for (int version = 1; version <= 15; version++) {
            String expected = String.valueOf(version);
            Map<String, Object> row = history.stream()
                    .filter(r -> expected.equals(String.valueOf(r.get("version"))))
                    .findFirst()
                    .orElseThrow(() -> new AssertionError("缺少迁移 V" + expected));
            assertTrue(Boolean.TRUE.equals(row.get("success")) || Integer.valueOf(1).equals(row.get("success")),
                    "V" + expected + " 必须成功");
            assertNotNull(row.get("checksum"), "V" + expected + " checksum 不得为空");
        }
    }

    @Test
    @DisplayName("AC009-01 历史行保持 NULL，UTC 毫秒可原样往返（不回填、不丢精度）")
    void historicalNullAndUtcMillisecondRoundTrip() {
        String legacyDevice = "IT-CR009-LEGACY-" + RUN_SUFFIX;
        jdbcTemplate.update("INSERT INTO ciam_device (device_id, user_id, client_type, client_id, "
                        + "device_status, row_valid) VALUES (?,?,?,?,?,?)",
                legacyDevice, USER_ID, "MOBILE", CLIENT_ID, 1, 1);

        assertNull(deviceRepository.findByDeviceId(legacyDevice).orElseThrow().getLastSeenTime());
        assertNull(jdbcTemplate.queryForObject(
                "SELECT last_seen_time FROM ciam_device WHERE device_id = ?", Object.class, legacyDevice));

        deviceDomainService.recordDevice(USER_ID, deviceId, deviceInfo());
        Instant eventTime = Instant.parse("2026-12-01T10:15:30.123Z");
        assertEquals(1, deviceRepository.touchLastSeenTime(deviceId, eventTime));

        assertEquals(eventTime, device().getLastSeenTime());
        assertEquals("2026-12-01 10:15:30.123000", formattedLastSeen());
    }

    // ---- TC009-02～05 三事件、单调与反证 ----

    @Test
    @DisplayName("AC009-02/03 登录→刷新→推送按 t1<t2<t3 推进，lastLogin 仅登录更新")
    void loginRefreshPushAdvanceActivityInOrder() throws Exception {
        deviceDomainService.recordDevice(USER_ID, deviceId, deviceInfo());
        Device afterLogin = device();
        Instant t1Seen = afterLogin.getLastSeenTime();
        Instant t1Login = afterLogin.getLastLoginTime();
        assertNotNull(t1Seen);
        // last_login_time 为历史 TIMESTAMP(0)（按秒四舍五入），last_seen_time 为 DATETIME(3)：
        // 应用写的是同一事件 Instant，落库精度差异属既有列类型事实，故按亚秒容差比对。
        long driftMillis = Math.abs(java.time.Duration.between(t1Login, t1Seen).toMillis());
        assertTrue(driftMillis < 1000,
                "同一登录事件 lastLogin/lastSeen 应写入同一时刻，实际偏差毫秒=" + driftMillis);

        Thread.sleep(15);

        Session session = sessionDomainService.openSession(USER_ID, CLIENT_ID, "MOBILE", deviceId,
                "openid profile", Instant.now().plusSeconds(86400));
        Instant t2 = DeviceActivityItTestApplication.now();
        sessionDomainService.touchLastActiveTime(session.getSessionId(), t2);
        deviceDomainService.touchLastSeenTime(deviceId, t2);

        Session refreshed = sessionRepository.findBySessionId(session.getSessionId()).orElseThrow();
        // ciam_session.last_active_time 为历史 TIMESTAMP（秒精度，本 CR 不改既有列）：
        // 断言推进发生在同一事件秒内，精度差异按秒级容差处理。
        long sessionDriftMillis = Math.abs(java.time.Duration.between(
                t2, refreshed.getLastActiveTime()).toMillis());
        assertTrue(sessionDriftMillis < 1000,
                "refresh 必须推进 session.lastActiveTime，实际偏差毫秒=" + sessionDriftMillis);
        assertTrue(device().getLastSeenTime().isAfter(t1Seen), "refresh 必须推进 device.lastSeenTime");
        assertEquals(t1Login, device().getLastLoginTime(), "refresh 不得推进 lastLoginTime");

        Thread.sleep(15);
        Instant beforePush = device().getLastSeenTime();
        devicePushAppService.reportEndpoint(pushCommand(USER_ID, TOKEN));

        assertTrue(device().getLastSeenTime().isAfter(beforePush), "推送上报必须推进 lastSeenTime");
        assertEquals(t1Login, device().getLastLoginTime(), "推送上报不得推进 lastLoginTime");
        assertEquals("APNS", pushRow().get("push_channel"));
    }

    @Test
    @DisplayName("AC009-02/FR-009-07 较旧事件不得令 lastSeen 回退（单调）")
    void olderEventNeverRegressesLastSeen() {
        deviceDomainService.recordDevice(USER_ID, deviceId, deviceInfo());
        // DATETIME(3) 只保留毫秒，比较前统一截断，避免纳秒精度造成误判
        Instant newer = DeviceActivityItTestApplication.now().plusSeconds(5)
                .truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
        Instant older = DeviceActivityItTestApplication.now()
                .truncatedTo(java.time.temporal.ChronoUnit.MILLIS);

        assertEquals(1, deviceRepository.touchLastSeenTime(deviceId, newer));
        assertEquals(0, deviceRepository.touchLastSeenTime(deviceId, older),
                "旧时刻写入必须被单调保护拦截");

        assertEquals(newer, device().getLastSeenTime());
    }

    @Test
    @DisplayName("AC009-03/FR-009-05 失败推送与普通查询零写入（无每请求写库）")
    void failuresAndOrdinaryQueriesDoNotWriteActivity() {
        deviceDomainService.recordDevice(USER_ID, deviceId, deviceInfo());
        Session session = sessionDomainService.openSession(USER_ID, CLIENT_ID, "MOBILE", deviceId,
                "openid profile", Instant.now().plusSeconds(86400));
        Instant lastSeenBefore = device().getLastSeenTime();
        Instant lastActiveBefore = sessionRepository.findBySessionId(session.getSessionId())
                .orElseThrow().getLastActiveTime();

        // 归属不符：零写入
        assertEquals(CiamErrorCode.FORBIDDEN, assertThrows(BusinessException.class,
                () -> devicePushAppService.reportEndpoint(pushCommand(OTHER_USER, TOKEN))).getErrorCode());

        // 普通业务查询/设备列表/MPT 查询：不写活跃字段
        deviceQueryAppService.queryDevice(deviceId);
        deviceQueryAppService.queryDeviceList(DeviceQuery.builder().deviceId(deviceId).build());
        deviceQueryAppService.queryUserDevices(USER_ID);
        sessionRepository.findByUserIdAndStatus(USER_ID, 1);

        assertEquals(lastSeenBefore, device().getLastSeenTime());
        assertEquals(lastActiveBefore, sessionRepository.findBySessionId(session.getSessionId())
                .orElseThrow().getLastActiveTime());
    }

    @Test
    @DisplayName("AC009-08 回归：登录 recordDevice 不覆盖 CR-008 推送列，仅推进活跃事实")
    void recordDeviceKeepsPushColumns() {
        deviceDomainService.recordDevice(USER_ID, deviceId, deviceInfo());
        devicePushAppService.reportEndpoint(pushCommand(USER_ID, TOKEN));
        Map<String, Object> before = pushRow();
        Instant seenBefore = device().getLastSeenTime();

        deviceDomainService.recordDevice(USER_ID, deviceId, deviceInfo());

        Map<String, Object> after = pushRow();
        assertEquals(before.get("push_token"), after.get("push_token"));
        assertEquals(before.get("push_channel"), after.get("push_channel"));
        assertEquals(before.get("push_app_id"), after.get("push_app_id"));
        assertEquals(before.get("updated_utc"), after.get("updated_utc"));
        assertTrue(device().getLastSeenTime().isAfter(seenBefore));
        Optional<Device> reloaded = deviceRepository.findByDeviceId(deviceId);
        assertTrue(reloaded.isPresent());
    }
}
