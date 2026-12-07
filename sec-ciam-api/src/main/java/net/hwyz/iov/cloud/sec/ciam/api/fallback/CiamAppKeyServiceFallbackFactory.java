package net.hwyz.iov.cloud.sec.ciam.api.fallback;

import lombok.extern.slf4j.Slf4j;
import net.hwyz.iov.cloud.sec.ciam.api.service.CiamAppKeyService;
import net.hwyz.iov.cloud.sec.ciam.api.vo.AppKeyRevokeRequest;
import net.hwyz.iov.cloud.sec.ciam.api.vo.AppKeyRevokeVo;
import net.hwyz.iov.cloud.sec.ciam.api.vo.AppKeySecretVo;
import org.springframework.cloud.openfeign.FallbackFactory;
import org.springframework.stereotype.Component;

/**
 * CiamAppKeyService 降级工厂（SEC-CIAM-DSN-CR-010 §15.4）。
 * <p>
 * 两个方法均<strong>必须显式失败</strong>，不得伪造成功：
 * <ul>
 *   <li>查询降级返回空 {@code secret} 会让 SGW 误判“无密钥”而静默放行或错误拒绝，
 *       因此抛出异常，由 SGW 按 fail-closed 拒绝请求（缓存容忍时限在 SGW 侧实现）；</li>
 *   <li>吊销降级伪报成功会让运营误以为密钥已失效，同样抛出。</li>
 * </ul>
 * 降级日志只记录异常类型，不记录 AppId 之外的请求细节，更不记录任何 Secret。
 */
@Slf4j
@Component
public class CiamAppKeyServiceFallbackFactory implements FallbackFactory<CiamAppKeyService> {

    @Override
    public CiamAppKeyService create(Throwable cause) {
        return new CiamAppKeyService() {

            @Override
            public AppKeySecretVo getSecret(String appId) {
                log.error("[CIAM] CiamAppKeyService.getSecret 调用失败，显式失败（不伪报成功）: {}",
                        cause == null ? "unknown" : cause.getClass().getSimpleName());
                throw new IllegalStateException("CIAM AppKey Secret 查询失败，必须按 fail-closed 处理", cause);
            }

            @Override
            public AppKeyRevokeVo revoke(String appId, AppKeyRevokeRequest request) {
                log.error("[CIAM] CiamAppKeyService.revoke 调用失败，显式失败（不伪报成功）: {}",
                        cause == null ? "unknown" : cause.getClass().getSimpleName());
                throw new IllegalStateException("CIAM AppKey 吊销失败，不得视为已完成", cause);
            }
        };
    }
}
