package net.hwyz.iov.cloud.sec.ciam.service.adapter.web.controller.mpt;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.hwyz.iov.cloud.framework.common.bean.ApiResponse;
import net.hwyz.iov.cloud.framework.common.bean.PageResult;
import net.hwyz.iov.cloud.framework.security.annotation.RequiresPermissions;
import net.hwyz.iov.cloud.framework.web.context.SecurityContextHolder;
import net.hwyz.iov.cloud.framework.web.controller.BaseController;
import net.hwyz.iov.cloud.sec.ciam.service.adapter.web.controller.mpt.vo.MptAppKeyRevokeRequest;
import net.hwyz.iov.cloud.sec.ciam.service.adapter.web.controller.mpt.vo.MptAppKeyVo;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.AppKeyAppService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 运营后台管理控制器 — AppKey 查询与吊销（SEC-CIAM-DSN-CR-010 §15.5）。
 * <p>
 * 权限边界：
 * <ul>
 *   <li>只读查询：{@code user:account:app-key:view}（与吊销权限分离）；</li>
 *   <li>吊销：{@code user:account:app-key:revoke}；</li>
 *   <li>权限点入库属 EDD-MPT 跨项目事项；前端隐藏不能替代服务端授权，本层为最终边界。</li>
 * </ul>
 * 脱敏边界：不返回 Secret 明文/密文，属主与设备只给摘要，指纹只给长度与前尾片段。
 */
@Slf4j
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/mpt/app-key/v1")
public class MptAppKeyController extends BaseController {

    private final AppKeyAppService appKeyAppService;

    /**
     * 检索 AppKey（按 userId 或 AppId，分页）。
     */
    @RequiresPermissions("user:account:app-key:view")
    @GetMapping("/app-keys")
    public ApiResponse<PageResult<MptAppKeyVo>> searchAppKeys(
            @RequestParam(required = false) String userId,
            @RequestParam(required = false) String appId) {
        startPage();
        List<MptAppKeyVo> list = appKeyAppService.listForAdmin(userId, appId).stream()
                .map(MptAppKeyController::toVo)
                .toList();
        return ApiResponse.ok(getPageResult(list));
    }

    /**
     * 吊销 AppKey（幂等，写脱敏审计）。
     */
    @RequiresPermissions("user:account:app-key:revoke")
    @PostMapping("/app-keys/{appId}/revoke")
    public ApiResponse<MptAppKeyVo> revoke(@PathVariable("appId") String appId,
                                           @RequestBody(required = false) MptAppKeyRevokeRequest request) {
        String operator = currentOperator();
        String reason = request == null ? null : request.getReason();
        AppKeyAppService.AppKeyRevokeResult result = appKeyAppService.revoke(appId, reason, operator);
        log.info("[app-key] MPT 吊销完成 appId={} operator={} status={}",
                result.appId(), operator, result.status());
        return ApiResponse.ok(MptAppKeyVo.builder()
                .appId(result.appId())
                .status(result.status())
                .build());
    }

    // ---- 内部方法 ----

    private static String currentOperator() {
        String userName = SecurityContextHolder.getUserName();
        if (userName != null && !userName.isBlank()) {
            return userName.trim();
        }
        String userId = SecurityContextHolder.getUserId();
        return userId == null || userId.isBlank() ? "mpt" : userId.trim();
    }

    private static MptAppKeyVo toVo(AppKeyAppService.AppKeySummaryView view) {
        return MptAppKeyVo.builder()
                .appId(view.appId())
                .userId(view.userId())
                .clientId(view.clientId())
                .deviceId(view.deviceId())
                .deviceFingerprintDigest(view.deviceFingerprintDigest())
                .secretVersion(view.secretVersion())
                .status(view.status())
                .issuedAt(view.issuedAt())
                .expiresAt(view.expiresAt())
                .revokedAt(view.revokedAt())
                .revokeReason(view.revokeReason())
                .updatedAt(view.updatedAt())
                .build();
    }
}
