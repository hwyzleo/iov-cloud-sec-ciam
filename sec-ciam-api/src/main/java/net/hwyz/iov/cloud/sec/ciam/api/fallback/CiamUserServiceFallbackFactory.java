package net.hwyz.iov.cloud.sec.ciam.api.fallback;

import lombok.extern.slf4j.Slf4j;
import net.hwyz.iov.cloud.framework.common.bean.PageResult;
import net.hwyz.iov.cloud.sec.ciam.api.service.CiamUserService;
import net.hwyz.iov.cloud.sec.ciam.api.vo.UserBasicInfo;
import net.hwyz.iov.cloud.sec.ciam.api.vo.UserInfoBatchRequest;
import net.hwyz.iov.cloud.sec.ciam.api.vo.UserSearchItem;
import org.springframework.cloud.openfeign.FallbackFactory;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * CiamUserService 降级工厂。
 * <p>
 * 降级语义（SEC-CIAM-DSN-CR-011 §16.3、SEC-CIAM-DSN-CR-013 §18.4）：单条、批量与按昵称检索均返回 {@code null}，
 * {@code null} 表示 CIAM 不可用，调用方按空处理；批量与检索降级**返回 null 而非空列表/空分页**，
 * 避免"查到 0 条"与"服务不可用"在业务上被混淆。
 * <p>
 * 生效前提：消费方须开启 {@code spring.cloud.openfeign.circuitbreaker.enabled=true}
 * 并引入 circuitbreaker starter，否则 fallbackFactory 不生效、Feign 直接抛异常。
 */
@Slf4j
@Component
public class CiamUserServiceFallbackFactory implements FallbackFactory<CiamUserService> {

    @Override
    public CiamUserService create(Throwable cause) {
        log.warn("[CIAM] CiamUserService 调用失败，进入降级: {}", cause.getMessage());
        return new CiamUserService() {

            @Override
            public UserBasicInfo getUserInfo(String userId) {
                return null;
            }

            @Override
            public List<UserBasicInfo> getUserInfos(UserInfoBatchRequest request) {
                return null;
            }

            @Override
            public PageResult<UserSearchItem> searchUsersByNickname(String keyword, int page, int size) {
                return null;
            }
        };
    }
}
