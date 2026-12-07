package net.hwyz.iov.cloud.sec.ciam.service.appkey;

import net.hwyz.iov.cloud.framework.web.context.SecurityContextHolder;
import net.hwyz.iov.cloud.framework.web.handler.GlobalExceptionHandler;
import net.hwyz.iov.cloud.sec.ciam.service.adapter.web.controller.mobile.MobileAppKeyController;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.AppKeyAppService;
import net.hwyz.iov.cloud.sec.ciam.service.common.exception.CiamErrorCode;
import net.hwyz.iov.cloud.sec.ciam.service.common.security.JwtAuthenticationFilter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 手机端 AppKey 控制器测试（SEC-CIAM-DSN-CR-010 §15.4 / AC010-01、AC010-02、AC010-04）。
 * <p>
 * 锁定的边界：用户/客户端/终端类型/device_id 只取认证上下文（请求属性由过滤器写入），
 * 请求体只承载设备指纹；响应一次性返回明文 Secret。
 */
class MobileAppKeyControllerTest {

    private static final String USER = "U-1";
    private static final String CLIENT = "android-capp";
    private static final String DEVICE = "DEV-1";

    private AppKeyAppService appKeyAppService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        appKeyAppService = mock(AppKeyAppService.class);
        mockMvc = MockMvcBuilders.standaloneSetup(new MobileAppKeyController(appKeyAppService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        SecurityContextHolder.setUserId(USER);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.remove();
    }

    @Test
    @DisplayName("签发使用认证上下文（非请求体自报），响应一次性返回 Secret")
    void issueUsesAuthenticatedContext() throws Exception {
        when(appKeyAppService.issue(USER, CLIENT, "MOBILE", DEVICE, "fp1234567890"))
                .thenReturn(new AppKeyAppService.AppKeyIssued("app_0123456789abcdef0123456789abcdef",
                        "secret-value-43chars", 1, Instant.parse("2026-12-14T00:00:00Z")));

        mockMvc.perform(authenticated(post("/api/mobile/app/v1/app-keys"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"deviceFingerprint\":\"fp1234567890\",\"userId\":\"SELF-CLAIM\","
                                + "\"deviceId\":\"SELF-CLAIM\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("000000"))
                .andExpect(jsonPath("$.data.appId").value("app_0123456789abcdef0123456789abcdef"))
                .andExpect(jsonPath("$.data.appSecret").value("secret-value-43chars"))
                .andExpect(jsonPath("$.data.secretVersion").value(1));

        verify(appKeyAppService).issue(USER, CLIENT, "MOBILE", DEVICE, "fp1234567890");
    }

    @Test
    @DisplayName("轮换由所有者上下文发起，路径 appId 透传，无请求体也可调用")
    void rotateWithoutBody() throws Exception {
        when(appKeyAppService.rotate(USER, CLIENT, "MOBILE", DEVICE, "app_x", null))
                .thenReturn(new AppKeyAppService.AppKeyIssued("app_x", "new-secret-value", 2,
                        Instant.parse("2026-12-14T00:00:00Z")));

        mockMvc.perform(authenticated(post("/api/mobile/app/v1/app-keys/app_x/rotate")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.appId").value("app_x"))
                .andExpect(jsonPath("$.data.secretVersion").value(2));
    }

    @Test
    @DisplayName("缺认证用户上下文返回 701302，不调用应用服务")
    void missingUserContext() throws Exception {
        SecurityContextHolder.remove();

        mockMvc.perform(authenticated(post("/api/mobile/app/v1/app-keys"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"deviceFingerprint\":\"fp1234567890\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(CiamErrorCode.UNAUTHORIZED.getCode()));

        verifyNoInteractions(appKeyAppService);
    }

    @Test
    @DisplayName("请求体缺失返回 701001，不调用应用服务")
    void missingBody() throws Exception {
        mockMvc.perform(authenticated(post("/api/mobile/app/v1/app-keys")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(CiamErrorCode.INVALID_PARAM.getCode()));

        verifyNoInteractions(appKeyAppService);
    }

    private MockHttpServletRequestBuilder authenticated(MockHttpServletRequestBuilder builder) {
        return builder
                .requestAttr(JwtAuthenticationFilter.ATTR_CLIENT_ID, CLIENT)
                .requestAttr(JwtAuthenticationFilter.ATTR_CLIENT_TYPE, "MOBILE")
                .requestAttr(JwtAuthenticationFilter.ATTR_DEVICE_ID, DEVICE);
    }
}
