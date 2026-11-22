package net.hwyz.iov.cloud.sec.ciam.service.adapter.web.controller.ivi;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import net.hwyz.iov.cloud.framework.common.bean.ApiResponse;
import net.hwyz.iov.cloud.framework.web.controller.BaseController;
import net.hwyz.iov.cloud.sec.ciam.service.adapter.web.controller.ivi.vo.IviTokenRequest;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.OAuthAppService;
import net.hwyz.iov.cloud.sec.ciam.service.common.exception.CiamErrorCode;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.config.CiamBindingTicketProperties;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.config.CiamDeviceTokenProperties;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * IVI 车机身份控制器（SEC-CIAM-DSN-CR-005 §10.5 / SEC-CIAM-DSN-CR-006 D006-01）。
 * <p>
 * 同一端点按 {@code grant_type} 分发，车机只面对一个 IVI 认证端点：
 * <ul>
 *   <li>{@code device-identity}：设备证明换短时设备令牌（无 refresh_token）；</li>
 *   <li>{@code binding-ticket}：Bearer 设备令牌 + TSP 一次性票据换用户令牌
 *       （含设备绑定 refresh_token）；</li>
 * </ul>
 * 不使用 {@code /api/open/**}（开放平台域），不接受 {@code client_secret}，
 * 也不接受请求体自报 {@code client_type}/{@code vehicle_id}/{@code user_id}。
 */
@RestController
@RequestMapping("/api/ivi/auth/v1")
@RequiredArgsConstructor
public class IviAuthController extends BaseController {

    private static final String AUTHORIZATION_HEADER = "Authorization";
    private static final String BEARER_PREFIX = "Bearer ";

    private final OAuthAppService oAuthAppService;
    private final CiamDeviceTokenProperties deviceTokenProperties;
    private final CiamBindingTicketProperties bindingTicketProperties;

    /**
     * 车机令牌签发（按 grant_type 分发）。
     */
    @PostMapping("/token")
    public ApiResponse<Map<String, Object>> token(@RequestBody @Valid IviTokenRequest request,
                                                  HttpServletRequest httpRequest) {
        String grantType = request.getGrantType() == null ? "" : request.getGrantType().trim();

        if (deviceTokenProperties.effectiveGrantType().equals(grantType)) {
            return deviceIdentityToken(request);
        }
        if (bindingTicketProperties.effectiveGrantType().equals(grantType)) {
            return bindingTicketToken(request, httpRequest);
        }
        return ApiResponse.fail(CiamErrorCode.DEVICE_GRANT_NOT_ALLOWED,
                "不支持的授权类型: " + request.getGrantType());
    }

    private ApiResponse<Map<String, Object>> deviceIdentityToken(IviTokenRequest request) {
        if (isBlank(request.getProofType())) {
            return ApiResponse.fail(CiamErrorCode.INVALID_PARAM, "证明类型不能为空");
        }
        if (isBlank(request.getProof())) {
            return ApiResponse.fail(CiamErrorCode.INVALID_PARAM, "设备证明不能为空");
        }
        if (isBlank(request.getNonce())) {
            return ApiResponse.fail(CiamErrorCode.INVALID_PARAM, "nonce 不能为空");
        }
        return ApiResponse.ok(oAuthAppService.handleDeviceIdentityGrant(
                request.getClientId(), request.getDeviceId(), request.getProofType(),
                request.getProof(), request.getNonce(), request.getScope()));
    }

    private ApiResponse<Map<String, Object>> bindingTicketToken(IviTokenRequest request,
                                                                HttpServletRequest httpRequest) {
        String deviceToken = extractBearerToken(httpRequest);
        if (deviceToken == null) {
            return ApiResponse.fail(CiamErrorCode.TOKEN_INVALID, "缺少 Authorization: Bearer 设备令牌");
        }
        if (isBlank(request.getTicket())) {
            return ApiResponse.fail(CiamErrorCode.INVALID_PARAM, "登录票据不能为空");
        }
        return ApiResponse.ok(oAuthAppService.handleBindingTicketGrant(
                deviceToken, request.getClientId(), request.getTicket()));
    }

    private static String extractBearerToken(HttpServletRequest request) {
        String header = request.getHeader(AUTHORIZATION_HEADER);
        if (header == null || !header.startsWith(BEARER_PREFIX)) {
            return null;
        }
        String token = header.substring(BEARER_PREFIX.length()).trim();
        return token.isEmpty() ? null : token;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
