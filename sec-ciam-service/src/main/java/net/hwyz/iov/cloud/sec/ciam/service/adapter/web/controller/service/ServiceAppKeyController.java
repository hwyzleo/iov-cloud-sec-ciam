package net.hwyz.iov.cloud.sec.ciam.service.adapter.web.controller.service;

import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.hwyz.iov.cloud.framework.common.constant.CustomHeaders;
import net.hwyz.iov.cloud.framework.common.exception.BusinessException;
import net.hwyz.iov.cloud.framework.web.controller.BaseController;
import net.hwyz.iov.cloud.sec.ciam.api.service.CiamAppKeyService;
import net.hwyz.iov.cloud.sec.ciam.api.vo.AppKeyRevokeRequest;
import net.hwyz.iov.cloud.sec.ciam.api.vo.AppKeyRevokeVo;
import net.hwyz.iov.cloud.sec.ciam.api.vo.AppKeySecretVo;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.AppKeyAppService;
import net.hwyz.iov.cloud.sec.ciam.service.common.exception.CiamErrorCode;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.config.CiamAppKeyProperties;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * 服务接口 — AppId→Secret 查询与受信吊销（SEC-CIAM-DSN-CR-010 §15.4）。
 * <p>
 * 实现 {@link CiamAppKeyService} 契约（服务间接口不使用统一 {@code ApiResponse} 信封）：
 * <ul>
 *   <li>调用方身份取框架 Feign 自动写入的 {@code X-Caller-Service}，对照 allowlist：
 *       查询默认 {@code edd-sgw}，吊销默认 {@code edd-mpt}；不取请求体自报；</li>
 *   <li>未受信调用方一律 701303，不返回任何 Secret；</li>
 *   <li>不存在/过期/吊销/托管不可用均显式失败（701337/701338/701339/701342），绝不伪报成功；</li>
 *   <li>Secret 明文只出现在查询响应体中，不写日志、审计或指标。</li>
 * </ul>
 */
@Slf4j
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/service/app-key/v1")
public class ServiceAppKeyController extends BaseController implements CiamAppKeyService {

    private final AppKeyAppService appKeyAppService;
    private final CiamAppKeyProperties properties;

    @Override
    public AppKeySecretVo getSecret(String appId) {
        String caller = requireQueryCaller();
        AppKeyAppService.AppKeySecretView view = appKeyAppService.querySecret(appId, caller);
        return AppKeySecretVo.builder()
                .appId(view.appId())
                .secret(view.secret())
                .status(view.status())
                .secretVersion(view.secretVersion())
                .expiresAt(view.expiresAt())
                .updatedAt(view.updatedAt())
                .build();
    }

    @Override
    public AppKeyRevokeVo revoke(String appId, AppKeyRevokeRequest request) {
        String caller = requireRevokeCaller();
        String reason = request == null ? null : request.getReason();
        AppKeyAppService.AppKeyRevokeResult result = appKeyAppService.revoke(appId, reason, caller);
        return AppKeyRevokeVo.builder()
                .appId(result.appId())
                .status(result.status())
                .build();
    }

    // ---- 内部方法 ----

    private String requireQueryCaller() {
        String caller = currentCaller();
        if (!properties.isAllowedQueryCaller(caller)) {
            log.warn("[app-key] Secret 查询调用方未授权 caller={}", caller);
            throw new BusinessException(CiamErrorCode.FORBIDDEN, "调用方未获准查询 AppKey Secret");
        }
        return caller.trim();
    }

    private String requireRevokeCaller() {
        String caller = currentCaller();
        if (!properties.isAllowedRevokeCaller(caller)) {
            log.warn("[app-key] 吊销调用方未授权 caller={}", caller);
            throw new BusinessException(CiamErrorCode.FORBIDDEN, "调用方未获准吊销 AppKey");
        }
        return caller.trim();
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
