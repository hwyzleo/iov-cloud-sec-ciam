package net.hwyz.iov.cloud.sec.ciam.service.adapter.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import net.hwyz.iov.cloud.framework.security.annotation.RequiresPermissions;
import net.hwyz.iov.cloud.framework.web.handler.GlobalExceptionHandler;
import net.hwyz.iov.cloud.sec.ciam.service.adapter.web.controller.mpt.MptDeviceController;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.DevicePushAppService;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.DeviceQueryAppService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;

import java.lang.reflect.Method;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * MPT 设备推送状态只读接口测试（SEC-CIAM-DSN-CR-008 D008-09 / AC008-09～10）。
 * <p>
 * 权限点以注解断言锁定（与 MKT-CMS 的 MPT 权限测试口径一致）：
 * 服务端授权是最终边界，前端隐藏不能替代；权限点入库属 edd-mpt 跨项目事项。
 */
class MptDevicePushStatusControllerTest {

    private static final String PERMISSION = "user:account:device:push:view";
    private static final String FULL_TOKEN = "push-token-full-value-1234";

    private DevicePushAppService devicePushAppService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        devicePushAppService = mock(DevicePushAppService.class);
        MptDeviceController controller = new MptDeviceController(
                mock(DeviceQueryAppService.class), devicePushAppService);

        ObjectMapper objectMapper = new ObjectMapper();
        objectMapper.registerModule(new JavaTimeModule());

        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setMessageConverters(new MappingJackson2HttpMessageConverter(objectMapper))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    @DisplayName("推送状态接口必须声明独立权限点 user:account:device:push:view")
    void permissionDeclared() throws Exception {
        Method method = MptDeviceController.class.getDeclaredMethod("getDevicePushStatus", String.class);
        RequiresPermissions permission = method.getAnnotation(RequiresPermissions.class);
        assertNotNull(permission, "MPT 推送状态接口缺少权限点");
        assertTrue(List.of(permission.value()).contains(PERMISSION),
                "权限点不匹配: " + List.of(permission.value()));

        GetMapping mapping = method.getAnnotation(GetMapping.class);
        assertNotNull(mapping);
        assertTrue(List.of(mapping.value()).contains("/devices/push-targets"));
    }

    @Test
    @DisplayName("返回脱敏后缀与配置状态，响应体不出现完整 token")
    void returnsMaskedStatus() throws Exception {
        when(devicePushAppService.listPushStatus("U-1")).thenReturn(List.of(
                new DevicePushAppService.DevicePushStatusView("DEV-1", "U-1", "android-capp", "MOBILE",
                        "Android 15", 1, true, FULL_TOKEN.substring(FULL_TOKEN.length() - 4),
                        "JPUSH", "android-capp", Instant.parse("2026-12-01T00:00:00Z"),
                        Instant.parse("2026-11-30T00:00:00Z")),
                new DevicePushAppService.DevicePushStatusView("DEV-2", "U-1", "iphone-capp", "MOBILE",
                        "iOS 18", 0, false, null, null, null, null, null)));

        String body = mockMvc.perform(get("/api/mpt/device/v1/devices/push-targets")
                        .param("userId", "U-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("000000"))
                .andExpect(jsonPath("$.data[0].userId").value("U-1"))
                .andExpect(jsonPath("$.data[0].pushConfigured").value(true))
                .andExpect(jsonPath("$.data[0].pushTokenSuffix").value("1234"))
                .andExpect(jsonPath("$.data[0].channel").value("JPUSH"))
                .andExpect(jsonPath("$.data[0].appId").value("android-capp"))
                .andExpect(jsonPath("$.data[0].deviceStatus").value(1))
                .andExpect(jsonPath("$.data[1].pushConfigured").value(false))
                .andExpect(jsonPath("$.data[1].pushTokenSuffix").doesNotExist())
                .andReturn().getResponse().getContentAsString();

        assertFalse(body.contains(FULL_TOKEN), "MPT 响应不得出现完整 token");
        assertFalse(body.contains("pushToken\""), "MPT 响应不得包含完整 token 字段");
    }

    @Test
    @DisplayName("空列表正常返回，不报错")
    void emptyList() throws Exception {
        when(devicePushAppService.listPushStatus("U-EMPTY")).thenReturn(List.of());

        mockMvc.perform(get("/api/mpt/device/v1/devices/push-targets").param("userId", "U-EMPTY"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.data").isArray())
                .andExpect(jsonPath("$.data.length()").value(0));
    }

    @Test
    @DisplayName("接口失败显式返回错误码，不返回半成品数据")
    void failureIsExplicit() throws Exception {
        doThrow(new net.hwyz.iov.cloud.framework.common.exception.BusinessException(
                net.hwyz.iov.cloud.sec.ciam.service.common.exception.CiamErrorCode.INTERNAL_ERROR,
                "推送 token 解密失败")).when(devicePushAppService).listPushStatus(anyString());

        mockMvc.perform(get("/api/mpt/device/v1/devices/push-targets").param("userId", "U-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code")
                        .value(net.hwyz.iov.cloud.sec.ciam.service.common.exception.CiamErrorCode
                                .INTERNAL_ERROR.getCode()));
    }

    @Test
    @DisplayName("设备维度推送状态接口复用同一权限点并按 deviceId 查询")
    void deviceScopePermissionAndPath() throws Exception {
        Method method = MptDeviceController.class.getDeclaredMethod(
                "getDevicePushStatusByDevice", List.class, String.class);
        RequiresPermissions permission = method.getAnnotation(RequiresPermissions.class);
        assertNotNull(permission, "设备维度推送状态接口缺少权限点");
        assertTrue(List.of(permission.value()).contains(PERMISSION), "权限点不匹配");

        GetMapping mapping = method.getAnnotation(GetMapping.class);
        assertNotNull(mapping);
        assertTrue(List.of(mapping.value()).contains("/devices/push-status"));
    }

    @Test
    @DisplayName("设备维度批量返回当前账号与脱敏推送状态，未命中返回空列表")
    void deviceScopeReturnsOwnerAndMaskedStatus() throws Exception {
        when(devicePushAppService.listPushStatusByDeviceIds(List.of("DEV-1", "DEV-2"))).thenReturn(Map.of(
                "DEV-1", new DevicePushAppService.DevicePushStatusView("DEV-1", "U-9", "iphone-capp", "MOBILE",
                        "iOS 18", 1, true, FULL_TOKEN.substring(FULL_TOKEN.length() - 4),
                        "APNS", "iphone-capp", Instant.parse("2026-12-01T00:00:00Z"),
                        Instant.parse("2026-11-30T00:00:00Z"))));

        String body = mockMvc.perform(get("/api/mpt/device/v1/devices/push-status")
                        .param("deviceIds", "DEV-1,DEV-2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].deviceId").value("DEV-1"))
                .andExpect(jsonPath("$.data[0].userId").value("U-9"))
                .andExpect(jsonPath("$.data[0].pushTokenSuffix").value("1234"))
                .andReturn().getResponse().getContentAsString();
        assertFalse(body.contains(FULL_TOKEN), "设备维度响应不得出现完整 token");

        // 单设备兼容别名
        when(devicePushAppService.listPushStatusByDeviceIds(List.of("DEV-1"))).thenReturn(Map.of());
        mockMvc.perform(get("/api/mpt/device/v1/devices/push-status").param("deviceId", "DEV-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(0));
    }

    @Test
    @DisplayName("设备维度缺少 deviceId/deviceIds 显式返回参数错误")
    void deviceScopeMissingIdsIsExplicit() throws Exception {
        mockMvc.perform(get("/api/mpt/device/v1/devices/push-status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(
                        net.hwyz.iov.cloud.sec.ciam.service.common.exception.CiamErrorCode
                                .INVALID_PARAM.getCode()));
    }
}
