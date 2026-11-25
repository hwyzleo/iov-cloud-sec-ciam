package net.hwyz.iov.cloud.sec.ciam.service.adapter.web.controller.service;

import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.hwyz.iov.cloud.framework.common.bean.ApiResponse;
import net.hwyz.iov.cloud.framework.common.constant.CustomHeaders;
import net.hwyz.iov.cloud.framework.common.exception.BusinessException;
import net.hwyz.iov.cloud.framework.web.controller.BaseController;
import net.hwyz.iov.cloud.sec.ciam.service.adapter.web.controller.service.vo.IviUserSessionRevokeBindingRequest;
import net.hwyz.iov.cloud.sec.ciam.service.adapter.web.controller.service.vo.IviUserSessionRevokeBindingResponse;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.IviUserSessionRevokeAppService;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.IviUserSessionRevokeFailureAuditRecorder;
import net.hwyz.iov.cloud.sec.ciam.service.common.exception.CiamErrorCode;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.RevokeBindingCommand;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.config.CiamIviUserSessionProperties;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;

/**
 * 服务接口 — 绑定关系解除后的 IVI 用户凭证撤销（SEC-CIAM-DSN-CR-007 D007-01）。
 * <p>
 * 仅受信 TSP 服务身份可调用：
 * <ul>
 *   <li>调用方身份取框架 Feign 自动写入的 {@code X-Caller-Service} 并对照 allowlist
 *       （默认 {@code iov-tsp}），不取请求体自报；普通用户/设备 token 不进入本链路；</li>
 *   <li>非法字段复用既有参数错误（701001），未受信调用方返回 701303；</li>
 *   <li>技术失败返回显式失败（701002），不伪造 {@code SUCCEEDED}，TSP 可按原 operationId 重试；</li>
 *   <li>无匹配活动会话返回 {@code SUCCEEDED + 0}，表示目标撤销态已满足。</li>
 * </ul>
 */
@Slf4j
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/service/ivi-user-session/v1")
public class ServiceIviUserSessionController extends BaseController {

    private static final int MAX_OPERATION_ID = 64;
    private static final int MAX_RELATION_ID = 64;
    private static final int MAX_ACCOUNT_ID = 64;
    private static final int MAX_VIN = 32;
    private static final int MAX_REASON = 64;

    private final IviUserSessionRevokeAppService revokeAppService;
    private final IviUserSessionRevokeFailureAuditRecorder failureAuditRecorder;
    private final CiamIviUserSessionProperties properties;

    /**
     * 按绑定关系撤销车机用户会话与 refresh（幂等）。
     */
    @PostMapping("/revoke-binding")
    public ApiResponse<IviUserSessionRevokeBindingResponse> revokeBinding(
            @RequestBody IviUserSessionRevokeBindingRequest request, HttpServletRequest httpRequest) {
        String caller = httpRequest.getHeader(CustomHeaders.CALLER_SERVICE_NAME);
        if (caller == null || caller.isBlank()
                || !properties.effectiveAllowedCallers().contains(caller.trim())) {
            log.warn("[binding-revoke] 撤销请求调用方未授权 caller={}", caller);
            return ApiResponse.fail(CiamErrorCode.FORBIDDEN, "调用方未获准撤销绑定关系");
        }

        ApiResponse<IviUserSessionRevokeBindingResponse> invalid = validate(request);
        if (invalid != null) {
            return invalid;
        }

        Instant occurredAt;
        try {
            occurredAt = OffsetDateTime.parse(request.getOccurredAt().trim(),
                    DateTimeFormatter.ISO_OFFSET_DATE_TIME).toInstant();
        } catch (DateTimeParseException e) {
            return ApiResponse.fail(CiamErrorCode.INVALID_PARAM,
                    "occurredAt 必须为带 Z 或 offset 的 ISO-8601 时刻");
        }

        RevokeBindingCommand command = RevokeBindingCommand.builder()
                .operationId(request.getOperationId().trim())
                .relationId(request.getRelationId().trim())
                .accountId(request.getAccountId().trim())
                .vin(request.getVin().trim())
                .occurredAt(occurredAt)
                .reason(request.getReason() == null ? null : request.getReason().trim())
                .build();

        try {
            int revoked = revokeAppService.revokeBinding(command);
            return ApiResponse.ok(IviUserSessionRevokeBindingResponse.succeeded(
                    command.getOperationId(), command.getRelationId(), revoked));
        } catch (BusinessException e) {
            recordFailure(command, e.getErrorCode() == null
                    ? CiamErrorCode.INTERNAL_ERROR.getCode() : e.getErrorCode().getCode());
            return ApiResponse.fail(e.getErrorCode() == null ? CiamErrorCode.INTERNAL_ERROR : e.getErrorCode(),
                    e.getMessage());
        } catch (RuntimeException e) {
            log.error("[binding-revoke] 撤销技术失败 operationId={} err={}",
                    command.getOperationId(), e.getClass().getSimpleName());
            recordFailure(command, CiamErrorCode.INTERNAL_ERROR.getCode());
            return ApiResponse.fail(CiamErrorCode.INTERNAL_ERROR, "绑定撤销未完成，可按原 operationId 重试");
        }
    }

    private void recordFailure(RevokeBindingCommand command, String reasonCode) {
        try {
            failureAuditRecorder.recordFailure(command, reasonCode);
        } catch (RuntimeException e) {
            log.error("[binding-revoke] 失败审计记录异常 reasonCode={} err={}",
                    reasonCode, e.getClass().getSimpleName());
        }
    }

    private ApiResponse<IviUserSessionRevokeBindingResponse> validate(
            IviUserSessionRevokeBindingRequest request) {
        if (request == null) {
            return ApiResponse.fail(CiamErrorCode.INVALID_PARAM, "请求体不能为空");
        }
        if (isBlank(request.getOperationId())) {
            return ApiResponse.fail(CiamErrorCode.INVALID_PARAM, "operationId 不能为空");
        }
        if (request.getOperationId().trim().length() > MAX_OPERATION_ID) {
            return ApiResponse.fail(CiamErrorCode.INVALID_PARAM, "operationId 长度不能超过 64");
        }
        if (isBlank(request.getRelationId())) {
            return ApiResponse.fail(CiamErrorCode.INVALID_PARAM, "relationId 不能为空");
        }
        if (request.getRelationId().trim().length() > MAX_RELATION_ID) {
            return ApiResponse.fail(CiamErrorCode.INVALID_PARAM, "relationId 长度不能超过 64");
        }
        if (isBlank(request.getAccountId())) {
            return ApiResponse.fail(CiamErrorCode.INVALID_PARAM, "accountId 不能为空");
        }
        if (request.getAccountId().trim().length() > MAX_ACCOUNT_ID) {
            return ApiResponse.fail(CiamErrorCode.INVALID_PARAM, "accountId 长度不能超过 64");
        }
        if (isBlank(request.getVin())) {
            return ApiResponse.fail(CiamErrorCode.INVALID_PARAM, "vin 不能为空");
        }
        if (request.getVin().trim().length() > MAX_VIN) {
            return ApiResponse.fail(CiamErrorCode.INVALID_PARAM, "vin 长度不能超过 32");
        }
        if (isBlank(request.getOccurredAt())) {
            return ApiResponse.fail(CiamErrorCode.INVALID_PARAM, "occurredAt 不能为空");
        }
        if (request.getReason() != null && request.getReason().trim().length() > MAX_REASON) {
            return ApiResponse.fail(CiamErrorCode.INVALID_PARAM, "reason 长度不能超过 64");
        }
        return null;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
