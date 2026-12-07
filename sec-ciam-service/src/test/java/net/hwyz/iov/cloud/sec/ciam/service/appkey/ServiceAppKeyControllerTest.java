package net.hwyz.iov.cloud.sec.ciam.service.appkey;

import net.hwyz.iov.cloud.framework.common.constant.CustomHeaders;
import net.hwyz.iov.cloud.framework.web.handler.GlobalExceptionHandler;
import net.hwyz.iov.cloud.sec.ciam.service.adapter.web.controller.service.ServiceAppKeyController;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.AppKeyAppService;
import net.hwyz.iov.cloud.sec.ciam.service.common.exception.CiamErrorCode;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.config.CiamAppKeyProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 服务间 AppKey 控制器测试（SEC-CIAM-DSN-CR-010 §15.4 / AC010-07、AC010-08、AC010-12）。
 * <p>
 * 锁定的信任边界：调用方只认 {@code X-Caller-Service} allowlist（查询默认 edd-sgw，
 * 吊销默认 edd-mpt），未受信一律 701303 且不返回任何 Secret。
 */
class ServiceAppKeyControllerTest {

    private static final String APP_ID = "app_0123456789abcdef0123456789abcdef";

    private AppKeyAppService appKeyAppService;
    private CiamAppKeyProperties properties;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        appKeyAppService = mock(AppKeyAppService.class);
        properties = new CiamAppKeyProperties();
        mockMvc = MockMvcBuilders.standaloneSetup(
                        new ServiceAppKeyController(appKeyAppService, properties))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    @DisplayName("edd-sgw 查询返回裸 VO（含版本/到期/更新时间），无 ApiResponse 信封")
    void sgwQuerySuccess() throws Exception {
        when(appKeyAppService.querySecret(APP_ID, "edd-sgw"))
                .thenReturn(new AppKeyAppService.AppKeySecretView(APP_ID, "secret-value", "ACTIVE", 3,
                        Instant.parse("2026-12-14T00:00:00Z"),
                        Instant.parse("2026-12-07T00:00:00Z")));

        mockMvc.perform(get("/api/service/app-key/v1/" + APP_ID + "/secret")
                        .header(CustomHeaders.CALLER_SERVICE_NAME, "edd-sgw"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.appId").value(APP_ID))
                .andExpect(jsonPath("$.secret").value("secret-value"))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.secretVersion").value(3));
    }

    @Test
    @DisplayName("未受信调用方查询：701303 机器面错误，且不触达应用服务")
    void queryRejectsUntrustedCaller() throws Exception {
        mockMvc.perform(get("/api/service/app-key/v1/" + APP_ID + "/secret")
                        .header(CustomHeaders.CALLER_SERVICE_NAME, "edd-umr"))
                .andExpect(jsonPath("$.code").value(CiamErrorCode.FORBIDDEN.getCode()));

        mockMvc.perform(get("/api/service/app-key/v1/" + APP_ID + "/secret"))
                .andExpect(jsonPath("$.code").value(CiamErrorCode.FORBIDDEN.getCode()));

        verifyNoInteractions(appKeyAppService);
    }

    @Test
    @DisplayName("allowlist 可配置：仅配置中的调用方可查询")
    void queryAllowlistConfigurable() throws Exception {
        properties.setAllowedQueryCallers(java.util.List.of("custom-sgw"));
        when(appKeyAppService.querySecret(APP_ID, "custom-sgw"))
                .thenReturn(new AppKeyAppService.AppKeySecretView(APP_ID, "s", "ACTIVE", 1,
                        Instant.now().plusSeconds(60), Instant.now()));

        mockMvc.perform(get("/api/service/app-key/v1/" + APP_ID + "/secret")
                        .header(CustomHeaders.CALLER_SERVICE_NAME, "custom-sgw"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/service/app-key/v1/" + APP_ID + "/secret")
                        .header(CustomHeaders.CALLER_SERVICE_NAME, "edd-sgw"))
                .andExpect(jsonPath("$.code").value(CiamErrorCode.FORBIDDEN.getCode()));
    }

    @Test
    @DisplayName("edd-mpt 吊销成功返回幂等终态，且吊销 allowlist 与查询分离")
    void revokeByTrustedCaller() throws Exception {
        when(appKeyAppService.revoke(eq(APP_ID), eq("LEAK_SUSPECTED"), eq("edd-mpt")))
                .thenReturn(new AppKeyAppService.AppKeyRevokeResult(APP_ID, "REVOKED"));

        mockMvc.perform(post("/api/service/app-key/v1/" + APP_ID + "/revoke")
                        .header(CustomHeaders.CALLER_SERVICE_NAME, "edd-mpt")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"LEAK_SUSPECTED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.appId").value(APP_ID))
                .andExpect(jsonPath("$.status").value("REVOKED"));

        // 查询调用方（edd-sgw）不得吊销
        mockMvc.perform(post("/api/service/app-key/v1/" + APP_ID + "/revoke")
                        .header(CustomHeaders.CALLER_SERVICE_NAME, "edd-sgw")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"LEAK_SUSPECTED\"}"))
                .andExpect(jsonPath("$.code").value(CiamErrorCode.FORBIDDEN.getCode()));
    }

    @Test
    @DisplayName("查询失败（如不存在）按业务码透出，不掩盖为成功")
    void queryFailurePropagates() throws Exception {
        when(appKeyAppService.querySecret(anyString(), anyString()))
                .thenThrow(new net.hwyz.iov.cloud.framework.common.exception.BusinessException(
                        CiamErrorCode.APP_KEY_NOT_FOUND));

        mockMvc.perform(get("/api/service/app-key/v1/app_missing/secret")
                        .header(CustomHeaders.CALLER_SERVICE_NAME, "edd-sgw"))
                .andExpect(jsonPath("$.code").value(CiamErrorCode.APP_KEY_NOT_FOUND.getCode()));
    }
}
