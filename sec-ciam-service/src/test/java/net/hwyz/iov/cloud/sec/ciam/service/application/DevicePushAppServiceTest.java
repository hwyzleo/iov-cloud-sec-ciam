package net.hwyz.iov.cloud.sec.ciam.service.application;

import net.hwyz.iov.cloud.framework.common.exception.BusinessException;
import net.hwyz.iov.cloud.sec.ciam.api.vo.PushTargetVo;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.DevicePushAppService;
import net.hwyz.iov.cloud.sec.ciam.service.common.audit.AuditEvent;
import net.hwyz.iov.cloud.sec.ciam.service.common.audit.AuditLogger;
import net.hwyz.iov.cloud.sec.ciam.service.common.exception.CiamErrorCode;
import net.hwyz.iov.cloud.sec.ciam.service.common.security.FieldEncryptor;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.DevicePushEndpoint;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.DeviceRepository;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.DevicePushDomainService;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.DevicePushReportCommand;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 设备推送端点应用服务测试（SEC-CIAM-DSN-CR-008 D008-02～D008-09 / AC008-01～09）。
 */
class DevicePushAppServiceTest {

    private static final String USER_ID = "U-008-1";
    private static final String CLIENT_ID = "android-capp";
    private static final String DEVICE_ID = "DEV-008-1";
    private static final String PLAIN_TOKEN = "push-token-plain-abcdefghijklmnop";
    private static final String MOBILE = "MOBILE";

    private DeviceRepository deviceRepository;
    private FieldEncryptor fieldEncryptor;
    private AuditLogger auditLogger;
    private DevicePushAppService service;

    @BeforeEach
    void setUp() {
        deviceRepository = mock(DeviceRepository.class);
        auditLogger = mock(AuditLogger.class);
        fieldEncryptor = new FieldEncryptor(
                Base64.getEncoder().encodeToString("0123456789abcdef0123456789abcdef"
                        .getBytes(StandardCharsets.UTF_8)));
        service = new DevicePushAppService(deviceRepository, fieldEncryptor,
                new DevicePushDomainService(), auditLogger);
    }

    // ---- helpers ----

    private DevicePushEndpoint endpoint(String ownerUserId, String pushCipher) {
        return DevicePushEndpoint.builder()
                .deviceId(DEVICE_ID)
                .userId(ownerUserId)
                .clientId(CLIENT_ID)
                .clientType(MOBILE)
                .deviceOs("Android 15")
                .deviceStatus(1)
                .pushTokenCipher(pushCipher)
                .pushChannel(pushCipher == null ? null : "JPUSH")
                .pushAppId(pushCipher == null ? null : CLIENT_ID)
                .pushUpdatedTime(pushCipher == null ? null : Instant.parse("2026-12-01T00:00:00Z"))
                .lastLoginTime(Instant.parse("2026-12-01T00:00:00Z"))
                .build();
    }

    private DevicePushReportCommand command(String pushToken) {
        return DevicePushReportCommand.builder()
                .userId(USER_ID)
                .authenticatedClientId(CLIENT_ID)
                .authenticatedClientType(MOBILE)
                .deviceId(DEVICE_ID)
                .pushToken(pushToken)
                .channel("JPUSH")
                .appId(CLIENT_ID)
                .os("Android 15")
                .build();
    }

    private String cipherOf(String plain) {
        return fieldEncryptor.encrypt(plain);
    }

    // ---- 上报与清除 ----

    @Nested
    class ReportEndpointTests {

        @Test
        @DisplayName("上报成功：密文覆盖四列，明文不落库且可解密回原值")
        void reportEncryptsAndOverwrites() {
            when(deviceRepository.findPushEndpointByDeviceId(DEVICE_ID))
                    .thenReturn(Optional.of(endpoint(USER_ID, null)));
            when(deviceRepository.updatePushEndpoint(anyString(), anyString(), anyString(), anyString(), any()))
                    .thenReturn(1);

            service.reportEndpoint(command(PLAIN_TOKEN));

            ArgumentCaptor<String> cipherCaptor = ArgumentCaptor.forClass(String.class);
            verify(deviceRepository).updatePushEndpoint(eq(DEVICE_ID), cipherCaptor.capture(),
                    eq("JPUSH"), eq(CLIENT_ID), any(Instant.class));
            String cipher = cipherCaptor.getValue();
            assertNotEquals(PLAIN_TOKEN, cipher);
            assertFalse(cipher.contains(PLAIN_TOKEN));
            assertEquals(PLAIN_TOKEN, fieldEncryptor.decrypt(cipher));
            // 上报不得新建设备行
            verify(deviceRepository, never()).insert(any());
            // 审计不得出现完整 token
            ArgumentCaptor<AuditEvent> auditCaptor = ArgumentCaptor.forClass(AuditEvent.class);
            verify(auditLogger).log(auditCaptor.capture());
            String snapshot = auditCaptor.getValue().getRequestSnapshot();
            assertFalse(snapshot.contains(PLAIN_TOKEN));
            assertTrue(snapshot.contains(PLAIN_TOKEN.substring(PLAIN_TOKEN.length() - 4)));
        }

        @Test
        @DisplayName("同一 deviceId 重复上报幂等覆盖，不新增行且随机 IV 产生不同密文")
        void repeatedReportOverwrites() {
            when(deviceRepository.findPushEndpointByDeviceId(DEVICE_ID))
                    .thenReturn(Optional.of(endpoint(USER_ID, null)));
            when(deviceRepository.updatePushEndpoint(anyString(), anyString(), anyString(), anyString(), any()))
                    .thenReturn(1);

            service.reportEndpoint(command(PLAIN_TOKEN));
            service.reportEndpoint(command(PLAIN_TOKEN));

            ArgumentCaptor<String> cipherCaptor = ArgumentCaptor.forClass(String.class);
            verify(deviceRepository, times(2)).updatePushEndpoint(eq(DEVICE_ID), cipherCaptor.capture(),
                    eq("JPUSH"), eq(CLIENT_ID), any(Instant.class));
            List<String> ciphers = cipherCaptor.getAllValues();
            assertNotEquals(ciphers.get(0), ciphers.get(1), "随机 IV 应产生不同密文");
            assertEquals(PLAIN_TOKEN, fieldEncryptor.decrypt(ciphers.get(0)));
            assertEquals(PLAIN_TOKEN, fieldEncryptor.decrypt(ciphers.get(1)));
            verify(deviceRepository, never()).insert(any());
        }

        @Test
        @DisplayName("显式空 token 清除端点并更新时间，不做加密更新")
        void blankTokenClears() {
            when(deviceRepository.findPushEndpointByDeviceId(DEVICE_ID))
                    .thenReturn(Optional.of(endpoint(USER_ID, cipherOf(PLAIN_TOKEN))));
            when(deviceRepository.clearPushEndpointOnReport(eq(DEVICE_ID), any(Instant.class))).thenReturn(1);

            service.reportEndpoint(command("   "));

            verify(deviceRepository).clearPushEndpointOnReport(eq(DEVICE_ID), any(Instant.class));
            verify(deviceRepository, never()).updatePushEndpoint(anyString(), anyString(), anyString(),
                    anyString(), any());
        }

        @Test
        @DisplayName("pushToken 字段缺失拒绝且不写库")
        void missingPushTokenRejected() {
            when(deviceRepository.findPushEndpointByDeviceId(DEVICE_ID))
                    .thenReturn(Optional.of(endpoint(USER_ID, null)));

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> service.reportEndpoint(command(null)));
            assertEquals(CiamErrorCode.INVALID_PARAM, ex.getErrorCode());
            assertNoPushWrites();
        }

        @Test
        @DisplayName("通道枚举非法拒绝且不写库")
        void invalidChannelRejected() {
            when(deviceRepository.findPushEndpointByDeviceId(DEVICE_ID))
                    .thenReturn(Optional.of(endpoint(USER_ID, null)));
            DevicePushReportCommand command = command(PLAIN_TOKEN);
            command.setChannel("BAIDU");

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> service.reportEndpoint(command));
            assertEquals(CiamErrorCode.INVALID_PARAM, ex.getErrorCode());
            assertNoPushWrites();
        }

        @Test
        @DisplayName("appId 与认证客户端或设备登记不一致拒绝且不写库")
        void appIdMismatchRejected() {
            when(deviceRepository.findPushEndpointByDeviceId(DEVICE_ID))
                    .thenReturn(Optional.of(endpoint(USER_ID, null)));

            DevicePushReportCommand wrongClient = command(PLAIN_TOKEN);
            wrongClient.setAppId("iphone-capp");
            assertEquals(CiamErrorCode.FORBIDDEN,
                    assertThrows(BusinessException.class,
                            () -> service.reportEndpoint(wrongClient)).getErrorCode());

            DevicePushReportCommand mismatchedDevice = command(PLAIN_TOKEN);
            mismatchedDevice.setAuthenticatedClientId("android-capp");
            mismatchedDevice.setAppId("android-capp");
            when(deviceRepository.findPushEndpointByDeviceId(DEVICE_ID))
                    .thenReturn(Optional.of(DevicePushEndpoint.builder()
                            .deviceId(DEVICE_ID).userId(USER_ID).clientId("iphone-capp")
                            .clientType(MOBILE).deviceStatus(1).build()));
            assertEquals(CiamErrorCode.FORBIDDEN,
                    assertThrows(BusinessException.class,
                            () -> service.reportEndpoint(mismatchedDevice)).getErrorCode());

            assertNoPushWrites();
        }

        @Test
        @DisplayName("设备不存在或不属于当前用户统一拒绝且不写库")
        void notOwnedDeviceRejected() {
            when(deviceRepository.findPushEndpointByDeviceId(DEVICE_ID)).thenReturn(Optional.empty());
            assertEquals(CiamErrorCode.FORBIDDEN,
                    assertThrows(BusinessException.class,
                            () -> service.reportEndpoint(command(PLAIN_TOKEN))).getErrorCode());

            when(deviceRepository.findPushEndpointByDeviceId(DEVICE_ID))
                    .thenReturn(Optional.of(endpoint("OTHER-USER", null)));
            assertEquals(CiamErrorCode.FORBIDDEN,
                    assertThrows(BusinessException.class,
                            () -> service.reportEndpoint(command(PLAIN_TOKEN))).getErrorCode());

            assertNoPushWrites();
        }

        @Test
        @DisplayName("设备登记为非手机端时拒绝，不得把 token 挂到车机行")
        void nonMobileDeviceRejected() {
            when(deviceRepository.findPushEndpointByDeviceId(DEVICE_ID))
                    .thenReturn(Optional.of(DevicePushEndpoint.builder()
                            .deviceId(DEVICE_ID).userId(USER_ID).clientId("ivi-capp")
                            .clientType("IVI").deviceStatus(1).build()));

            assertEquals(CiamErrorCode.FORBIDDEN,
                    assertThrows(BusinessException.class,
                            () -> service.reportEndpoint(command(PLAIN_TOKEN))).getErrorCode());
            assertNoPushWrites();
        }

        @Test
        @DisplayName("非 MOBILE 上下文拒绝，且不读取设备")
        void nonMobileRejected() {
            DevicePushReportCommand command = command(PLAIN_TOKEN);
            command.setAuthenticatedClientType("IVI");

            assertEquals(CiamErrorCode.FORBIDDEN,
                    assertThrows(BusinessException.class,
                            () -> service.reportEndpoint(command)).getErrorCode());
            verify(deviceRepository, never()).findPushEndpointByDeviceId(anyString());
        }

        @Test
        @DisplayName("缺少认证用户上下文按未认证拒绝")
        void missingUserRejected() {
            DevicePushReportCommand command = command(PLAIN_TOKEN);
            command.setUserId(null);

            assertEquals(CiamErrorCode.UNAUTHORIZED,
                    assertThrows(BusinessException.class,
                            () -> service.reportEndpoint(command)).getErrorCode());
            verify(deviceRepository, never()).findPushEndpointByDeviceId(anyString());
        }

        @Test
        @DisplayName("deviceId 缺失拒绝")
        void missingDeviceIdRejected() {
            DevicePushReportCommand command = command(PLAIN_TOKEN);
            command.setDeviceId("  ");

            assertEquals(CiamErrorCode.INVALID_PARAM,
                    assertThrows(BusinessException.class,
                            () -> service.reportEndpoint(command)).getErrorCode());
        }

        @Test
        @DisplayName("定向更新未命中按设备不存在显式失败")
        void updateMissFails() {
            when(deviceRepository.findPushEndpointByDeviceId(DEVICE_ID))
                    .thenReturn(Optional.of(endpoint(USER_ID, null)));
            when(deviceRepository.updatePushEndpoint(anyString(), anyString(), anyString(), anyString(), any()))
                    .thenReturn(0);

            assertEquals(CiamErrorCode.DEVICE_NOT_FOUND,
                    assertThrows(BusinessException.class,
                            () -> service.reportEndpoint(command(PLAIN_TOKEN))).getErrorCode());
        }

        private void assertNoPushWrites() {
            verify(deviceRepository, never()).updatePushEndpoint(anyString(), anyString(), anyString(),
                    anyString(), any());
            verify(deviceRepository, never()).clearPushEndpointOnReport(anyString(), any());
        }
    }

    // ---- UMR 查询 ----

    @Nested
    class QueryTests {

        @Test
        @DisplayName("查询返回解密后的目标且无匹配为空列表")
        void returnsDecryptedTargets() {
            when(deviceRepository.findPushTargetsByUserId(USER_ID)).thenReturn(List.of(
                    endpoint(USER_ID, cipherOf(PLAIN_TOKEN))));
            List<PushTargetVo> targets = service.findPushTargets(USER_ID);

            assertEquals(1, targets.size());
            PushTargetVo target = targets.get(0);
            assertEquals(DEVICE_ID, target.getDeviceId());
            assertEquals(CLIENT_ID, target.getClientId());
            assertEquals(MOBILE, target.getClientType());
            assertEquals(PLAIN_TOKEN, target.getPushToken());
            assertEquals("JPUSH", target.getChannel());
            assertEquals(CLIENT_ID, target.getAppId());
            assertNotNull(target.getLastLoginTime());

            when(deviceRepository.findPushTargetsByUserId("NO-TARGET")).thenReturn(List.of());
            assertTrue(service.findPushTargets("NO-TARGET").isEmpty());
        }

        @Test
        @DisplayName("userId 缺失按参数错误拒绝")
        void blankUserIdRejected() {
            assertEquals(CiamErrorCode.INVALID_PARAM,
                    assertThrows(BusinessException.class, () -> service.findPushTargets(" ")).getErrorCode());
            verify(deviceRepository, never()).findPushTargetsByUserId(anyString());
        }

        @Test
        @DisplayName("解密失败显式失败，不伪装成空列表")
        void decryptFailureFails() {
            when(deviceRepository.findPushTargetsByUserId(USER_ID)).thenReturn(List.of(
                    endpoint(USER_ID, "not-a-valid-ciphertext")));

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> service.findPushTargets(USER_ID));
            assertEquals(CiamErrorCode.INTERNAL_ERROR, ex.getErrorCode());
            assertFalse(String.valueOf(ex.getMessage()).contains("not-a-valid-ciphertext"));
        }
    }

    // ---- 失效回写 ----

    @Nested
    class InvalidateTests {

        @Test
        @DisplayName("token 匹配时按密文条件清除端点")
        void matchedTokenClears() {
            String cipher = cipherOf(PLAIN_TOKEN);
            when(deviceRepository.findPushEndpointByDeviceId(DEVICE_ID))
                    .thenReturn(Optional.of(endpoint(USER_ID, cipher)));
            when(deviceRepository.clearPushEndpointIfTokenMatches(DEVICE_ID, cipher)).thenReturn(1);

            assertTrue(service.invalidate(DEVICE_ID, PLAIN_TOKEN, "CHANNEL_UNREGISTERED"));
            verify(deviceRepository).clearPushEndpointIfTokenMatches(DEVICE_ID, cipher);
        }

        @Test
        @DisplayName("旧 token 不误清当前 token（幂等成功且不修改数据）")
        void staleTokenDoesNotClear() {
            when(deviceRepository.findPushEndpointByDeviceId(DEVICE_ID))
                    .thenReturn(Optional.of(endpoint(USER_ID, cipherOf("newly-reported-token"))));

            assertFalse(service.invalidate(DEVICE_ID, "old-invalidated-token", "CHANNEL_UNREGISTERED"));
            verify(deviceRepository, never()).clearPushEndpointIfTokenMatches(anyString(), anyString());
        }

        @Test
        @DisplayName("设备不存在或已清空幂等成功")
        void noEndpointIsNoop() {
            when(deviceRepository.findPushEndpointByDeviceId(DEVICE_ID)).thenReturn(Optional.empty());
            assertFalse(service.invalidate(DEVICE_ID, PLAIN_TOKEN, "CHANNEL_UNREGISTERED"));

            when(deviceRepository.findPushEndpointByDeviceId(DEVICE_ID))
                    .thenReturn(Optional.of(endpoint(USER_ID, null)));
            assertFalse(service.invalidate(DEVICE_ID, PLAIN_TOKEN, "CHANNEL_UNREGISTERED"));

            verify(deviceRepository, never()).clearPushEndpointIfTokenMatches(anyString(), anyString());
        }

        @Test
        @DisplayName("并发上报覆盖导致条件清除未命中时不误清")
        void concurrentOverwriteDoesNotClear() {
            String cipher = cipherOf(PLAIN_TOKEN);
            when(deviceRepository.findPushEndpointByDeviceId(DEVICE_ID))
                    .thenReturn(Optional.of(endpoint(USER_ID, cipher)));
            when(deviceRepository.clearPushEndpointIfTokenMatches(DEVICE_ID, cipher)).thenReturn(0);

            assertFalse(service.invalidate(DEVICE_ID, PLAIN_TOKEN, "CHANNEL_UNREGISTERED"));
        }

        @Test
        @DisplayName("参数非法显式失败")
        void invalidParamsRejected() {
            assertEquals(CiamErrorCode.INVALID_PARAM,
                    assertThrows(BusinessException.class,
                            () -> service.invalidate("  ", PLAIN_TOKEN, "R")).getErrorCode());
            assertEquals(CiamErrorCode.INVALID_PARAM,
                    assertThrows(BusinessException.class,
                            () -> service.invalidate(DEVICE_ID, " ", "R")).getErrorCode());
            assertEquals(CiamErrorCode.INVALID_PARAM,
                    assertThrows(BusinessException.class,
                            () -> service.invalidate(DEVICE_ID, PLAIN_TOKEN, "R".repeat(65))).getErrorCode());
            verify(deviceRepository, never()).findPushEndpointByDeviceId(anyString());
        }

        @Test
        @DisplayName("解密失败显式失败，不伪报成功")
        void decryptFailureFails() {
            when(deviceRepository.findPushEndpointByDeviceId(DEVICE_ID))
                    .thenReturn(Optional.of(endpoint(USER_ID, "broken-cipher")));

            assertEquals(CiamErrorCode.INTERNAL_ERROR,
                    assertThrows(BusinessException.class,
                            () -> service.invalidate(DEVICE_ID, PLAIN_TOKEN, "R")).getErrorCode());
            verify(deviceRepository, never()).clearPushEndpointIfTokenMatches(anyString(), anyString());
        }
    }

    // ---- MPT 只读状态 ----

    @Nested
    class PushStatusTests {

        @Test
        @DisplayName("已配置返回脱敏后缀，未配置返回空后缀且不返回完整 token")
        void statusIsMasked() {
            String shortToken = "abc";
            when(deviceRepository.findPushEndpointsByUserId(USER_ID)).thenReturn(List.of(
                    endpoint(USER_ID, cipherOf(PLAIN_TOKEN)),
                    DevicePushEndpoint.builder()
                            .deviceId("DEV-2").userId(USER_ID).clientId(CLIENT_ID)
                            .clientType(MOBILE).deviceOs("iOS 18").deviceStatus(0).build(),
                    DevicePushEndpoint.builder()
                            .deviceId("DEV-3").userId(USER_ID).clientId(CLIENT_ID)
                            .clientType(MOBILE).deviceOs("iOS 18").deviceStatus(1)
                            .pushTokenCipher(cipherOf(shortToken)).pushChannel("APNS")
                            .pushAppId(CLIENT_ID).build()));

            List<DevicePushAppService.DevicePushStatusView> views = service.listPushStatus(USER_ID);

            assertEquals(3, views.size());
            assertEquals(PLAIN_TOKEN.substring(PLAIN_TOKEN.length() - 4), views.get(0).pushTokenSuffix());
            assertTrue(views.get(0).pushConfigured());
            assertFalse(views.get(1).pushConfigured());
            assertNull(views.get(1).pushTokenSuffix());
            assertEquals("****", views.get(2).pushTokenSuffix());
            for (DevicePushAppService.DevicePushStatusView view : views) {
                assertNotEquals(PLAIN_TOKEN, view.pushTokenSuffix());
                assertNotEquals(shortToken, view.pushTokenSuffix());
            }
        }

        @Test
        @DisplayName("userId 缺失按参数错误拒绝")
        void blankUserIdRejected() {
            assertEquals(CiamErrorCode.INVALID_PARAM,
                    assertThrows(BusinessException.class, () -> service.listPushStatus(null)).getErrorCode());
        }

        @Test
        @DisplayName("设备维度：返回该设备当前账号与脱敏推送状态（设备行仅一个当前归属）")
        void deviceScopeReturnsOwnerAndMaskedStatus() {
            when(deviceRepository.findPushEndpointsByDeviceId(DEVICE_ID))
                    .thenReturn(List.of(endpoint(USER_ID, cipherOf(PLAIN_TOKEN))));

            List<DevicePushAppService.DevicePushStatusView> views = service.listPushStatusByDevice(DEVICE_ID);

            assertEquals(1, views.size());
            assertEquals(DEVICE_ID, views.get(0).deviceId());
            assertEquals(USER_ID, views.get(0).userId());
            assertTrue(views.get(0).pushConfigured());
            assertEquals(PLAIN_TOKEN.substring(PLAIN_TOKEN.length() - 4), views.get(0).pushTokenSuffix());
            assertNotEquals(PLAIN_TOKEN, views.get(0).pushTokenSuffix());
        }

        @Test
        @DisplayName("设备维度：设备不存在或未配推送返回空/未配置，不伪报错误")
        void deviceScopeEmptyOrUnconfigured() {
            when(deviceRepository.findPushEndpointsByDeviceId("DEV-NONE")).thenReturn(List.of());
            assertTrue(service.listPushStatusByDevice("DEV-NONE").isEmpty());

            when(deviceRepository.findPushEndpointsByDeviceId(DEVICE_ID))
                    .thenReturn(List.of(DevicePushEndpoint.builder()
                            .deviceId(DEVICE_ID).userId(USER_ID).clientId(CLIENT_ID)
                            .clientType(MOBILE).deviceStatus(1).build()));
            List<DevicePushAppService.DevicePushStatusView> unconfigured =
                    service.listPushStatusByDevice(DEVICE_ID);
            assertEquals(1, unconfigured.size());
            assertFalse(unconfigured.get(0).pushConfigured());
            assertNull(unconfigured.get(0).pushTokenSuffix());
        }

        @Test
        @DisplayName("设备维度：deviceId 缺失按参数错误拒绝")
        void blankDeviceIdRejected() {
            assertEquals(CiamErrorCode.INVALID_PARAM,
                    assertThrows(BusinessException.class,
                            () -> service.listPushStatusByDevice(" ")).getErrorCode());
        }
    }

    // ---- 最近活跃事实（SEC-CIAM-DSN-CR-009 D009-02）----

    @Nested
    class LastSeenTests {

        @Test
        @DisplayName("上报成功：与 push 字段同一事件时刻推进 lastSeen")
        void reportTouchesLastSeenWithSameEventTime() {
            when(deviceRepository.findPushEndpointByDeviceId(DEVICE_ID))
                    .thenReturn(Optional.of(endpoint(USER_ID, null)));
            when(deviceRepository.updatePushEndpoint(anyString(), anyString(), anyString(), anyString(), any()))
                    .thenReturn(1);

            service.reportEndpoint(command(PLAIN_TOKEN));

            ArgumentCaptor<Instant> pushTime = ArgumentCaptor.forClass(Instant.class);
            ArgumentCaptor<Instant> seenTime = ArgumentCaptor.forClass(Instant.class);
            verify(deviceRepository).updatePushEndpoint(eq(DEVICE_ID), anyString(), anyString(), anyString(),
                    pushTime.capture());
            verify(deviceRepository).touchLastSeenTime(eq(DEVICE_ID), seenTime.capture());
            assertEquals(pushTime.getValue(), seenTime.getValue());
        }

        @Test
        @DisplayName("主动清除成功：同样推进 lastSeen")
        void clearTouchesLastSeen() {
            when(deviceRepository.findPushEndpointByDeviceId(DEVICE_ID))
                    .thenReturn(Optional.of(endpoint(USER_ID, cipherOf(PLAIN_TOKEN))));
            when(deviceRepository.clearPushEndpointOnReport(eq(DEVICE_ID), any())).thenReturn(1);

            service.reportEndpoint(command("  "));

            verify(deviceRepository).touchLastSeenTime(eq(DEVICE_ID), any(Instant.class));
        }

        @Test
        @DisplayName("归属不符（701303/FORBIDDEN）：零写入，不推进 lastSeen")
        void ownershipMismatch_touchesNothing() {
            when(deviceRepository.findPushEndpointByDeviceId(DEVICE_ID))
                    .thenReturn(Optional.of(endpoint("other-user", cipherOf(PLAIN_TOKEN))));

            assertEquals(CiamErrorCode.FORBIDDEN, assertThrows(BusinessException.class,
                    () -> service.reportEndpoint(command(PLAIN_TOKEN))).getErrorCode());

            verify(deviceRepository, never()).touchLastSeenTime(anyString(), any());
            verify(deviceRepository, never()).updatePushEndpoint(any(), any(), any(), any(), any());
        }

        @Test
        @DisplayName("参数/非手机端/通道非法：零写入，不推进 lastSeen")
        void invalidRequests_touchNothing() {
            DevicePushEndpoint carDevice = DevicePushEndpoint.builder()
                    .deviceId(DEVICE_ID).userId(USER_ID).clientId(CLIENT_ID).clientType("IVI")
                    .deviceStatus(1).build();
            when(deviceRepository.findPushEndpointByDeviceId(DEVICE_ID))
                    .thenReturn(Optional.of(carDevice));

            assertEquals(CiamErrorCode.FORBIDDEN, assertThrows(BusinessException.class,
                    () -> service.reportEndpoint(command(PLAIN_TOKEN))).getErrorCode());

            when(deviceRepository.findPushEndpointByDeviceId(DEVICE_ID))
                    .thenReturn(Optional.of(endpoint(USER_ID, null)));
            DevicePushReportCommand badChannel = command(PLAIN_TOKEN);
            badChannel.setChannel("NOT_A_CHANNEL");
            assertEquals(CiamErrorCode.INVALID_PARAM, assertThrows(BusinessException.class,
                    () -> service.reportEndpoint(badChannel)).getErrorCode());

            verify(deviceRepository, never()).touchLastSeenTime(anyString(), any());
        }

        @Test
        @DisplayName("UMR 通道失效回写：保持 CR-008 语义，不推进 lastSeen")
        void umrInvalidate_doesNotTouchLastSeen() {
            String cipher = cipherOf(PLAIN_TOKEN);
            when(deviceRepository.findPushEndpointByDeviceId(DEVICE_ID))
                    .thenReturn(Optional.of(endpoint(USER_ID, cipher)));
            when(deviceRepository.clearPushEndpointIfTokenMatches(DEVICE_ID, cipher)).thenReturn(1);

            service.invalidate(DEVICE_ID, PLAIN_TOKEN, "UNREGISTERED");

            verify(deviceRepository, never()).touchLastSeenTime(anyString(), any());
        }
    }

    // ---- 生命周期清理 ----

    @Test
    @DisplayName("注销/删除清理按 userId 清空四列")
    void clearForUser() {
        when(deviceRepository.clearPushEndpointsByUserId(USER_ID)).thenReturn(2);

        assertEquals(2, service.clearEndpointsForUser(USER_ID));
        assertEquals(0, service.clearEndpointsForUser("  "));
        verify(deviceRepository, times(1)).clearPushEndpointsByUserId(USER_ID);
    }
}
