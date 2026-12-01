package net.hwyz.iov.cloud.sec.ciam.service.adapter.web;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import net.hwyz.iov.cloud.framework.common.exception.BusinessException;
import net.hwyz.iov.cloud.framework.web.handler.GlobalExceptionHandler;
import net.hwyz.iov.cloud.sec.ciam.api.vo.PushTargetVo;
import net.hwyz.iov.cloud.sec.ciam.service.adapter.web.controller.service.ServiceDeviceController;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.DevicePushAppService;
import net.hwyz.iov.cloud.sec.ciam.service.common.exception.CiamErrorCode;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.config.CiamDevicePushProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 设备推送端点服务接口测试（SEC-CIAM-DSN-CR-008 D008-05/D008-06 / AC008-04～06）。
 * <p>
 * 覆盖：受信调用方 allowlist、查询返回裸列表、无匹配空列表、参数/解密失败显式失败、
 * 失效回写正常返回且不伪报成功。
 */
class ServiceDeviceControllerTest {

    private static final String CALLER = "edd-umr";

    private DevicePushAppService devicePushAppService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        devicePushAppService = mock(DevicePushAppService.class);
        CiamDevicePushProperties properties = new CiamDevicePushProperties();

        ServiceDeviceController controller = new ServiceDeviceController(devicePushAppService, properties);

        ObjectMapper objectMapper = new ObjectMapper();
        objectMapper.registerModule(new JavaTimeModule());
        objectMapper.disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setMessageConverters(new MappingJackson2HttpMessageConverter(objectMapper))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    @DisplayName("受信调用方查询返回推送目标列表（裸列表，无信封）")
    void queryReturnsRawList() throws Exception {
        when(devicePushAppService.findPushTargets("U-1")).thenReturn(List.of(
                PushTargetVo.builder().deviceId("DEV-1").clientId("android-capp")
                        .clientType("MOBILE").pushToken("token-1234").channel("JPUSH")
                        .appId("android-capp").lastLoginTime(Instant.parse("2026-12-01T00:00:00Z"))
                        .build()));

        mockMvc.perform(get("/api/service/device/v1/push-targets")
                        .param("userId", "U-1")
                        .header("X-Caller-Service", CALLER))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].deviceId").value("DEV-1"))
                .andExpect(jsonPath("$[0].pushToken").value("token-1234"));
    }

    @Test
    @DisplayName("无匹配目标返回空列表而非异常")
    void queryEmptyList() throws Exception {
        when(devicePushAppService.findPushTargets("U-EMPTY")).thenReturn(List.of());

        mockMvc.perform(get("/api/service/device/v1/push-targets")
                        .param("userId", "U-EMPTY")
                        .header("X-Caller-Service", CALLER))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray())
                .andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    @DisplayName("未登记调用方查询被拒绝（701303）且不返回设备数据")
    void queryForbiddenForUntrustedCaller() throws Exception {
        mockMvc.perform(get("/api/service/device/v1/push-targets")
                        .param("userId", "U-1")
                        .header("X-Caller-Service", "unknown-service"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value(CiamErrorCode.FORBIDDEN.getCode()));

        mockMvc.perform(get("/api/service/device/v1/push-targets").param("userId", "U-1"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value(CiamErrorCode.FORBIDDEN.getCode()));

        verify(devicePushAppService, never()).findPushTargets(anyString());
    }

    @Test
    @DisplayName("受信调用方失效回写正常返回（幂等语义由应用层保证）")
    void invalidateOk() throws Exception {
        mockMvc.perform(post("/api/service/device/v1/push-targets/invalidate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-Caller-Service", CALLER)
                        .content("{\"deviceId\":\"DEV-1\",\"pushToken\":\"token-1234\","
                                + "\"reason\":\"CHANNEL_UNREGISTERED\"}"))
                .andExpect(status().isOk());

        verify(devicePushAppService).invalidate("DEV-1", "token-1234", "CHANNEL_UNREGISTERED");
    }

    @Test
    @DisplayName("未登记调用方失效回写被拒绝且不修改数据")
    void invalidateForbiddenForUntrustedCaller() throws Exception {
        mockMvc.perform(post("/api/service/device/v1/push-targets/invalidate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-Caller-Service", "unknown-service")
                        .content("{\"deviceId\":\"DEV-1\",\"pushToken\":\"token-1234\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value(CiamErrorCode.FORBIDDEN.getCode()));

        verify(devicePushAppService, never()).invalidate(anyString(), anyString(), any());
    }

    @Test
    @DisplayName("技术失败显式失败，不伪报成功")
    void invalidateTechnicalFailureIsExplicit() throws Exception {
        doThrow(new BusinessException(CiamErrorCode.INTERNAL_ERROR, "推送 token 解密失败"))
                .when(devicePushAppService).invalidate(anyString(), anyString(), any());

        mockMvc.perform(post("/api/service/device/v1/push-targets/invalidate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-Caller-Service", CALLER)
                        .content("{\"deviceId\":\"DEV-1\",\"pushToken\":\"token-1234\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value(CiamErrorCode.INTERNAL_ERROR.getCode()));
    }
}
