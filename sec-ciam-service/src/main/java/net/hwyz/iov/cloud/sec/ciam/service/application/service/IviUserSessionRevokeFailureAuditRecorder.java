package net.hwyz.iov.cloud.sec.ciam.service.application.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.hwyz.iov.cloud.framework.common.util.DateTimeUtil;
import net.hwyz.iov.cloud.sec.ciam.service.common.audit.AuditEventType;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.AuditLog;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.AuditLogRepository;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.RevokeBindingCommand;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

/**
 * 绑定关系解除撤销失败审计（SEC-CIAM-DSN-CR-007 D007-07）。
 * <p>
 * 技术失败时撤销事务已整体回滚，成功审计不会落库，故失败留痕必须使用独立事务
 * （{@code REQUIRES_NEW}）尽力写入，且不得影响本次响应：
 * <ul>
 *   <li>只记录操作/关系/车辆摘要、结果与原因码，不记录账号明文、token 原值或原始异常；</li>
 *   <li>失败审计自身写入失败只打印告警，不改变“显式失败”响应。</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class IviUserSessionRevokeFailureAuditRecorder {

    private static final String REQUEST_URI = "/api/service/ivi-user-session/v1/revoke-binding";
    private static final String REQUEST_METHOD = "POST";
    private static final String STATUS_FAILED = "FAILED";

    private final AuditLogRepository auditLogRepository;

    /**
     * 记录一次撤销失败（独立事务，尽力而为）。
     *
     * @param command    撤销命令
     * @param reasonCode 失败原因码（错误码，不含原始异常信息）
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public void recordFailure(RevokeBindingCommand command, String reasonCode) {
        try {
            Instant now = DateTimeUtil.getNowInstant();
            AuditLog auditLog = AuditLog.builder()
                    .auditId(IviUserSessionRevokeAppService.generateAuditId())
                    .userId(IviUserSessionRevokeAppService.mask(command.getAccountId()))
                    .eventType(AuditEventType.BINDING_RELATION_REVOKE_FAILED.getCategory())
                    .eventName(AuditEventType.BINDING_RELATION_REVOKE_FAILED.getDescription())
                    .operationResult(0)
                    .requestUri(REQUEST_URI)
                    .requestMethod(REQUEST_METHOD)
                    .responseCode(reasonCode)
                    .traceId(command.getOperationId())
                    .requestSnapshot(IviUserSessionRevokeAppService.snapshot(
                            command, now, now, 0, STATUS_FAILED))
                    .description("status=" + STATUS_FAILED + ";reasonCode=" + reasonCode)
                    .eventTime(now)
                    .build();
            auditLogRepository.insert(auditLog);
        } catch (RuntimeException e) {
            log.error("[binding-revoke] 撤销失败审计写入失败 reasonCode={} err={}",
                    reasonCode, e.getClass().getSimpleName());
        }
    }
}
