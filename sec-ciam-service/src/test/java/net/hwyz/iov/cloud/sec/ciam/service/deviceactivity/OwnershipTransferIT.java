package net.hwyz.iov.cloud.sec.ciam.service.deviceactivity;

import net.hwyz.iov.cloud.framework.common.exception.BusinessException;
import net.hwyz.iov.cloud.sec.ciam.service.application.dto.DeviceInfoDto;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.DevicePushAppService;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.DeviceQueryAppService;
import net.hwyz.iov.cloud.sec.ciam.service.domain.enums.SessionStatus;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.Device;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.Session;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.DeviceRepository;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.SessionRepository;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.DeviceDomainService;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.DevicePushReportCommand;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.DeviceRecordResult;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.RefreshTokenDomainService;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.SessionDomainService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 换账号当前归属与旧凭证收敛真实 MySQL 集成测试（SEC-CIAM-DSN-CR-009 AC009-05～08，TC009-06～09）。
 * <p>
 * 覆盖 A→B 归属转移后的列表/kick/推送/UMR/MPT 语义、旧手机会话与 Refresh Token 收敛范围
 * （不影响其它设备、其它账号与 IVI 会话）、并发换账号一致性、事务回滚与推送端点保留。
 */
@SpringBootTest(classes = DeviceActivityItTestApplication.class)
class OwnershipTransferIT extends DeviceActivityItBase {

    private static final String USER_A = "IT-CR009-A-" + RUN_SUFFIX;
    private static final String USER_B = "IT-CR009-B-" + RUN_SUFFIX;
    private static final String USER_C = "IT-CR009-C-" + RUN_SUFFIX;
    private static final String CLIENT_ID = "iphone-capp";
    private static final String TOKEN = "it-cr009-owner-token-abcdefghij";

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
    private RefreshTokenDomainService refreshTokenDomainService;

    @Autowired
    private DevicePushAppService devicePushAppService;

    @Autowired
    private DeviceQueryAppService deviceQueryAppService;

    @Autowired
    private TransactionTemplate transactionTemplate;

    private String deviceId;

    @BeforeEach
    void setUpDeviceId() {
        deviceId = "IT-CR009-OWN-" + RUN_SUFFIX + "-" + UUID.randomUUID().toString().substring(0, 8);
    }

    // ---- helpers ----

    private DeviceInfoDto deviceInfo(String device) {
        return DeviceInfoDto.builder()
                .clientId(CLIENT_ID)
                .clientType("MOBILE")
                .deviceId(device)
                .deviceOs("iOS 18")
                .appVersion("2.1.0")
                .language("zh-CN")
                .deviceFingerprint("fp-" + device)
                .build();
    }

    private DeviceRecordResult recordDevice(String userId, String device) {
        return deviceDomainService.recordDevice(userId, device, deviceInfo(device));
    }

    private Session openSession(String userId, String device, String clientType) {
        Session session = Session.builder()
                .sessionId(UUID.randomUUID().toString())
                .userId(userId)
                .deviceId(device)
                .clientId(CLIENT_ID)
                .clientType(clientType)
                .scope("openid profile")
                .riskLevel(0)
                .sessionStatus(SessionStatus.ACTIVE.getCode())
                .loginTime(DeviceActivityItTestApplication.now())
                .lastActiveTime(DeviceActivityItTestApplication.now())
                .expireTime(DeviceActivityItTestApplication.now().plusSeconds(86400))
                .build();
        sessionRepository.insert(session);
        return session;
    }

    private String issueRefresh(Session session) {
        return refreshTokenDomainService.issueRefreshToken(session.getUserId(), session.getSessionId(),
                CLIENT_ID, session.getExpireTime());
    }

    private DevicePushReportCommand pushCommand(String userId) {
        return DevicePushReportCommand.builder()
                .userId(userId)
                .authenticatedClientId(CLIENT_ID)
                .authenticatedClientType("MOBILE")
                .deviceId(deviceId)
                .pushToken(TOKEN)
                .channel("APNS")
                .appId(CLIENT_ID)
                .os("iOS 18")
                .build();
    }

    private Map<String, Object> sessionRow(String sessionId) {
        return jdbcTemplate.queryForMap(
                "SELECT session_status, logout_time FROM ciam_session WHERE session_id = ?", sessionId);
    }

    private List<Integer> tokenStatuses(String sessionId) {
        return jdbcTemplate.queryForList(
                "SELECT token_status FROM ciam_refresh_token WHERE session_id = ?", Integer.class, sessionId);
    }

    private Device device() {
        return deviceRepository.findByDeviceId(deviceId).orElseThrow();
    }

    private Integer deviceStatus() {
        return jdbcTemplate.queryForObject(
                "SELECT device_status FROM ciam_device WHERE device_id = ?", Integer.class, deviceId);
    }

    // ---- TC009-07/08 A→B ----

    @Test
    @DisplayName("AC009-05/06/AC009-07 A→B：当前归属、列表/kick/推送/UMR/MPT 全部切换且仅收敛旧手机凭证")
    void transferOwnershipAndRevokeFormerOwnerMobileCredentialsOnly() {
        recordDevice(USER_A, deviceId);
        devicePushAppService.reportEndpoint(pushCommand(USER_A));

        String otherDeviceA = deviceId + "-A2";
        String otherDeviceB = deviceId + "-B1";
        Session deviceSessionA = openSession(USER_A, deviceId, "MOBILE");
        Session otherSessionA = openSession(USER_A, otherDeviceA, "MOBILE");
        Session otherSessionB = openSession(USER_B, otherDeviceB, "MOBILE");
        Session iviSessionA = openSession(USER_A, deviceId, "IVI");
        issueRefresh(deviceSessionA);
        issueRefresh(otherSessionA);
        issueRefresh(otherSessionB);
        issueRefresh(iviSessionA);

        Map<String, Object> pushBefore = jdbcTemplate.queryForMap(
                "SELECT push_token, push_channel, push_app_id, "
                        + "DATE_FORMAT(push_updated_time, '%Y-%m-%d %H:%i:%s.%f') AS updated_utc "
                        + "FROM ciam_device WHERE device_id = ?", deviceId);
        Instant seenBefore = device().getLastSeenTime();

        DeviceRecordResult result = recordDevice(USER_B, deviceId);
        int revoked = sessionDomainService.revokeMobileSessionsOfFormerOwner(USER_A, deviceId);

        assertTrue(result.ownershipChanged());
        assertEquals(USER_A, result.formerUserId());
        assertEquals(1, revoked);
        assertEquals(USER_B, device().getUserId(), "设备当前归属必须为 B");
        assertTrue(device().getLastSeenTime().isAfter(seenBefore));

        // 旧账号在该设备的 MOBILE 会话 KICKED + logout_time + refresh 撤销
        Map<String, Object> deviceSessionRow = sessionRow(deviceSessionA.getSessionId());
        assertEquals(SessionStatus.KICKED.getCode(), ((Number) deviceSessionRow.get("session_status")).intValue());
        assertNotNull(deviceSessionRow.get("logout_time"));
        assertTrue(tokenStatuses(deviceSessionA.getSessionId()).stream().allMatch(status -> status == 3),
                "旧账号该设备 refresh 必须撤销");

        // 其它设备、其它账号、IVI 会话与令牌不受影响
        assertEquals(SessionStatus.ACTIVE.getCode(),
                ((Number) sessionRow(otherSessionA.getSessionId()).get("session_status")).intValue());
        assertEquals(SessionStatus.ACTIVE.getCode(),
                ((Number) sessionRow(otherSessionB.getSessionId()).get("session_status")).intValue());
        assertEquals(SessionStatus.ACTIVE.getCode(),
                ((Number) sessionRow(iviSessionA.getSessionId()).get("session_status")).intValue());
        assertTrue(tokenStatuses(otherSessionA.getSessionId()).stream().allMatch(status -> status == 1));
        assertTrue(tokenStatuses(otherSessionB.getSessionId()).stream().allMatch(status -> status == 1));
        assertTrue(tokenStatuses(iviSessionA.getSessionId()).stream().allMatch(status -> status == 1),
                "IVI 用户会话令牌不因手机归属转移被撤销");

        // 推送物理端点保留（token/channel/appId/最后上报时间）
        Map<String, Object> pushAfter = jdbcTemplate.queryForMap(
                "SELECT push_token, push_channel, push_app_id, "
                        + "DATE_FORMAT(push_updated_time, '%Y-%m-%d %H:%i:%s.%f') AS updated_utc "
                        + "FROM ciam_device WHERE device_id = ?", deviceId);
        assertEquals(pushBefore, pushAfter);

        // 旧账号推送上报 701303/FORBIDDEN 且零写入；新账号成功
        Instant seenAfterTransfer = device().getLastSeenTime();
        assertEquals(net.hwyz.iov.cloud.sec.ciam.service.common.exception.CiamErrorCode.FORBIDDEN,
                assertThrows(BusinessException.class,
                        () -> devicePushAppService.reportEndpoint(pushCommand(USER_A))).getErrorCode());
        assertEquals(seenAfterTransfer, device().getLastSeenTime());
        devicePushAppService.reportEndpoint(pushCommand(USER_B));
        assertTrue(device().getLastSeenTime().isAfter(seenAfterTransfer));

        // UMR 查询随当前归属：旧账号无目标，新账号可取回
        assertTrue(devicePushAppService.findPushTargets(USER_A).stream()
                .noneMatch(target -> deviceId.equals(target.getDeviceId())));
        assertTrue(devicePushAppService.findPushTargets(USER_B).stream()
                .anyMatch(target -> deviceId.equals(target.getDeviceId())));

        // MPT/账号设备列表随当前归属，且返回最近活跃
        assertTrue(deviceQueryAppService.queryUserDevices(USER_A).isEmpty()
                        || deviceQueryAppService.queryUserDevices(USER_A).stream()
                        .noneMatch(dto -> deviceId.equals(dto.getDeviceId())));
        assertTrue(deviceQueryAppService.queryUserDevices(USER_B).stream()
                .anyMatch(dto -> deviceId.equals(dto.getDeviceId()) && dto.getLastSeenTime() != null));

        // kick：旧所有者 FORBIDDEN；新所有者按既有行为下线设备
        assertEquals(net.hwyz.iov.cloud.sec.ciam.service.common.exception.CiamErrorCode.FORBIDDEN,
                assertThrows(BusinessException.class,
                        () -> sessionDomainService.kickDevice(deviceId, USER_A)).getErrorCode());
        sessionDomainService.kickDevice(deviceId, USER_B);
        assertEquals(0, deviceStatus(), "新所有者 kick 保持既有语义（设备置失效）");
    }

    @Test
    @DisplayName("同账号重复登录不触发跨账号清理")
    void sameAccountLoginDoesNotRevoke() {
        recordDevice(USER_A, deviceId);
        Session session = openSession(USER_A, deviceId, "MOBILE");
        issueRefresh(session);

        DeviceRecordResult result = recordDevice(USER_A, deviceId);

        assertFalse(result.ownershipChanged());
        assertEquals(SessionStatus.ACTIVE.getCode(),
                ((Number) sessionRow(session.getSessionId()).get("session_status")).intValue());
        assertTrue(tokenStatuses(session.getSessionId()).stream().allMatch(status -> status == 1));
    }

    // ---- TC009-09 并发与回滚 ----

    @Test
    @DisplayName("AC009-08 A/B 并发换账号：最终单一归属、无部分清理")
    void concurrentAccountSwitchKeepsSingleConsistentOwner() throws Exception {
        recordDevice(USER_A, deviceId);
        Session sessionA = openSession(USER_A, deviceId, "MOBILE");
        issueRefresh(sessionA);

        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            List<Future<?>> futures = List.of(
                    executor.submit(() -> switchAccount(start, USER_B)),
                    executor.submit(() -> switchAccount(start, USER_C)));
            start.countDown();
            for (Future<?> future : futures) {
                future.get(30, TimeUnit.SECONDS);
            }
        } finally {
            executor.shutdownNow();
        }

        String owner = device().getUserId();
        assertTrue(USER_B.equals(owner) || USER_C.equals(owner), "最终归属必须是其中一个登录账号：" + owner);
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM ciam_device WHERE device_id = ?", Integer.class, deviceId));
        assertEquals(SessionStatus.KICKED.getCode(),
                ((Number) sessionRow(sessionA.getSessionId()).get("session_status")).intValue());
        assertTrue(tokenStatuses(sessionA.getSessionId()).stream().allMatch(status -> status == 3));
        assertNotNull(device().getLastSeenTime());
    }

    private void switchAccount(CountDownLatch start, String newUser) {
        try {
            start.await(10, TimeUnit.SECONDS);
            transactionTemplate.execute(status -> {
                DeviceRecordResult result = recordDevice(newUser, deviceId);
                if (result != null && result.ownershipChanged()) {
                    sessionDomainService.revokeMobileSessionsOfFormerOwner(result.formerUserId(), deviceId);
                }
                return null;
            });
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    @Test
    @DisplayName("AC009-08 技术失败整体回滚：归属与活跃事实不留下部分成功")
    void transferRollsBackOnTechnicalFailure() {
        recordDevice(USER_A, deviceId);
        Instant seenBefore = device().getLastSeenTime();

        assertThrows(IllegalStateException.class, () -> transactionTemplate.execute(status -> {
            recordDevice(USER_B, deviceId);
            throw new IllegalStateException("模拟技术失败");
        }));

        assertEquals(USER_A, device().getUserId());
        assertEquals(seenBefore, device().getLastSeenTime());
    }
}
