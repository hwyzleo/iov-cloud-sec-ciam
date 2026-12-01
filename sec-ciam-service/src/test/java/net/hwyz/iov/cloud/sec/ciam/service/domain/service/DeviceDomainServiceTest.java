package net.hwyz.iov.cloud.sec.ciam.service.domain.service;

import net.hwyz.iov.cloud.framework.common.exception.BusinessException;
import net.hwyz.iov.cloud.sec.ciam.service.application.dto.DeviceInfoDto;
import net.hwyz.iov.cloud.sec.ciam.service.common.exception.CiamErrorCode;
import net.hwyz.iov.cloud.sec.ciam.service.domain.enums.DeviceStatus;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.Device;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.DeviceRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;

import java.time.Instant;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 设备领域服务测试（SEC-CIAM-DSN-CR-009 D009-02/D009-05/D009-06，TC009-02/07/09）。
 * <p>
 * 断言“登录写 lastLogin+lastSeen、跨账号转移当前归属、同账号不转移、并发唯一键回退进入同一决策、
 * 转移未命中整体失败”等真实语义；单调保护的 SQL 行为由真实 MySQL 集成测试覆盖。
 */
class DeviceDomainServiceTest {

    private static final String DEVICE_ID = "device-cr009";
    private static final String NEW_USER = "user-b";
    private static final String FORMER_USER = "user-a";

    private DeviceRepository deviceRepository;
    private DeviceDomainService service;

    @BeforeEach
    void setUp() {
        deviceRepository = mock(DeviceRepository.class);
        service = new DeviceDomainService(deviceRepository);
    }

    private DeviceInfoDto deviceInfo() {
        return DeviceInfoDto.builder()
                .clientId("iphone-capp")
                .clientType("MOBILE")
                .deviceId(DEVICE_ID)
                .deviceOs("iOS 18")
                .appVersion("2.1.0")
                .language("zh-CN")
                .deviceFingerprint("fp-cr009")
                .build();
    }

    private Device existingDevice(String userId) {
        Device device = new Device();
        device.setDeviceId(DEVICE_ID);
        device.setUserId(userId);
        device.setClientType("MOBILE");
        device.setClientId("iphone-capp");
        device.setDeviceStatus(DeviceStatus.ACTIVE.getCode());
        device.setFirstLoginTime(Instant.parse("2026-11-01T00:00:00Z"));
        device.setLastLoginTime(Instant.parse("2026-11-01T00:00:00Z"));
        device.setLastSeenTime(Instant.parse("2026-11-01T00:00:00Z"));
        return device;
    }

    @Nested
    class RecordDeviceBasics {

        @Test
        @DisplayName("设备信息缺失时跳过且不触碰仓储")
        void missingDeviceInfo_skips() {
            assertNull(service.recordDevice(NEW_USER, DEVICE_ID, null));
            verifyNoInteractions(deviceRepository);
        }

        @Test
        @DisplayName("新设备插入即写入 lastLogin 与 lastSeen（同一事件时刻）")
        void newDevice_writesLoginAndSeenAtSameInstant() {
            when(deviceRepository.findByDeviceIdForUpdate(DEVICE_ID)).thenReturn(Optional.empty());
            when(deviceRepository.insert(any(Device.class))).thenReturn(1);

            DeviceRecordResult result = service.recordDevice(NEW_USER, DEVICE_ID, deviceInfo());

            assertFalse(result.ownershipChanged());
            assertNull(result.formerUserId());
            assertEquals(DEVICE_ID, result.deviceId());

            ArgumentCaptor<Device> captor = ArgumentCaptor.forClass(Device.class);
            verify(deviceRepository).insert(captor.capture());
            Device inserted = captor.getValue();
            assertEquals(NEW_USER, inserted.getUserId());
            assertNotNull(inserted.getLastLoginTime());
            assertNotNull(inserted.getLastSeenTime());
            assertEquals(inserted.getFirstLoginTime(), inserted.getLastLoginTime());
            assertEquals(inserted.getLastLoginTime(), inserted.getLastSeenTime());
            verify(deviceRepository, never()).recordLoginFact(anyString(), any(), any(), any());
        }

        @Test
        @DisplayName("已存在设备同账号登录：只更新登录事实，不转移归属、不清理")
        void sameOwner_updatesLoginFactOnly() {
            when(deviceRepository.findByDeviceIdForUpdate(DEVICE_ID))
                    .thenReturn(Optional.of(existingDevice(NEW_USER)));
            when(deviceRepository.recordLoginFact(eq(DEVICE_ID), any(Instant.class), eq("2.1.0"), eq("zh-CN")))
                    .thenReturn(1);

            DeviceRecordResult result = service.recordDevice(NEW_USER, DEVICE_ID, deviceInfo());

            assertFalse(result.ownershipChanged());
            assertNull(result.formerUserId());
            verify(deviceRepository).recordLoginFact(eq(DEVICE_ID), any(Instant.class), eq("2.1.0"), eq("zh-CN"));
            verify(deviceRepository, never()).transferOwnershipAndRecordLogin(any(), any(), any(), any(), any(), any());
        }

        @Test
        @DisplayName("并发首次登录唯一键冲突：回退必须重新加锁并进入同一归属决策")
        void duplicateKeyFallback_entersOwnershipDecision() {
            when(deviceRepository.findByDeviceIdForUpdate(DEVICE_ID))
                    .thenReturn(Optional.empty())
                    .thenReturn(Optional.of(existingDevice(FORMER_USER)));
            when(deviceRepository.insert(any(Device.class)))
                    .thenThrow(new DuplicateKeyException("uk_device_id"));
            when(deviceRepository.transferOwnershipAndRecordLogin(eq(DEVICE_ID), eq(FORMER_USER), eq(NEW_USER),
                    any(Instant.class), any(), any())).thenReturn(1);

            DeviceRecordResult result = service.recordDevice(NEW_USER, DEVICE_ID, deviceInfo());

            assertTrue(result.ownershipChanged());
            assertEquals(FORMER_USER, result.formerUserId());
            verify(deviceRepository).transferOwnershipAndRecordLogin(eq(DEVICE_ID), eq(FORMER_USER), eq(NEW_USER),
                    any(Instant.class), any(), any());
        }
    }

    @Nested
    class OwnershipTransferTests {

        @Test
        @DisplayName("A→B：转移当前 user_id 并返回旧归属账号")
        void differentOwner_transfersOwnership() {
            when(deviceRepository.findByDeviceIdForUpdate(DEVICE_ID))
                    .thenReturn(Optional.of(existingDevice(FORMER_USER)));
            when(deviceRepository.transferOwnershipAndRecordLogin(eq(DEVICE_ID), eq(FORMER_USER), eq(NEW_USER),
                    any(Instant.class), eq("2.1.0"), eq("zh-CN"))).thenReturn(1);

            DeviceRecordResult result = service.recordDevice(NEW_USER, DEVICE_ID, deviceInfo());

            assertTrue(result.ownershipChanged());
            assertEquals(FORMER_USER, result.formerUserId());
            verify(deviceRepository, never()).recordLoginFact(anyString(), any(), any(), any());
        }

        @Test
        @DisplayName("转移条件更新未命中：抛内部错误，不返回部分成功")
        void transferMissed_failsWholeOperation() {
            when(deviceRepository.findByDeviceIdForUpdate(DEVICE_ID))
                    .thenReturn(Optional.of(existingDevice(FORMER_USER)));
            when(deviceRepository.transferOwnershipAndRecordLogin(anyString(), anyString(), anyString(),
                    any(Instant.class), any(), any())).thenReturn(0);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> service.recordDevice(NEW_USER, DEVICE_ID, deviceInfo()));

            assertEquals(CiamErrorCode.INTERNAL_ERROR, ex.getErrorCode());
        }

        @Test
        @DisplayName("同账号登录更新未命中：抛内部错误，避免静默跳过登录事实")
        void sameOwnerUpdateMissed_fails() {
            when(deviceRepository.findByDeviceIdForUpdate(DEVICE_ID))
                    .thenReturn(Optional.of(existingDevice(NEW_USER)));
            when(deviceRepository.recordLoginFact(anyString(), any(Instant.class), any(), any())).thenReturn(0);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> service.recordDevice(NEW_USER, DEVICE_ID, deviceInfo()));

            assertEquals(CiamErrorCode.INTERNAL_ERROR, ex.getErrorCode());
        }
    }

    @Nested
    class LastSeenTests {

        @Test
        @DisplayName("刷新/推送事件通过定向单调方法推进最近活跃，0 行按幂等处理")
        void touchLastSeen_isIdempotentOnMiss() {
            when(deviceRepository.touchLastSeenTime(eq(DEVICE_ID), any(Instant.class))).thenReturn(0);

            assertDoesNotThrow(() -> service.touchLastSeenTime(DEVICE_ID, Instant.now()));
            verify(deviceRepository).touchLastSeenTime(eq(DEVICE_ID), any(Instant.class));
        }

        @Test
        @DisplayName("设备标识为空时不写库")
        void blankDeviceId_skips() {
            service.touchLastSeenTime("  ", Instant.now());
            verifyNoInteractions(deviceRepository);
        }
    }
}
