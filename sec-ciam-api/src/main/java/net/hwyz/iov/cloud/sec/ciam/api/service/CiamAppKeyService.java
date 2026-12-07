package net.hwyz.iov.cloud.sec.ciam.api.service;

import net.hwyz.iov.cloud.framework.common.constant.ServiceNameConstants;
import net.hwyz.iov.cloud.sec.ciam.api.fallback.CiamAppKeyServiceFallbackFactory;
import net.hwyz.iov.cloud.sec.ciam.api.vo.AppKeyRevokeRequest;
import net.hwyz.iov.cloud.sec.ciam.api.vo.AppKeyRevokeVo;
import net.hwyz.iov.cloud.sec.ciam.api.vo.AppKeySecretVo;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

/**
 * CIAM AppKey 服务接口（SEC-CIAM-DSN-CR-010 §15.4/§15.5）。
 * <p>
 * 对齐 EDD-SGW-DSN-CR-005 §12.3 外部契约，CIAM 是 AppId/Secret 唯一事实源：
 * <ul>
 *   <li>按 AppId 查询当前活跃 Secret（供 SGW 本地缓存 + 定期刷新）；</li>
 *   <li>按 AppId 幂等吊销（运营/受信调用方）。</li>
 * </ul>
 * 仅受信服务（{@code X-Caller-Service} allowlist）可调用；{@code secret} 属敏感值，
 * 调用方不得写入日志、审计或指标。服务间接口不使用统一 {@code ApiResponse} 信封：
 * 失败通过 HTTP/业务异常显式暴露，降级必须失败而非伪报成功（fail-closed）。
 */
@FeignClient(name = ServiceNameConstants.SEC_CIAM,
        contextId = "ciamAppKeyService",
        path = "/api/service/app-key/v1",
        fallbackFactory = CiamAppKeyServiceFallbackFactory.class)
public interface CiamAppKeyService {

    /**
     * 查询 AppId 当前活跃 Secret。
     * <p>
     * 不存在、已过期、已吊销分别以 701337/701338/701339 显式失败；
     * 托管解密失败 701342（fail-closed），绝不返回空成功。
     *
     * @param appId AppId
     * @return 当前活跃 Secret（明文）与缓存判定字段
     */
    @GetMapping("/{appId}/secret")
    AppKeySecretVo getSecret(@PathVariable("appId") String appId);

    /**
     * 吊销 AppId（幂等）。
     *
     * @param appId   AppId
     * @param request 吊销原因（可空）
     * @return 幂等终态 {@code REVOKED}
     */
    @PostMapping("/{appId}/revoke")
    AppKeyRevokeVo revoke(@PathVariable("appId") String appId,
                          @RequestBody AppKeyRevokeRequest request);
}
