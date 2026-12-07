package net.hwyz.iov.cloud.sec.ciam.service.adapter.web.controller.mobile;

import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import net.hwyz.iov.cloud.framework.common.bean.ApiResponse;
import net.hwyz.iov.cloud.framework.common.exception.BusinessException;
import net.hwyz.iov.cloud.framework.web.context.SecurityContextHolder;
import net.hwyz.iov.cloud.framework.web.controller.BaseController;
import net.hwyz.iov.cloud.sec.ciam.service.adapter.web.controller.mobile.vo.MobileAppKeyIssueRequest;
import net.hwyz.iov.cloud.sec.ciam.service.adapter.web.controller.mobile.vo.MobileAppKeyVo;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.AppKeyAppService;
import net.hwyz.iov.cloud.sec.ciam.service.common.exception.CiamErrorCode;
import net.hwyz.iov.cloud.sec.ciam.service.common.security.JwtAuthenticationFilter;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 手机端 AppKey 控制器（SEC-CIAM-DSN-CR-010 §15.4）。
 * <p>
 * 端点位于 {@code /api/mobile/**}，由 {@link JwtAuthenticationFilter} 强制校验
 * “活跃 MOBILE 会话 + user/client/clientType/device 声明与会话完全一致”，因此：
 * <ul>
 *   <li>用户、客户端、终端类型与 device_id 只取认证上下文，不信任请求体自报；</li>
 *   <li>请求体只承载设备指纹（审计补充，不覆盖会话 device_id）；</li>
 *   <li>签发/轮换响应一次性返回明文 Secret，重复签发引导轮换（不重发 Secret）。</li>
 * </ul>
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/mobile/app/v1")
public class MobileAppKeyController extends BaseController {

    private final AppKeyAppService appKeyAppService;

    /**
     * 签发 AppKey（SDK 首次注册）。
     */
    @PostMapping("/app-keys")
    public ApiResponse<MobileAppKeyVo> issue(@RequestBody(required = false) MobileAppKeyIssueRequest request,
                                             HttpServletRequest httpRequest) {
        AuthenticatedContext context = requireContext(httpRequest);
        if (request == null) {
            throw new BusinessException(CiamErrorCode.INVALID_PARAM, "请求体不能为空");
        }
        return ApiResponse.ok(toVo(appKeyAppService.issue(context.userId(), context.clientId(),
                context.clientType(), context.deviceId(), request.getDeviceFingerprint())));
    }

    /**
     * 轮换 AppKey（SDK 静默轮换）。
     */
    @PostMapping("/app-keys/{appId}/rotate")
    public ApiResponse<MobileAppKeyVo> rotate(@PathVariable("appId") String appId,
                                              @RequestBody(required = false) MobileAppKeyIssueRequest request,
                                              HttpServletRequest httpRequest) {
        AuthenticatedContext context = requireContext(httpRequest);
        String fingerprint = request == null ? null : request.getDeviceFingerprint();
        return ApiResponse.ok(toVo(appKeyAppService.rotate(context.userId(), context.clientId(),
                context.clientType(), context.deviceId(), appId, fingerprint)));
    }

    // ---- 内部方法 ----

    private AuthenticatedContext requireContext(HttpServletRequest request) {
        String userId = SecurityContextHolder.getUserId();
        String clientId = requestAttribute(request, JwtAuthenticationFilter.ATTR_CLIENT_ID);
        String clientType = requestAttribute(request, JwtAuthenticationFilter.ATTR_CLIENT_TYPE);
        String deviceId = requestAttribute(request, JwtAuthenticationFilter.ATTR_DEVICE_ID);
        if (userId == null || userId.isBlank()) {
            throw new BusinessException(CiamErrorCode.UNAUTHORIZED, "缺少认证用户上下文");
        }
        return new AuthenticatedContext(userId, clientId, clientType, deviceId);
    }

    private static String requestAttribute(HttpServletRequest request, String name) {
        Object value = request.getAttribute(name);
        return value == null ? null : String.valueOf(value);
    }

    private static MobileAppKeyVo toVo(AppKeyAppService.AppKeyIssued issued) {
        return MobileAppKeyVo.builder()
                .appId(issued.appId())
                .appSecret(issued.appSecret())
                .secretVersion(issued.secretVersion())
                .expiresAt(issued.expiresAt())
                .build();
    }

    private record AuthenticatedContext(String userId, String clientId, String clientType, String deviceId) {
    }
}
