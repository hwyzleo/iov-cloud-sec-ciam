package net.hwyz.iov.cloud.sec.ciam.service.devicetoken;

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
 * IVI 设备令牌接口契约测试（SEC-CIAM-DSN-CR-005 §10.5，TC005-01/02）。
 * <p>
 * 只验证路由、DTO 契约与“请求体自报 client_type/vehicle_id/user_id 被忽略”，
 * 鉴权边界由过滤器测试覆盖（/api/ivi/auth/v1/token 在公开白名单）。
 */
class IviAuthControllerTest {

    private static final String GRANT = "urn:openiov:params:oauth:grant-type:device-identity";

    private OAuthAppService oAuthAppService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        oAuthAppService = mock(OAuthAppService.class);
        CiamDeviceTokenProperties properties = new CiamDeviceTokenProperties();

        // 与框架全局 Jackson 配置一致：外部 JSON 使用 snake_case，未知字段不报错
        ObjectMapper objectMapper = new ObjectMapper()
                .setPropertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE);
        objectMapper.disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

        mockMvc = MockMvcBuilders.standaloneSetup(
                        new IviAuthController(oAuthAppService, properties, new CiamBindingTicketProperties()))
                .setMessageConverters(new MappingJackson2HttpMessageConverter(objectMapper))
                .build();
    }

    private static String body(String grantType) {
        return """
                {
                  "grant_type": "%s",
                  "client_id": "ivi-capp",
                  "device_id": "IVI-SN-000001",
                  "proof_type": "MTLS_CERT",
                  "proof": "cHJvb2Y=",
                  "nonce": "nonce-0123456789abcdef",
                  "scope": "vehicle.activation",
                  "client_type": "TBOX",
                  "vehicle_id": "LSVAA00000000000",
                  "user_id": "user-hacked"
                }
                """.formatted(grantType);
    }

    @Test
    @DisplayName("TC005-01：POST /api/ivi/auth/v1/token 返回 access_token，无 refresh_token")
    void issueToken() throws Exception {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("access_token", "jwt-device-token");
        data.put("token_type", "Bearer");
        data.put("expires_in", 900);
        data.put("scope", "vehicle.activation");
        data.put("session_id", "session-device-1");
        when(oAuthAppService.handleDeviceIdentityGrant(anyString(), anyString(), anyString(),
                anyString(), anyString(), anyString())).thenReturn(data);

        mockMvc.perform(post("/api/ivi/auth/v1/token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(GRANT)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.access_token").value("jwt-device-token"))
                .andExpect(jsonPath("$.data.session_id").value("session-device-1"))
                .andExpect(jsonPath("$.data.refresh_token").doesNotExist());

        // TC005-02：请求体自报的 client_type / vehicle_id / user_id 不作为签发输入
        verify(oAuthAppService).handleDeviceIdentityGrant(
                eq("ivi-capp"), eq("IVI-SN-000001"), eq("MTLS_CERT"),
                eq("cHJvb2Y="), eq("nonce-0123456789abcdef"), eq("vehicle.activation"));
    }

    @Test
    @DisplayName("TC005-01：非设备身份 grant → 701330，且不调用应用服务")
    void unsupportedGrantRejected() throws Exception {
        mockMvc.perform(post("/api/ivi/auth/v1/token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("client_credentials")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("701330"));

        verifyNoInteractions(oAuthAppService);
    }

    @Test
    @DisplayName("缺必填字段（proof）→ 参数校验失败（701001），不调用应用服务")
    void missingProofRejected() throws Exception {
        String payload = """
                {"grant_type": "%s", "client_id": "ivi-capp", "proof_type": "MTLS_CERT",
                 "nonce": "nonce-0123456789abcdef"}
                """.formatted(GRANT);

        mockMvc.perform(post("/api/ivi/auth/v1/token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("701001"));

        verifyNoInteractions(oAuthAppService);
    }
}
