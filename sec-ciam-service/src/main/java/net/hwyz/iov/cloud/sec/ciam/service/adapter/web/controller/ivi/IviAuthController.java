package net.hwyz.iov.cloud.sec.ciam.service.adapter.web.controller.ivi;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import net.hwyz.iov.cloud.framework.common.bean.ApiResponse;
import net.hwyz.iov.cloud.framework.web.controller.BaseController;
import net.hwyz.iov.cloud.sec.ciam.service.adapter.web.controller.ivi.vo.DeviceTokenRequest;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.OAuthAppService;
import net.hwyz.iov.cloud.sec.ciam.service.common.exception.CiamErrorCode;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.config.CiamDeviceTokenProperties;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * IVI 车机身份控制器（SEC-CIAM-DSN-CR-005 §10.5）。
 * <p>
 * 车机在用户登录前通过设备证明换取短时设备令牌；不使用 {@code /api/open/**}（开放平台域），
 * 也不接受 {@code client_secret}。响应不含 {@code refresh_token}。
 */
@RestController
@RequestMapping("/api/ivi/auth/v1")
@RequiredArgsConstructor
public class IviAuthController extends BaseController {

    private final OAuthAppService oAuthAppService;
    private final CiamDeviceTokenProperties deviceTokenProperties;

    /**
     * 设备身份令牌签发/续期（同一入口：续期=重新执行设备证明）。
     */
    @PostMapping("/token")
    public ApiResponse<Map<String, Object>> token(@RequestBody @Valid DeviceTokenRequest request) {
        if (!deviceTokenProperties.effectiveGrantType().equals(request.getGrantType())) {
            return ApiResponse.fail(CiamErrorCode.DEVICE_GRANT_NOT_ALLOWED,
                    "不支持的授权类型: " + request.getGrantType());
        }
        return ApiResponse.ok(oAuthAppService.handleDeviceIdentityGrant(
                request.getClientId(), request.getDeviceId(), request.getProofType(),
                request.getProof(), request.getNonce(), request.getScope()));
    }
}
