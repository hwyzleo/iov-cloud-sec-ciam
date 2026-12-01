package net.hwyz.iov.cloud.sec.ciam.service.devicepush;

import net.hwyz.iov.cloud.framework.common.constant.ServiceNameConstants;
import net.hwyz.iov.cloud.sec.ciam.api.fallback.CiamDeviceServiceFallbackFactory;
import net.hwyz.iov.cloud.sec.ciam.api.service.CiamDeviceService;
import net.hwyz.iov.cloud.sec.ciam.api.vo.PushTargetInvalidateRequest;
import net.hwyz.iov.cloud.sec.ciam.api.vo.PushTargetVo;
import net.hwyz.iov.cloud.sec.ciam.service.adapter.web.controller.service.ServiceDeviceController;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * sec-ciam-api 设备推送契约测试（SEC-CIAM-DSN-CR-008 D008-05/D008-06 / AC008-05）。
 * <p>
 * 锁定 Feign 签名、provider 实现与 fallback 语义：
 * 查询降级返回空列表；失效降级必须抛出，严禁伪报成功。
 */
class CiamDeviceServiceContractTest {

    @Test
    @DisplayName("Feign 契约：服务名/contextId/path/fallback 固定，UMR 依赖稳定")
    void feignClientDeclaration() {
        FeignClient feignClient = CiamDeviceService.class.getAnnotation(FeignClient.class);
        assertNotNull(feignClient);
        assertEquals(ServiceNameConstants.SEC_CIAM, feignClient.name());
        assertEquals("ciamDeviceService", feignClient.contextId());
        assertEquals("/api/service/device/v1", feignClient.path());
        assertEquals(CiamDeviceServiceFallbackFactory.class, feignClient.fallbackFactory());
    }

    @Test
    @DisplayName("查询契约返回裸列表（服务间接口不用 ApiResponse 信封）")
    void querySignature() throws Exception {
        Method method = CiamDeviceService.class.getMethod("getPushTargets", String.class);
        assertEquals(List.class, method.getReturnType());
        GetMapping mapping = method.getAnnotation(GetMapping.class);
        assertNotNull(mapping);
        assertArrayEquals(new String[]{"/push-targets"}, mapping.value());
        RequestParam requestParam = method.getParameters()[0].getAnnotation(RequestParam.class);
        assertNotNull(requestParam);
        assertEquals("userId", requestParam.value());
    }

    @Test
    @DisplayName("失效契约返回 void 且使用请求体")
    void invalidateSignature() throws Exception {
        Method method = CiamDeviceService.class.getMethod("invalidatePushTarget",
                PushTargetInvalidateRequest.class);
        assertEquals(void.class, method.getReturnType());
        PostMapping mapping = method.getAnnotation(PostMapping.class);
        assertNotNull(mapping);
        assertArrayEquals(new String[]{"/push-targets/invalidate"}, mapping.value());
        assertNotNull(method.getParameters()[0].getAnnotation(RequestBody.class));
    }

    @Test
    @DisplayName("Provider 实现契约（控制器直接实现接口）")
    void providerImplementsContract() {
        assertTrue(CiamDeviceService.class.isAssignableFrom(ServiceDeviceController.class));
    }

    @Test
    @DisplayName("查询 fallback 返回空列表，失效 fallback 必须显式失败")
    void fallbackSemantics() {
        CiamDeviceService fallback = new CiamDeviceServiceFallbackFactory()
                .create(new IllegalStateException("boom"));

        List<PushTargetVo> targets = fallback.getPushTargets("U-1");
        assertNotNull(targets);
        assertTrue(targets.isEmpty());

        PushTargetInvalidateRequest request = PushTargetInvalidateRequest.builder()
                .deviceId("DEV-1").pushToken("tkn").reason("CHANNEL_UNREGISTERED").build();
        RuntimeException ex = assertThrows(RuntimeException.class,
                () -> fallback.invalidatePushTarget(request));
        assertTrue(Arrays.stream(ex.getSuppressed()).findAny().isEmpty());
        assertNotNull(ex.getMessage());
        assertFalse(ex.getMessage().contains("tkn"), "降级异常不得包含 token");
    }

    @Test
    @DisplayName("VO 契约字段齐备（UMR 解析依赖）")
    void voFields() throws Exception {
        for (String field : List.of("deviceId", "clientId", "clientType", "pushToken",
                "channel", "appId", "lastLoginTime")) {
            assertNotNull(PushTargetVo.class.getDeclaredField(field), "PushTargetVo 缺少字段: " + field);
        }
        for (String field : List.of("deviceId", "pushToken", "reason")) {
            assertNotNull(PushTargetInvalidateRequest.class.getDeclaredField(field),
                    "PushTargetInvalidateRequest 缺少字段: " + field);
        }
    }
}
