package net.hwyz.iov.cloud.sec.ciam.api.fallback;

import lombok.extern.slf4j.Slf4j;
import net.hwyz.iov.cloud.sec.ciam.api.service.CiamDeviceService;
import net.hwyz.iov.cloud.sec.ciam.api.vo.PushTargetInvalidateRequest;
import net.hwyz.iov.cloud.sec.ciam.api.vo.PushTargetVo;
import org.springframework.cloud.openfeign.FallbackFactory;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.List;

/**
 * CiamDeviceService 降级工厂（SEC-CIAM-DSN-CR-008 D008-05/D008-06）。
 * <p>
 * 查询与失效的降级语义刻意不同：
 * <ul>
 *   <li>查询：记录不含敏感值的错误日志并返回空列表，满足 UMR 的降级约定
 *       （调用方应把“降级”与“真实空目标”纳入自身监控）；</li>
 *   <li>失效：必须抛出异常显式失败，严禁伪报成功，否则通道侧会以为 token 已清除。</li>
 * </ul>
 * 降级日志只记录异常类型与消息，不记录 userId、deviceId 之外的请求细节，更不记录 token。
 */
@Slf4j
@Component
public class CiamDeviceServiceFallbackFactory implements FallbackFactory<CiamDeviceService> {

    @Override
    public CiamDeviceService create(Throwable cause) {
        return new CiamDeviceService() {

            @Override
            public List<PushTargetVo> getPushTargets(String userId) {
                log.warn("[CIAM] CiamDeviceService.getPushTargets 调用失败，进入降级并返回空列表: {}",
                        cause == null ? "unknown" : cause.getClass().getSimpleName());
                return Collections.emptyList();
            }

            @Override
            public void invalidatePushTarget(PushTargetInvalidateRequest request) {
                log.error("[CIAM] CiamDeviceService.invalidatePushTarget 调用失败，显式失败（不伪报成功）: {}",
                        cause == null ? "unknown" : cause.getClass().getSimpleName());
                throw new IllegalStateException("CIAM 推送端点失效回写失败，不得视为已完成", cause);
            }
        };
    }
}
