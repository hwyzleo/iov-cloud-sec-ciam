package net.hwyz.iov.cloud.sec.ciam.service.devicetoken;

import net.hwyz.iov.cloud.framework.common.exception.BusinessException;
import net.hwyz.iov.cloud.sec.ciam.service.common.exception.CiamErrorCode;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.DeviceScopePolicy;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 设备令牌 scope 策略测试（SEC-CIAM-DSN-CR-005 §10.2 D005-08，TC005-02/TC005-07 CIAM 侧）。
 */
class DeviceScopePolicyTest {

    private static final List<String> CLIENT_SCOPES =
            List.of("vehicle.activation", "vehicle.privacy.report");
    private static final List<String> DEVICE_SCOPES =
            List.of("vehicle.activation", "vehicle.privacy.report");

    @Test
    @DisplayName("TC005-02：请求设备 scope 且客户端已登记 → 原样冻结")
    void requestedDeviceScopeAllowed() {
        assertEquals("vehicle.activation",
                DeviceScopePolicy.resolve(List.of("vehicle.activation"), CLIENT_SCOPES, DEVICE_SCOPES));
    }

    @Test
    @DisplayName("TC005-07：申请账号级 scope → 701331（设备令牌不得调用账号级接口）")
    void accountLevelScopeForbidden() {
        BusinessException ex = assertThrows(BusinessException.class, () ->
                DeviceScopePolicy.resolve(List.of("openid"), CLIENT_SCOPES, DEVICE_SCOPES));
        assertEquals(CiamErrorCode.DEVICE_SCOPE_FORBIDDEN, ex.getErrorCode());
    }

    @Test
    @DisplayName("TC005-02：申请超出客户端登记范围的车端 scope → 701317")
    void scopeNotRegisteredForClient() {
        BusinessException ex = assertThrows(BusinessException.class, () ->
                DeviceScopePolicy.resolve(List.of("vehicle.privacy.report"),
                        List.of("vehicle.activation"), DEVICE_SCOPES));
        assertEquals(CiamErrorCode.SCOPE_EXCEEDED, ex.getErrorCode());
    }

    @Test
    @DisplayName("未声明 scope → 取客户端 scope ∩ 设备 scope 目录，不隐式放大")
    void emptyRequestUsesIntersection() {
        assertEquals("vehicle.activation", DeviceScopePolicy.resolve(
                List.of(), List.of("openid", "vehicle.activation"), DEVICE_SCOPES));
    }

    @Test
    @DisplayName("未声明 scope 且交集为空 → 701331")
    void emptyIntersectionForbidden() {
        BusinessException ex = assertThrows(BusinessException.class, () ->
                DeviceScopePolicy.resolve(List.of(), List.of("openid"), DEVICE_SCOPES));
        assertEquals(CiamErrorCode.DEVICE_SCOPE_FORBIDDEN, ex.getErrorCode());
    }

    @Test
    @DisplayName("重复 scope 去重后输出单个空格分隔")
    void duplicateScopeDeduplicated() {
        assertEquals("vehicle.activation vehicle.privacy.report", DeviceScopePolicy.resolve(
                List.of("vehicle.activation", "vehicle.activation", "vehicle.privacy.report"),
                CLIENT_SCOPES, DEVICE_SCOPES));
    }
}
