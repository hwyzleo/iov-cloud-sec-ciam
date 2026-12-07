package net.hwyz.iov.cloud.sec.ciam.service.appkey;

import net.hwyz.iov.cloud.framework.common.constant.ServiceNameConstants;
import net.hwyz.iov.cloud.sec.ciam.api.fallback.CiamAppKeyServiceFallbackFactory;
import net.hwyz.iov.cloud.sec.ciam.api.service.CiamAppKeyService;
import net.hwyz.iov.cloud.sec.ciam.api.vo.AppKeyRevokeRequest;
import net.hwyz.iov.cloud.sec.ciam.api.vo.AppKeyRevokeVo;
import net.hwyz.iov.cloud.sec.ciam.api.vo.AppKeySecretVo;
import net.hwyz.iov.cloud.sec.ciam.service.adapter.web.controller.service.ServiceAppKeyController;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

import java.lang.reflect.Method;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * sec-ciam-api AppKey 契约测试（SEC-CIAM-DSN-CR-010 §15.4/§15.5 / AC010-12）。
 * <p>
 * 锁定 Feign 签名、provider 实现与 fallback 语义：查询与吊销降级都必须显式失败（fail-closed），
 * 严禁伪造“无密钥”或“已吊销成功”。
 */
class CiamAppKeyServiceContractTest {

    @Test
    @DisplayName("Feign 契约：服务名/contextId/path/fallback 固定，SGW 依赖稳定")
    void feignClientDeclaration() {
        FeignClient feignClient = CiamAppKeyService.class.getAnnotation(FeignClient.class);
        assertNotNull(feignClient);
        assertEquals(ServiceNameConstants.SEC_CIAM, feignClient.name());
        assertEquals("ciamAppKeyService", feignClient.contextId());
        assertEquals("/api/service/app-key/v1", feignClient.path());
        assertEquals(CiamAppKeyServiceFallbackFactory.class, feignClient.fallbackFactory());
    }

    @Test
    @DisplayName("查询契约：GET /{appId}/secret 裸返回 AppKeySecretVo（无 ApiResponse 信封）")
    void querySignature() throws Exception {
        Method method = CiamAppKeyService.class.getMethod("getSecret", String.class);
        assertEquals(AppKeySecretVo.class, method.getReturnType());
        GetMapping mapping = method.getAnnotation(GetMapping.class);
        assertNotNull(mapping);
        assertArrayEquals(new String[]{"/{appId}/secret"}, mapping.value());
        PathVariable pathVariable = method.getParameters()[0].getAnnotation(PathVariable.class);
        assertNotNull(pathVariable);
        assertEquals("appId", pathVariable.value());
    }

    @Test
    @DisplayName("吊销契约：POST /{appId}/revoke + 请求体原因码")
    void revokeSignature() throws Exception {
        Method method = CiamAppKeyService.class.getMethod("revoke", String.class, AppKeyRevokeRequest.class);
        assertEquals(AppKeyRevokeVo.class, method.getReturnType());
        PostMapping mapping = method.getAnnotation(PostMapping.class);
        assertNotNull(mapping);
        assertArrayEquals(new String[]{"/{appId}/revoke"}, mapping.value());
        assertNotNull(method.getParameters()[1].getAnnotation(RequestBody.class));
    }

    @Test
    @DisplayName("Provider 实现契约（控制器直接实现接口）")
    void providerImplementsContract() {
        assertTrue(CiamAppKeyService.class.isAssignableFrom(ServiceAppKeyController.class));
    }

    @Test
    @DisplayName("降级语义：查询与吊销均抛出（fail-closed），不伪报成功")
    void fallbackSemantics() {
        CiamAppKeyService fallback = new CiamAppKeyServiceFallbackFactory()
                .create(new IllegalStateException("boom"));

        RuntimeException queryEx = assertThrows(RuntimeException.class,
                () -> fallback.getSecret("app_x"));
        assertNotNull(queryEx.getMessage());
        assertFalse(queryEx.getMessage().contains("secret"));

        RuntimeException revokeEx = assertThrows(RuntimeException.class,
                () -> fallback.revoke("app_x", AppKeyRevokeRequest.builder().reason("x").build()));
        assertNotNull(revokeEx.getMessage());
    }

    @Test
    @DisplayName("VO 契约字段齐备（SGW 解析依赖）")
    void voFields() throws Exception {
        for (String field : List.of("appId", "secret", "status", "secretVersion", "expiresAt", "updatedAt")) {
            assertNotNull(AppKeySecretVo.class.getDeclaredField(field),
                    "AppKeySecretVo 缺少字段: " + field);
        }
        assertNotNull(AppKeyRevokeRequest.class.getDeclaredField("reason"));
        for (String field : List.of("appId", "status")) {
            assertNotNull(AppKeyRevokeVo.class.getDeclaredField(field),
                    "AppKeyRevokeVo 缺少字段: " + field);
        }
    }
}
