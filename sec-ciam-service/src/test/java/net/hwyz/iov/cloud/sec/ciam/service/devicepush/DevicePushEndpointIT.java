package net.hwyz.iov.cloud.sec.ciam.service.devicepush;

import net.hwyz.iov.cloud.sec.ciam.api.vo.PushTargetVo;
import net.hwyz.iov.cloud.sec.ciam.service.application.dto.DeviceInfoDto;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.DevicePushAppService;
import net.hwyz.iov.cloud.sec.ciam.service.common.security.FieldEncryptor;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.DevicePushEndpoint;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.DeviceRepository;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.DeviceDomainService;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.DevicePushReportCommand;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 设备推送端点真实 MySQL 集成测试（SEC-CIAM-DSN-CR-008 AC008-01～09、AC008-12）。
 * <p>
 * 覆盖 V1→V14 迁移、密文列宽度、上报→查询闭环、条件失效防误清、注销清理、
 * UTC 时间往返与登录回归（recordDevice 不覆盖推送列）。
 */
@SpringBootTest(classes = DevicePushItTestApplication.class)
class DevicePushEndpointIT extends DevicePushItBase {

    private static final String OWNER = "IT-CR008-U-" + RUN_SUFFIX;
    private static final String CLIENT_ID = "android-capp";
    private static final String TOKEN = "it-push-token-" + RUN_SUFFIX + "-abcdefghij";

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DevicePushAppService devicePushAppService;

    @Autowired
    private DeviceRepository deviceRepository;

    @Autowired
    private DeviceDomainService deviceDomainService;

    @Autowired
    private FieldEncryptor fieldEncryptor;

    // ---- helpers ----

    private String insertDevice(String deviceId, String userId, String clientType, int deviceStatus,
                               int rowValid) {
        jdbcTemplate.update("INSERT INTO ciam_device (device_id, user_id, client_type, client_id, "
                        + "device_status, row_valid, device_os) VALUES (?,?,?,?,?,?,?)",
                deviceId, userId, clientType, CLIENT_ID, deviceStatus, rowValid, "Android 15");
        return deviceId;
    }

    private DevicePushReportCommand command(String deviceId, String userId, String token) {
        return DevicePushReportCommand.builder()
                .userId(userId)
                .authenticatedClientId(CLIENT_ID)
                .authenticatedClientType("MOBILE")
                .deviceId(deviceId)
                .pushToken(token)
                .channel("JPUSH")
                .appId(CLIENT_ID)
                .os("Android 15")
                .build();
    }

    private Map<String, Object> pushRow(String deviceId) {
        return jdbcTemplate.queryForMap("SELECT push_token, push_channel, push_app_id, "
                + "DATE_FORMAT(push_updated_time, '%Y-%m-%d %H:%i:%s.%f') AS updated_utc "
                + "FROM ciam_device WHERE device_id = ?", deviceId);
    }

    // ---- 迁移 ----

    @Test
    @DisplayName("AC008-12 V1→V14 迁移成功，四个推送列可空且宽度符合设计")
    void v14MigrationApplied() {
        Integer applied = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE version = '14' AND success = 1",
                Integer.class);
        assertEquals(1, applied, "V14 未成功应用");

        List<Map<String, Object>> columns = jdbcTemplate.queryForList(
                "SELECT column_name, data_type, character_maximum_length, datetime_precision, is_nullable "
                        + "FROM information_schema.columns WHERE table_schema = DATABASE() "
                        + "AND table_name = 'ciam_device' "
                        + "AND column_name IN ('push_token','push_channel','push_app_id','push_updated_time')");
        assertEquals(4, columns.size(), "V14 推送列缺失: " + columns);

        for (Map<String, Object> column : columns) {
            String name = text(column, "COLUMN_NAME");
            assertEquals("YES", text(column, "IS_NULLABLE"),
                    name + " 必须可空（应用回滚保留列）");
            Object dataType = text(column, "DATA_TYPE");
            if ("push_token".equalsIgnoreCase(name)) {
                assertEquals(256, numberOf(column, "CHARACTER_MAXIMUM_LENGTH"));
                assertEquals("varchar", String.valueOf(dataType).toLowerCase());
            } else if ("push_channel".equalsIgnoreCase(name)) {
                assertEquals(32, numberOf(column, "CHARACTER_MAXIMUM_LENGTH"));
            } else if ("push_app_id".equalsIgnoreCase(name)) {
                assertEquals(64, numberOf(column, "CHARACTER_MAXIMUM_LENGTH"));
            } else {
                assertEquals("datetime", String.valueOf(dataType).toLowerCase());
                assertEquals(3, numberOf(column, "DATETIME_PRECISION"));
            }
        }
    }

    private static String text(Map<String, Object> row, String key) {
        Object value = row.get(key) != null ? row.get(key) : row.get(key.toLowerCase());
        assertNotNull(value, "information_schema 缺少列 " + key);
        return String.valueOf(value);
    }

    private static int numberOf(Map<String, Object> row, String key) {
        return Integer.parseInt(text(row, key));
    }

    // ---- 上报 → 查询闭环 ----

    @Test
    @DisplayName("AC008-01/07 上报落库为密文，查询取回原值且 push_updated_time 为 UTC")
    void reportThenQueryRoundTrip() {
        String deviceId = insertDevice("IT-CR008-RT-" + RUN_SUFFIX, OWNER, "MOBILE", 1, 1);

        devicePushAppService.reportEndpoint(command(deviceId, OWNER, TOKEN));

        Map<String, Object> row = pushRow(deviceId);
        String cipher = String.valueOf(row.get("push_token"));
        assertNotEquals(TOKEN, cipher, "数据库不得保存明文 token");
        assertFalse(cipher.contains(TOKEN));
        assertTrue(cipher.length() <= 256, "密文超出列宽: " + cipher.length());
        assertEquals("JPUSH", row.get("push_channel"));
        assertEquals(CLIENT_ID, row.get("push_app_id"));

        List<PushTargetVo> targets = devicePushAppService.findPushTargets(OWNER);
        PushTargetVo target = targets.stream()
                .filter(t -> deviceId.equals(t.getDeviceId()))
                .findFirst().orElseThrow();
        assertEquals(TOKEN, target.getPushToken());
        assertEquals("JPUSH", target.getChannel());
        assertEquals(CLIENT_ID, target.getAppId());
        assertEquals("MOBILE", target.getClientType());

        // UTC 往返：仓储读出的 Instant 与数据库 UTC 墙钟一致（毫秒精度）
        DevicePushEndpoint endpoint = deviceRepository.findPushEndpointByDeviceId(deviceId).orElseThrow();
        String dbUtc = String.valueOf(row.get("updated_utc"));
        String expectedUtc = endpoint.getPushUpdatedTime().toString()
                .replace("T", " ").replace("Z", "");
        assertEquals(expectedUtc.substring(0, 19), dbUtc.substring(0, 19),
                "push_updated_time 必须以 UTC 存储: db=" + dbUtc + " read=" + expectedUtc);
        assertTrue(Math.abs(endpoint.getPushUpdatedTime().toEpochMilli()
                - Instant.now().toEpochMilli()) < 300_000, "上报时间应为当前时刻");
    }

    @Test
    @DisplayName("AC008-01/07 128 字节最长 token 的密文不超列宽且可解密回原值")
    void maxLengthTokenFitsColumn() {
        String deviceId = insertDevice("IT-CR008-MAX-" + RUN_SUFFIX, OWNER, "MOBILE", 1, 1);
        String token = "a".repeat(128);

        devicePushAppService.reportEndpoint(command(deviceId, OWNER, token));

        String cipher = String.valueOf(pushRow(deviceId).get("push_token"));
        assertTrue(cipher.length() <= 256, "128 字节 token 密文超列宽: " + cipher.length());
        assertEquals(token, fieldEncryptor.decrypt(cipher));
    }

    @Test
    @DisplayName("AC008-01 重复上报只更新四列，不新增设备行且密文随机 IV 不同")
    void repeatedReportDoesNotInsert() {
        String deviceId = insertDevice("IT-CR008-IDEM-" + RUN_SUFFIX, OWNER, "MOBILE", 1, 1);
        Integer before = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM ciam_device WHERE device_id = ?", Integer.class, deviceId);

        devicePushAppService.reportEndpoint(command(deviceId, OWNER, TOKEN));
        String firstCipher = String.valueOf(pushRow(deviceId).get("push_token"));
        devicePushAppService.reportEndpoint(command(deviceId, OWNER, "second-" + TOKEN));
        String secondCipher = String.valueOf(pushRow(deviceId).get("push_token"));

        Integer after = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM ciam_device WHERE device_id = ?", Integer.class, deviceId);
        assertEquals(before, after, "重复上报不得新增设备行");
        assertNotEquals(firstCipher, secondCipher, "随机 IV 应产生不同密文");
        assertEquals("second-" + TOKEN, fieldEncryptor.decrypt(secondCipher));
    }

    @Test
    @DisplayName("AC008-03 显式空 token 清空三项并保留/刷新上报时间")
    void blankReportClearsEndpoint() {
        String deviceId = insertDevice("IT-CR008-CLR-" + RUN_SUFFIX, OWNER, "MOBILE", 1, 1);
        devicePushAppService.reportEndpoint(command(deviceId, OWNER, TOKEN));

        devicePushAppService.reportEndpoint(command(deviceId, OWNER, "   "));

        Map<String, Object> row = pushRow(deviceId);
        assertNull(row.get("push_token"));
        assertNull(row.get("push_channel"));
        assertNull(row.get("push_app_id"));
        assertNotNull(row.get("updated_utc"), "清除也必须更新最后上报时间");
    }

    // ---- 查询过滤 ----

    @Test
    @DisplayName("AC008-04/05 查询仅返回 MOBILE+有效+token 非空设备，其它为空列表")
    void pushTargetsFiltering() {
        String filterOwner = "IT-CR008-FLT-" + RUN_SUFFIX;
        String activeMobile = insertDevice("IT-CR008-F1-" + RUN_SUFFIX, filterOwner, "MOBILE", 1, 1);
        String inactiveMobile = insertDevice("IT-CR008-F2-" + RUN_SUFFIX, filterOwner, "MOBILE", 0, 1);
        String iviDevice = insertDevice("IT-CR008-F3-" + RUN_SUFFIX, filterOwner, "IVI", 1, 1);
        String noToken = insertDevice("IT-CR008-F4-" + RUN_SUFFIX, filterOwner, "MOBILE", 1, 1);
        String invalidRow = insertDevice("IT-CR008-F5-" + RUN_SUFFIX, filterOwner, "MOBILE", 1, 0);

        // 有效目标通过正式上报写入
        devicePushAppService.reportEndpoint(command(activeMobile, filterOwner, TOKEN));
        // 非目标行直接写库模拟历史/异常数据（上报接口拒绝非手机端设备）
        for (String device : List.of(inactiveMobile, iviDevice, invalidRow)) {
            jdbcTemplate.update("UPDATE ciam_device SET push_token = ?, push_channel = 'JPUSH', "
                    + "push_app_id = ?, push_updated_time = UTC_TIMESTAMP(3) WHERE device_id = ?",
                    fieldEncryptor.encrypt(TOKEN), CLIENT_ID, device);
        }

        List<PushTargetVo> targets = devicePushAppService.findPushTargets(filterOwner);
        assertEquals(1, targets.size(), "过滤结果应只有一台有效手机端设备: " + targets);
        assertEquals(activeMobile, targets.get(0).getDeviceId());
        assertNotEquals(noToken, targets.get(0).getDeviceId());
        assertNull(jdbcTemplate.queryForObject(
                "SELECT push_token FROM ciam_device WHERE device_id = ?", String.class, noToken));

        assertTrue(devicePushAppService.findPushTargets("IT-CR008-NONE-" + RUN_SUFFIX).isEmpty(),
                "无目标必须返回空列表");
    }

    // ---- 条件失效 ----

    @Test
    @DisplayName("AC008-06 失效仅清除匹配 token，旧 token 不误清新上报值")
    void conditionalInvalidate() {
        String deviceId = insertDevice("IT-CR008-INV-" + RUN_SUFFIX, OWNER, "MOBILE", 1, 1);
        String firstToken = "first-" + TOKEN;
        String secondToken = "second-" + TOKEN;

        devicePushAppService.reportEndpoint(command(deviceId, OWNER, firstToken));
        String firstCipher = String.valueOf(pushRow(deviceId).get("push_token"));

        // 新 token 上报后，通道侧旧 token 的失效结论不得清除新值
        devicePushAppService.reportEndpoint(command(deviceId, OWNER, secondToken));
        assertFalse(devicePushAppService.invalidate(deviceId, firstToken, "CHANNEL_UNREGISTERED"));
        assertEquals(secondToken, fieldEncryptor.decrypt(String.valueOf(pushRow(deviceId).get("push_token"))));

        // 匹配时清除三个端点列，保留最后上报时间
        Object updatedBefore = pushRow(deviceId).get("updated_utc");
        assertTrue(devicePushAppService.invalidate(deviceId, secondToken, "CHANNEL_UNREGISTERED"));
        Map<String, Object> cleared = pushRow(deviceId);
        assertNull(cleared.get("push_token"));
        assertNull(cleared.get("push_channel"));
        assertNull(cleared.get("push_app_id"));
        assertEquals(String.valueOf(updatedBefore), String.valueOf(cleared.get("updated_utc")),
                "失效回写必须保留最后上报时间");

        // 重复/不存在/已清空均幂等成功
        assertFalse(devicePushAppService.invalidate(deviceId, secondToken, "CHANNEL_UNREGISTERED"));
        assertFalse(devicePushAppService.invalidate("IT-CR008-MISSING-" + RUN_SUFFIX,
                secondToken, "CHANNEL_UNREGISTERED"));
        assertFalse(firstCipher.isBlank());
    }

    // ---- 生命周期 ----

    @Test
    @DisplayName("AC008-08 账号清理清空四列并保留设备行")
    void lifecycleCleanupClearsAllColumns() {
        String cleanupOwner = "IT-CR008-LC-" + RUN_SUFFIX;
        String deviceA = insertDevice("IT-CR008-LC1-" + RUN_SUFFIX, cleanupOwner, "MOBILE", 1, 1);
        String deviceB = insertDevice("IT-CR008-LC2-" + RUN_SUFFIX, cleanupOwner, "MOBILE", 1, 1);
        devicePushAppService.reportEndpoint(command(deviceA, cleanupOwner, TOKEN));
        devicePushAppService.reportEndpoint(command(deviceB, cleanupOwner, TOKEN));

        int affected = devicePushAppService.clearEndpointsForUser(cleanupOwner);
        assertEquals(2, affected);

        for (String deviceId : List.of(deviceA, deviceB)) {
            Map<String, Object> row = pushRow(deviceId);
            assertNull(row.get("push_token"));
            assertNull(row.get("push_channel"));
            assertNull(row.get("push_app_id"));
            assertNull(row.get("updated_utc"));
            Integer rows = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM ciam_device WHERE device_id = ?", Integer.class, deviceId);
            assertEquals(1, rows, "设备行必须保留");
        }
        assertTrue(devicePushAppService.findPushTargets(cleanupOwner).isEmpty());
    }

    @Test
    @DisplayName("AC008-08 登录 recordDevice 更新不得覆盖/清空推送列（FR-008-16 回归）")
    void recordDeviceDoesNotTouchPushColumns() {
        String deviceId = insertDevice("IT-CR008-REG-" + RUN_SUFFIX, OWNER, "MOBILE", 1, 1);
        devicePushAppService.reportEndpoint(command(deviceId, OWNER, TOKEN));
        String cipherBefore = String.valueOf(pushRow(deviceId).get("push_token"));

        deviceDomainService.recordDevice(OWNER, deviceId, DeviceInfoDto.builder()
                .deviceId(deviceId)
                .clientType("MOBILE")
                .clientId(CLIENT_ID)
                .appVersion("9.9.9")
                .language("zh-Hans")
                .build());

        Map<String, Object> row = pushRow(deviceId);
        assertEquals(cipherBefore, String.valueOf(row.get("push_token")), "登录更新不得覆盖 token 密文");
        assertEquals("JPUSH", row.get("push_channel"));
        assertEquals(CLIENT_ID, row.get("push_app_id"));
        assertEquals("9.9.9", jdbcTemplate.queryForObject(
                "SELECT app_version FROM ciam_device WHERE device_id = ?", String.class, deviceId));
    }

    // ---- MPT 只读 ----

    @Test
    @DisplayName("AC008-09 MPT 状态返回全部设备且只暴露脱敏后缀")
    void mptStatusMasked() {
        String statusOwner = "IT-CR008-MPT-" + RUN_SUFFIX;
        String configured = insertDevice("IT-CR008-M1-" + RUN_SUFFIX, statusOwner, "MOBILE", 1, 1);
        String unconfigured = insertDevice("IT-CR008-M2-" + RUN_SUFFIX, statusOwner, "MOBILE", 0, 1);
        devicePushAppService.reportEndpoint(command(configured, statusOwner, TOKEN));

        List<DevicePushAppService.DevicePushStatusView> views = devicePushAppService.listPushStatus(statusOwner);

        assertEquals(2, views.size(), "MPT 必须返回该用户全部设备（含未配置）");
        DevicePushAppService.DevicePushStatusView configuredView = views.stream()
                .filter(v -> configured.equals(v.deviceId())).findFirst().orElseThrow();
        DevicePushAppService.DevicePushStatusView unconfiguredView = views.stream()
                .filter(v -> unconfigured.equals(v.deviceId())).findFirst().orElseThrow();

        assertTrue(configuredView.pushConfigured());
        assertEquals(TOKEN.substring(TOKEN.length() - 4), configuredView.pushTokenSuffix());
        assertNotEquals(TOKEN, configuredView.pushTokenSuffix());
        assertFalse(unconfiguredView.pushConfigured());
        assertNull(unconfiguredView.pushTokenSuffix());
    }

    @Test
    @DisplayName("AC009 设备维度：按 deviceId 返回当前归属账号与脱敏状态，未知设备为空")
    void deviceScopeReturnsOwnerAndMaskedStatus() {
        String owner = "IT-CR009-MPT-" + RUN_SUFFIX;
        String device = insertDevice("IT-CR009-M1-" + RUN_SUFFIX, owner, "MOBILE", 1, 1);
        devicePushAppService.reportEndpoint(command(device, owner, TOKEN));

        Map<String, DevicePushAppService.DevicePushStatusView> views =
                devicePushAppService.listPushStatusByDeviceIds(
                        List.of(device, "IT-CR009-NONE-" + RUN_SUFFIX));

        assertEquals(1, views.size(), "设备表一行仅一个当前归属，设备维度最多一条");
        DevicePushAppService.DevicePushStatusView view = views.get(device);
        assertEquals(device, view.deviceId());
        assertEquals(owner, view.userId(), "设备维度必须返回当前归属账号");
        assertTrue(view.pushConfigured());
        assertEquals(TOKEN.substring(TOKEN.length() - 4), view.pushTokenSuffix());
        assertNotEquals(TOKEN, view.pushTokenSuffix());
        assertFalse(views.containsKey("IT-CR009-NONE-" + RUN_SUFFIX), "未命中设备不返回键");
    }

    @Test
    @DisplayName("AC008-09 审计记录不含完整 token，仅保留后 4 位")
    void auditDoesNotContainFullToken() {
        String deviceId = insertDevice("IT-CR008-AUD-" + RUN_SUFFIX, OWNER, "MOBILE", 1, 1);
        DevicePushItTestApplication.AUDIT_EVENTS.clear();

        devicePushAppService.reportEndpoint(command(deviceId, OWNER, TOKEN));
        devicePushAppService.invalidate(deviceId, TOKEN, "CHANNEL_UNREGISTERED");

        assertFalse(DevicePushItTestApplication.AUDIT_EVENTS.isEmpty(), "关键行为必须写审计");
        for (var event : DevicePushItTestApplication.AUDIT_EVENTS) {
            String snapshot = String.valueOf(event.getRequestSnapshot());
            assertFalse(snapshot.contains(TOKEN), "审计快照不得出现完整 token: " + snapshot);
            assertFalse(String.valueOf(event.getDeviceId()).contains(TOKEN));
        }
        assertTrue(DevicePushItTestApplication.AUDIT_EVENTS.stream()
                .anyMatch(e -> String.valueOf(e.getRequestSnapshot())
                        .contains(TOKEN.substring(TOKEN.length() - 4))), "审计应保留 token 后 4 位用于定位");
    }
}
