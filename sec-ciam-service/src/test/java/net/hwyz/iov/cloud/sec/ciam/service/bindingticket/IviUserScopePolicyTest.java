package net.hwyz.iov.cloud.sec.ciam.service.bindingticket;

import net.hwyz.iov.cloud.framework.common.exception.BusinessException;
import net.hwyz.iov.cloud.sec.ciam.service.common.exception.CiamErrorCode;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.IviUserScopePolicy;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 车机用户令牌 scope 策略测试（SEC-CIAM-DSN-CR-006 D006-03，A006-02）。
 */
class IviUserScopePolicyTest {

    @Test
    @DisplayName("配置目录与客户端登记取交集，保持配置顺序")
    void resolveIntersection() {
        String scope = IviUserScopePolicy.resolve(
                List.of("vehicle.activation", "ivi.user.session", "openid"),
                List.of("ivi.user.session"));

        assertEquals("ivi.user.session", scope);
    }

    @Test
    @DisplayName("客户端未登记车机用户 scope → 701317（不隐式放大授权）")
    void resolveEmptyRejected() {
        BusinessException ex = assertThrows(BusinessException.class,
                () -> IviUserScopePolicy.resolve(
                        List.of("vehicle.activation"), List.of("ivi.user.session")));

        assertEquals(CiamErrorCode.SCOPE_EXCEEDED, ex.getErrorCode());
    }

    @Test
    @DisplayName("空配置/空客户端 scope → 701317")
    void resolveBlankRejected() {
        assertEquals(CiamErrorCode.SCOPE_EXCEEDED,
                assertThrows(BusinessException.class,
                        () -> IviUserScopePolicy.resolve(List.of(), List.of())).getErrorCode());
        assertEquals(CiamErrorCode.SCOPE_EXCEEDED,
                assertThrows(BusinessException.class,
                        () -> IviUserScopePolicy.resolve(null, null)).getErrorCode());
    }
}
