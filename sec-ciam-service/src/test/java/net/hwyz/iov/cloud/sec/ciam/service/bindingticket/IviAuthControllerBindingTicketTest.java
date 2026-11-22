package net.hwyz.iov.cloud.sec.ciam.service.bindingticket;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import net.hwyz.iov.cloud.sec.ciam.service.adapter.web.controller.ivi.IviAuthController;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.OAuthAppService;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.config.CiamBindingTicketProperties;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.config.CiamDeviceTokenProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * 车机绑定票据端点契约测试（SEC-CIAM-DSN-CR-006 D006-01，A006-01）。
 * <p>
 * 同一端点按 grant 分发：binding-ticket 必须携带 Authorization Bearer 设备令牌，
 * 请求体自报 client_type/vehicle_id/user_id 一律忽略，缺失票据不调用应用服务。
 */
class IviAuthControllerBindingTicketTest {

    private static final String BINDING_GRANT = "urn:openiov:params:oauth:grant-type:binding-ticket";
    private static final String DEVICE_GRANT = "urn:openiov:params:oauth:grant-type:device-identity";

    private OAuthAppService oAuthAppService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        oAuthAppService = mock(OAuthAppService.class);
        CiamDeviceTokenProperties deviceProperties = new CiamDeviceTokenProperties();
        CiamBindingTicketProperties bindingProperties = new CiamBindingTicketProperties();

        ObjectMapper objectMapper = new ObjectMapper()
                .setPropertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE);
        objectMapper.disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

        mockMvc = MockMvcBuilders.standaloneSetup(
                        new IviAuthController(oAuthAppService, deviceProperties, bindingProperties))
                .setMessageConverters(new MappingJackson2HttpMessageConverter(objectMapper))
                .build();
    }

    private static String body(String grantType, String ticket) {
        return """
                {
                  "grant_type": "%s",
                  "client_id": "ivi-capp",
                  "ticket": "%s",
                  "client_type": "TBOX",
                  "vehicle_id": "LSVAA00000000000",
                  "user_id": "user-hacked"
                }
                """.formatted(grantType, ticket == null ? "" : ticket);
    }

    @Test
    @DisplayName("A006-01：Bearer 设备令牌 + 票据 → 调用应用服务并透传响应")
    void bindingTicketIssued() throws Exception {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("access_token", "jwt-user-token");
        data.put("refresh_token", "refresh-token");
        data.put("vehicle_id", "LSVAA1234567890AB");
        data.put("client_type", "IVI");
        when(oAuthAppService.handleBindingTicketGrant(anyString(), anyString(), anyString()))
                .thenReturn(data);

        mockMvc.perform(post("/api/ivi/auth/v1/token")
                        .header("Authorization", "Bearer device-jwt")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(BINDING_GRANT, "ticket-1")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.access_token").value("jwt-user-token"))
                .andExpect(jsonPath("$.data.refresh_token").value("refresh-token"))
                .andExpect(jsonPath("$.data.client_type").value("IVI"));

        // 请求体自报的 client_type/vehicle_id/user_id 被忽略
        verify(oAuthAppService).handleBindingTicketGrant("device-jwt", "ivi-capp", "ticket-1");
    }

    @Test
    @DisplayName("缺少 Authorization 设备令牌 → 701304，且不调用应用服务")
    void missingDeviceTokenRejected() throws Exception {
        mockMvc.perform(post("/api/ivi/auth/v1/token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(BINDING_GRANT, "ticket-1")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("701304"));

        verifyNoInteractions(oAuthAppService);
    }

    @Test
    @DisplayName("缺少 ticket → 701001，且不调用应用服务")
    void missingTicketRejected() throws Exception {
        mockMvc.perform(post("/api/ivi/auth/v1/token")
                        .header("Authorization", "Bearer device-jwt")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(BINDING_GRANT, " ")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("701001"));

        verifyNoInteractions(oAuthAppService);
    }

    @Test
    @DisplayName("同一端点 device-identity 分发不受影响")
    void deviceGrantStillDispatched() throws Exception {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("access_token", "jwt-device-token");
        when(oAuthAppService.handleDeviceIdentityGrant(anyString(), anyString(), anyString(),
                anyString(), anyString(), anyString())).thenReturn(data);

        String payload = """
                {"grant_type": "%s", "client_id": "ivi-capp", "device_id": "IVI-SN-000001",
                 "proof_type": "MTLS_CERT", "proof": "cHJvb2Y=",
                 "nonce": "nonce-0123456789abcdef", "scope": "vehicle.activation"}
                """.formatted(DEVICE_GRANT);

        mockMvc.perform(post("/api/ivi/auth/v1/token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.access_token").value("jwt-device-token"));

        verify(oAuthAppService, never()).handleBindingTicketGrant(anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("未知 grant → 701330，且不调用应用服务")
    void unknownGrantRejected() throws Exception {
        mockMvc.perform(post("/api/ivi/auth/v1/token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("client_credentials", "ticket-1")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("701330"));

        verifyNoInteractions(oAuthAppService);
    }
}
