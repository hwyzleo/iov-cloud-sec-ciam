package net.hwyz.iov.cloud.sec.ciam.service.devicetoken;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import net.hwyz.iov.cloud.framework.common.constant.CustomHeaders;
import net.hwyz.iov.cloud.sec.ciam.service.adapter.web.controller.service.ServiceDeviceSessionController;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.OAuthAppService;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.config.CiamDeviceTokenProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * 设备会话撤销接口测试（SEC-CIAM-DSN-CR-005 §10.5，TC005-06）。
 * <p>
 * 调用方身份取平台调用方头 X-Caller-Service，不取请求体；未授权调用方返回 701303。
 */
class ServiceDeviceSessionControllerTest {

    private OAuthAppService oAuthAppService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        oAuthAppService = mock(OAuthAppService.class);
        CiamDeviceTokenProperties properties = new CiamDeviceTokenProperties();

        mockMvc = MockMvcBuilders.standaloneSetup(
                        new ServiceDeviceSessionController(oAuthAppService, properties))
                .setMessageConverters(new MappingJackson2HttpMessageConverter(
                        new ObjectMapper().setPropertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)))
                .build();
    }

    private static String body() {
        return """
                {"device_id": "IVI-SN-000001", "reason": "DEVICE_RETIRED"}
                """;
    }

    @Test
    @DisplayName("TC005-06：受信调用方 sec-viam 按设备撤销 → 返回撤销数量")
    void trustedCallerRevokes() throws Exception {
        when(oAuthAppService.revokeDeviceSession("IVI-SN-000001", null, "DEVICE_RETIRED")).thenReturn(1);

        mockMvc.perform(post("/api/service/device-session/v1/revoke")
                        .header(CustomHeaders.CALLER_SERVICE_NAME, "sec-viam")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.revokedSessions").value(1));

        verify(oAuthAppService).revokeDeviceSession("IVI-SN-000001", null, "DEVICE_RETIRED");
    }

    @Test
    @DisplayName("TC005-06：撤销幂等 —— 无活跃会话返回 0 仍为成功")
    void idempotentRevoke() throws Exception {
        when(oAuthAppService.revokeDeviceSession(any(), any(), any())).thenReturn(0);

        mockMvc.perform(post("/api/service/device-session/v1/revoke")
                        .header(CustomHeaders.CALLER_SERVICE_NAME, "sec-viam")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.revokedSessions").value(0));
    }

    @Test
    @DisplayName("TC005-06：未授权调用方 → 701303，且不执行撤销")
    void untrustedCallerRejected() throws Exception {
        mockMvc.perform(post("/api/service/device-session/v1/revoke")
                        .header(CustomHeaders.CALLER_SERVICE_NAME, "unknown-service")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("701303"));

        verifyNoInteractions(oAuthAppService);
    }

    @Test
    @DisplayName("TC005-06：缺少调用方头 → 701303")
    void missingCallerRejected() throws Exception {
        mockMvc.perform(post("/api/service/device-session/v1/revoke")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("701303"));

        verifyNoInteractions(oAuthAppService);
    }
}
