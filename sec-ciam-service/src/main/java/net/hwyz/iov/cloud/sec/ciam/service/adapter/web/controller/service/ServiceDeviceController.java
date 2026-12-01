package net.hwyz.iov.cloud.sec.ciam.service.adapter.web.controller.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.hwyz.iov.cloud.framework.common.constant.CustomHeaders;
import net.hwyz.iov.cloud.framework.common.exception.BusinessException;
import net.hwyz.iov.cloud.framework.web.controller.BaseController;
import net.hwyz.iov.cloud.sec.ciam.api.service.CiamDeviceService;
import net.hwyz.iov.cloud.sec.ciam.api.vo.PushTargetInvalidateRequest;
import net.hwyz.iov.cloud.sec.ciam.api.vo.PushTargetVo;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.DevicePushAppService;
import net.hwyz.iov.cloud.sec.ciam.service.common.exception.CiamErrorCode;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.config.CiamDevicePushProperties;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;

/**
 * 服务接口 — 设备推送端点查询与失效回写（SEC-CIAM-DSN-CR-008 D008-05/D008-06）。
 * <p>
 * 实现 {@link CiamDeviceService} 契约（服务间接口不使用统一 {@code ApiResponse} 信封）：
 * <ul>
 *   <li>调用方身份取框架 Feign 自动写入的 {@code X-Caller-Service} 并对照 allowlist
 *       （默认 {@code edd-umr}），不取请求体自报；未登记调用方一律 701303，不返回设备数据；</li>
 *   <li>查询：无匹配返回空列表；解密失败属数据/密钥异常，显式失败而非伪装空数据；</li>
 *   <li>失效：设备不存在、已清空或 token 不匹配均幂等成功且不修改数据；
 *       参数错误、未授权与技术失败显式抛出，绝不伪报成功。</li>
 * </ul>
 */
@Slf4j
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/service/device/v1")
public class ServiceDeviceController extends BaseController implements CiamDeviceService {

    private final DevicePushAppService devicePushAppService;
    private final CiamDevicePushProperties properties;

    @Override
    public List<PushTargetVo> getPushTargets(String userId) {
        requireTrustedCaller("查询推送目标");
        return devicePushAppService.findPushTargets(userId);
    }

    @Override
    public void invalidatePushTarget(PushTargetInvalidateRequest request) {
        requireTrustedCaller("失效回写");
        if (request == null) {
            throw new BusinessException(CiamErrorCode.INVALID_PARAM, "请求体不能为空");
        }
        devicePushAppService.invalidate(
                request.getDeviceId(), request.getPushToken(), request.getReason());
    }

    // ---- 内部方法 ----

    private void requireTrustedCaller(String scene) {
        String caller = currentCaller();
        if (!properties.isAllowedCaller(caller)) {
            log.warn("[device-push] {} 调用方未授权 caller={}", scene, caller);
            throw new BusinessException(CiamErrorCode.FORBIDDEN, "调用方未获准访问设备推送端点接口");
        }
    }

    /**
     * 取当前请求的调用方头。
     * <p>
     * 契约方法签名（Feign 侧）不含 servlet 参数，故通过 {@link RequestContextHolder} 读取；
     * 非 MVC 上下文（如内部直接调用）视为未授权。
     */
    private String currentCaller() {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        if (attributes instanceof ServletRequestAttributes servletAttributes) {
            HttpServletRequest request = servletAttributes.getRequest();
            return request.getHeader(CustomHeaders.CALLER_SERVICE_NAME);
        }
        return null;
    }
}
