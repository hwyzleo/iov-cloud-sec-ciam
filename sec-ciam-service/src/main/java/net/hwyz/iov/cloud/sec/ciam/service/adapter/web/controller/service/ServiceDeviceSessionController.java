package net.hwyz.iov.cloud.sec.ciam.service.adapter.web.controller.service;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.hwyz.iov.cloud.framework.common.bean.ApiResponse;
import net.hwyz.iov.cloud.framework.common.constant.CustomHeaders;
import net.hwyz.iov.cloud.framework.web.controller.BaseController;
import net.hwyz.iov.cloud.sec.ciam.service.adapter.web.controller.service.vo.DeviceSessionRevokeRequest;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.OAuthAppService;
import net.hwyz.iov.cloud.sec.ciam.service.common.exception.CiamErrorCode;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.config.CiamDeviceTokenProperties;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 服务接口 — 设备会话撤销（SEC-CIAM-DSN-CR-005 §10.5）。
 * <p>
 * 仅受信服务（默认 sec-viam）可调用：
 * <ul>
 *   <li>调用方身份取框架 Feign 自动写入的 {@code X-Caller-Service}，并对照 allowlist 校验，
 *       不取请求体自报（与 SEC-VIAM-DSN-CR-001 R2“内网互信 + 调用方自报仅用于审计/限流”口径一致）；</li>
 *   <li>幂等：已撤销/已过期会话再次撤销返回成功；</li>
 *   <li>不实时吊销已签发令牌，明确“存量令牌最大失效时延 = TTL”（D005-09）。</li>
 * </ul>
 */
@Slf4j
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/service/device-session/v1")
public class ServiceDeviceSessionController extends BaseController {

    private final OAuthAppService oAuthAppService;
    private final CiamDeviceTokenProperties deviceTokenProperties;

    /**
     * 撤销设备会话。
     */
    @PostMapping("/revoke")
    public ApiResponse<Map<String, Object>> revoke(@RequestBody @Valid DeviceSessionRevokeRequest request,
                                                   HttpServletRequest httpRequest) {
        String caller = httpRequest.getHeader(CustomHeaders.CALLER_SERVICE_NAME);
        if (caller == null || caller.isBlank()
                || !deviceTokenProperties.revokeAllowedCallers().contains(caller.trim())) {
            log.warn("[device-session] 撤销请求调用方未授权 caller={}", caller);
            return ApiResponse.fail(CiamErrorCode.FORBIDDEN, "调用方未获准撤销设备会话");
        }

        int affected = oAuthAppService.revokeDeviceSession(
                request.getDeviceId(), request.getSessionId(), request.getReason());
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("revokedSessions", affected);
        return ApiResponse.ok(data);
    }
}
