package net.hwyz.iov.cloud.sec.ciam.service.userinfo;

import net.hwyz.iov.cloud.framework.common.constant.ServiceNameConstants;
import net.hwyz.iov.cloud.sec.ciam.api.fallback.CiamUserServiceFallbackFactory;
import net.hwyz.iov.cloud.sec.ciam.api.service.CiamUserService;
import net.hwyz.iov.cloud.sec.ciam.api.vo.UserBasicInfo;
import net.hwyz.iov.cloud.sec.ciam.api.vo.UserInfoBatchRequest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;

import java.lang.reflect.Method;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * sec-ciam-api 用户信息契约测试（SEC-CIAM-DSN-CR-011 §16.8 TC011-10/TC011-11）。
 * <p>
 * 锁定 Feign 声明、批量方法签名/路径与降级语义（单条与批量均返回 null），
 * 防止下游误改契约或把降级改成空列表。
 */
class CiamUserServiceContractTest {

    @Test
    @DisplayName("TC011-10 Feign 声明：服务名/contextId/path/fallback 固定")
    void feignClientDeclaration() {
        FeignClient feignClient = CiamUserService.class.getAnnotation(FeignClient.class);
        assertNotNull(feignClient);
        assertEquals(ServiceNameConstants.SEC_CIAM, feignClient.name());
        assertEquals("ciamUserService", feignClient.contextId());
        assertEquals("/api/service/user/v1", feignClient.path());
        assertEquals(CiamUserServiceFallbackFactory.class, feignClient.fallbackFactory());
    }

    @Test
    @DisplayName("TC011-10 批量契约：POST /user/infos，请求体 UserInfoBatchRequest，返回裸 List")
    void batchSignature() throws Exception {
        Method method = CiamUserService.class.getMethod("getUserInfos", UserInfoBatchRequest.class);
        assertEquals(List.class, method.getReturnType());
        PostMapping mapping = method.getAnnotation(PostMapping.class);
        assertNotNull(mapping);
        assertArrayEquals(new String[]{"/user/infos"}, mapping.value());
        RequestBody requestBody = method.getParameters()[0].getAnnotation(RequestBody.class);
        assertNotNull(requestBody);
    }

    @Test
    @DisplayName("TC011-10 单条契约保持 GET /user/info + userId 参数不变")
    void singleSignatureUnchanged() throws Exception {
        Method method = CiamUserService.class.getMethod("getUserInfo", String.class);
        assertEquals(UserBasicInfo.class, method.getReturnType());
        GetMapping mapping = method.getAnnotation(GetMapping.class);
        assertNotNull(mapping);
        assertArrayEquals(new String[]{"/user/info"}, mapping.value());
        RequestParam requestParam = method.getParameters()[0].getAnnotation(RequestParam.class);
        assertNotNull(requestParam);
        assertEquals("userId", requestParam.value());
    }

    @Test
    @DisplayName("TC011-11 降级：单条与批量均返回 null（批量不返回空列表）")
    void fallbackReturnsNull() {
        CiamUserService fallback = new CiamUserServiceFallbackFactory()
                .create(new RuntimeException("ciam unavailable"));

        assertNull(fallback.getUserInfo("U-1"));
        assertNull(fallback.getUserInfos(UserInfoBatchRequest.builder().userIds(List.of("U-1")).build()));
    }
}
