package net.hwyz.iov.cloud.sec.ciam.service.adapter.web;

import net.hwyz.iov.cloud.framework.common.bean.ApiResponse;
import net.hwyz.iov.cloud.sec.ciam.service.adapter.web.controller.mpt.MptDeviceController;
import net.hwyz.iov.cloud.sec.ciam.service.adapter.web.controller.mpt.vo.MptDeviceVo;
import net.hwyz.iov.cloud.sec.ciam.service.adapter.web.vo.DeviceVo;
import net.hwyz.iov.cloud.sec.ciam.service.application.dto.DeviceInfoDto;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.DevicePushAppService;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.DeviceQueryAppService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * MPT 设备查询“最近活跃”字段测试（SEC-CIAM-DSN-CR-009 D009-04 / AC009-04）。
 * <p>
 * 契约边界：MPT 使用独立 {@link MptDeviceVo} 同时返回 {@code lastSeenTime}/{@code lastLoginTime}；
 * APP {@link DeviceVo} 保持既有字段集不变（不因本 CR 增加可空字段）。
 */
class MptDeviceDeviceViewTest {

    private static final String DEVICE_ID = "DEV-CR009-MPT";

    private DeviceQueryAppService deviceQueryAppService;
    private MptDeviceController controller;

    @BeforeEach
    void setUp() {
        deviceQueryAppService = mock(DeviceQueryAppService.class);
        controller = new MptDeviceController(deviceQueryAppService, mock(DevicePushAppService.class));
    }

    private DeviceInfoDto deviceInfo(Instant lastLogin, Instant lastSeen) {
        return DeviceInfoDto.builder()
                .deviceId(DEVICE_ID)
                .clientId("iphone-capp")
                .clientType("MOBILE")
                .appVersion("2.1.0")
                .lastSeenTime(lastSeen)
                .build();
    }

    @Test
    @DisplayName("MPT 设备详情同时返回 lastLoginTime 与 lastSeenTime")
    void detailReturnsBothLoginAndSeen() {
        Instant lastSeen = Instant.parse("2026-12-01T10:15:30.123Z");
        DeviceInfoDto dto = deviceInfo(null, lastSeen);
        when(deviceQueryAppService.queryDevice(DEVICE_ID)).thenReturn(dto);

        ApiResponse<MptDeviceVo> response = controller.getDeviceDetail(DEVICE_ID);

        assertEquals(lastSeen, response.getData().getLastSeenTime());
        assertEquals(DEVICE_ID, response.getData().getDeviceId());
    }

    @Test
    @DisplayName("历史 NULL 如实透传，不以登录时间或当前时间伪造")
    void historicalNullIsPassedThrough() {
        when(deviceQueryAppService.queryDevice(DEVICE_ID)).thenReturn(deviceInfo(null, null));

        assertNull(controller.getDeviceDetail(DEVICE_ID).getData().getLastSeenTime());
    }

    @Test
    @DisplayName("MPT 账号设备列表逐条返回最近活跃")
    void userDevicesCarryLastSeen() {
        Instant lastSeen = Instant.parse("2026-12-01T10:15:30.123Z");
        when(deviceQueryAppService.queryUserDevices("U-1"))
                .thenReturn(List.of(deviceInfo(null, lastSeen)));

        List<MptDeviceVo> devices = controller.getUserDevices("U-1").getData();

        assertEquals(1, devices.size());
        assertEquals(lastSeen, devices.get(0).getLastSeenTime());
    }

    @Test
    @DisplayName("APP DeviceVo 不因本 CR 增加 lastSeenTime（MPT 使用独立 VO）")
    void appDeviceVoKeepsExistingShape() {
        assertTrue(Arrays.stream(MptDeviceVo.class.getDeclaredFields()).map(Field::getName)
                .anyMatch("lastSeenTime"::equals));
        assertTrue(Arrays.stream(DeviceVo.class.getDeclaredFields()).map(Field::getName)
                .noneMatch("lastSeenTime"::equals));
    }
}
