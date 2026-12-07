package net.hwyz.iov.cloud.sec.ciam.service.appkey;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import net.hwyz.iov.cloud.framework.security.annotation.RequiresPermissions;
import net.hwyz.iov.cloud.framework.web.handler.GlobalExceptionHandler;
import net.hwyz.iov.cloud.sec.ciam.service.adapter.web.controller.mpt.MptAppKeyController;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.AppKeyAppService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;

import java.lang.reflect.Method;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * MPT AppKey 管理接口测试（SEC-CIAM-DSN-CR-010 §15.5 / AC010-13、AC010-14）。
 * <p>
 * 权限点以注解断言锁定（与 MPT 既有口径一致）：查询与吊销权限分离，服务端授权是最终边界；
 * 响应必须脱敏且不含任何 Secret 材料。
 */
class MptAppKeyControllerTest {

    private static final String VIEW_PERMISSION = "user:account:app-key:view";
    private static final String REVOKE_PERMISSION = "user:account:app-key:revoke";
    private static final String APP_ID = "app_0123456789abcdef0123456789abcdef";

    private AppKeyAppService appKeyAppService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        appKeyAppService = mock(AppKeyAppService.class);
        ObjectMapper objectMapper = new ObjectMapper();
        objectMapper.registerModule(new JavaTimeModule());
        mockMvc = MockMvcBuilders.standaloneSetup(new MptAppKeyController(appKeyAppService))
                .setMessageConverters(new MappingJackson2HttpMessageConverter(objectMapper))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    @DisplayName("查询接口声明只读权限点 user:account:app-key:view，吊销权限不可复用")
    void queryPermissionDeclared() throws Exception {
        Method method = MptAppKeyController.class.getDeclaredMethod("searchAppKeys", String.class, String.class);
        RequiresPermissions permission = method.getAnnotation(RequiresPermissions.class);
        assertNotNull(permission, "MPT AppKey 查询接口缺少权限点");
        assertTrue(List.of(permission.value()).contains(VIEW_PERMISSION),
                "查询权限点不匹配: " + List.of(permission.value()));
        assertFalse(List.of(permission.value()).contains(REVOKE_PERMISSION),
                "普通查询权限不得隐含吊销权限");

        GetMapping mapping = method.getAnnotation(GetMapping.class);
        assertNotNull(mapping);
        assertTrue(List.of(mapping.value()).contains("/app-keys"));
    }

    @Test
    @DisplayName("吊销接口声明 user:account:app-key:revoke")
    void revokePermissionDeclared() throws Exception {
        Method method = MptAppKeyController.class.getDeclaredMethod("revoke", String.class,
                net.hwyz.iov.cloud.sec.ciam.service.adapter.web.controller.mpt.vo.MptAppKeyRevokeRequest.class);
        RequiresPermissions permission = method.getAnnotation(RequiresPermissions.class);
        assertNotNull(permission, "MPT AppKey 吊销接口缺少权限点");
        assertTrue(List.of(permission.value()).contains(REVOKE_PERMISSION));

        PostMapping mapping = method.getAnnotation(PostMapping.class);
        assertNotNull(mapping);
        assertTrue(List.of(mapping.value()).contains("/app-keys/{appId}/revoke"));
    }

    @Test
    @DisplayName("列表返回脱敏字段，响应体不出现密文/明文")
    void listIsMasked() throws Exception {
        when(appKeyAppService.listForAdmin("USER-1234567890", null)).thenReturn(List.of(
                new AppKeyAppService.AppKeySummaryView(APP_ID, "USER****7890", "android-capp",
                        "DEVI****7890", "len=16,fp=ab****89", 2, "ACTIVE",
                        Instant.parse("2026-12-07T00:00:00Z"),
                        Instant.parse("2026-12-14T00:00:00Z"), null, null,
                        Instant.parse("2026-12-07T00:00:00Z"))));

        String body = mockMvc.perform(get("/api/mpt/app-key/v1/app-keys")
                        .param("userId", "USER-1234567890")
                        .param("page", "1")
                        .param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("000000"))
                .andExpect(jsonPath("$.data.items[0].appId").value(APP_ID))
                .andExpect(jsonPath("$.data.items[0].userId").value("USER****7890"))
                .andExpect(jsonPath("$.data.items[0].status").value("ACTIVE"))
                .andExpect(jsonPath("$.data.items[0].secretVersion").value(2))
                .andReturn().getResponse().getContentAsString();

        assertFalse(body.contains("appSecret"));
        assertFalse(body.contains("vault:v1:"));
    }

    @Test
    @DisplayName("吊销返回幂等终态，操作者与原因透传应用服务")
    void revokePassesReason() throws Exception {
        when(appKeyAppService.revoke(eq(APP_ID), eq("LEAK_SUSPECTED"), anyString()))
                .thenReturn(new AppKeyAppService.AppKeyRevokeResult(APP_ID, "REVOKED"));

        mockMvc.perform(post("/api/mpt/app-key/v1/app-keys/" + APP_ID + "/revoke")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"LEAK_SUSPECTED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("000000"))
                .andExpect(jsonPath("$.data.appId").value(APP_ID))
                .andExpect(jsonPath("$.data.status").value("REVOKED"));
    }
}
