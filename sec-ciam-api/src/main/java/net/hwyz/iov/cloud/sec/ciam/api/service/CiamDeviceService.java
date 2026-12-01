package net.hwyz.iov.cloud.sec.ciam.api.service;

import net.hwyz.iov.cloud.framework.common.constant.ServiceNameConstants;
import net.hwyz.iov.cloud.sec.ciam.api.fallback.CiamDeviceServiceFallbackFactory;
import net.hwyz.iov.cloud.sec.ciam.api.vo.PushTargetInvalidateRequest;
import net.hwyz.iov.cloud.sec.ciam.api.vo.PushTargetVo;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;

/**
 * CIAM 设备推送端点服务接口（SEC-CIAM-DSN-CR-008 D008-05/D008-06）。
 * <p>
 * CIAM 是账号—设备推送端点的唯一事实源（SoT），EDD-UMR 通过本契约：
 * <ul>
 *   <li>按 userId 查询该账号全部有效手机端推送目标（返回可空列表）；</li>
 *   <li>回写通道失效结论，按 deviceId + pushToken 条件清除当前端点（幂等）。</li>
 * </ul>
 * 仅受信服务（{@code X-Caller-Service} allowlist）可取得完整 token；
 * 调用方不得把 {@code pushToken} 写入日志、审计或指标。
 * 服务间接口不使用统一 {@code ApiResponse} 信封：查询直接返回列表，失效以“正常返回 = 已满足幂等终态”
 * 表达，失败通过 HTTP/业务异常显式暴露，绝不伪报成功。
 */
@FeignClient(name = ServiceNameConstants.SEC_CIAM,
        contextId = "ciamDeviceService",
        path = "/api/service/device/v1",
        fallbackFactory = CiamDeviceServiceFallbackFactory.class)
public interface CiamDeviceService {

    /**
     * 查询账号全部有效手机端推送目标。
     *
     * @param userId 用户业务唯一标识
     * @return 推送目标列表；无匹配返回空列表而非 null
     */
    @GetMapping("/push-targets")
    List<PushTargetVo> getPushTargets(@RequestParam("userId") String userId);

    /**
     * 回写推送端点失效（条件清除，幂等）。
     * <p>
     * 设备不存在、已清空或 token 不匹配均视为已满足终态，正常返回且不修改数据；
     * 参数错误、未受信调用方与技术失败必须显式失败。
     *
     * @param request 失效回写请求
     */
    @PostMapping("/push-targets/invalidate")
    void invalidatePushTarget(@RequestBody PushTargetInvalidateRequest request);
}
