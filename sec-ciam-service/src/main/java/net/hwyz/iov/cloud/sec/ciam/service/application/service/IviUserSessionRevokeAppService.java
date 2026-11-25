package net.hwyz.iov.cloud.sec.ciam.service.application.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.hwyz.iov.cloud.framework.common.util.DateTimeUtil;
import net.hwyz.iov.cloud.sec.ciam.service.common.audit.AuditEventType;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.AuditLog;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.AuditLogRepository;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.IviSessionDomainService;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.RevokeBindingCommand;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.config.CiamIviUserSessionProperties;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;

/**
 * 绑定关系解除后的 IVI 用户凭证撤销用例（SEC-CIAM-DSN-CR-007 D007-01～D007-07）。
 * <p>
 * 职责边界：
 * <ul>
 *   <li>CIAM 只接收 TSP 关系释放事实并管理自身会话/令牌，不查询、不回写 TSP 关系（D007-04）；</li>
 *   <li>会话撤销、refresh/令牌族撤销与审计在同一本地事务收敛；任一步失败整体回滚并显式失败（D007-03）；</li>
 *   <li>幂等以目标终态为依据：同 operationId 重试或已无匹配活动会话时仍成功，数量可为 0（D007-03/D007-04）；</li>
 *   <li>不更新 {@code ciam_device_session}，不影响手机会话与其它车辆/关系（D007-02）。</li>
 * </ul>
 * 审计通过 {@link AuditLogRepository} 在调用方事务内直写，不使用会吞掉失败并降级为日志的
 * {@code PersistentAuditLogger}，以满足“审计失败即回滚”的原子性要求。去重键为
 * {@code traceId=operationId}，且成功审计的 {@code auditId} 由 operationId 确定性派生：
 * 同一 operationId 的并发重试会命中主键唯一约束而不会写出第二条撤销事实（无需新增 DDL）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class IviUserSessionRevokeAppService {

    private static final String REQUEST_URI = "/api/service/ivi-user-session/v1/revoke-binding";
    private static final String REQUEST_METHOD = "POST";
    private static final String SUCCESS_CODE = "000000";
    private static final String STATUS_SUCCEEDED = "SUCCEEDED";

    private final IviSessionDomainService iviSessionDomainService;
    private final AuditLogRepository auditLogRepository;
    private final CiamIviUserSessionProperties properties;

    /**
     * 按 {relationId, accountId, vin, clientType=IVI} 撤销车机用户会话与 refresh。
     * <p>
     * 调用方（Controller）已完成服务鉴权与字段校验；本方法只做用例编排与事务边界。
     *
     * @param command 撤销命令
     * @return 本次实际撤销（ACTIVE→INVALID）的会话数，重试或零匹配时为 0
     */
    @Transactional(rollbackFor = Exception.class)
    public int revokeBinding(RevokeBindingCommand command) {
        Instant receivedAt = DateTimeUtil.getNowInstant();
        int revoked = iviSessionDomainService.invalidateByBindingRelation(
                command.getRelationId(),
                command.getAccountId(),
                command.getVin(),
                properties.effectiveClientType(),
                command.getReason());
        // 同一事务内写成功审计：写入失败即抛出并回滚会话/refresh 变更（FR-CIAM-007-03）
        writeSuccessAudit(command, receivedAt, DateTimeUtil.getNowInstant(), revoked);
        return revoked;
    }

    private void writeSuccessAudit(RevokeBindingCommand command, Instant receivedAt,
                                   Instant processedAt, int revoked) {
        if (hasSuccessAudit(command.getOperationId())) {
            // operationId 重试：目标终态已满足，不重复生成撤销事实与审计
            log.info("[binding-revoke] 重复请求，跳过重复审计 operationId={}", command.getOperationId());
            return;
        }
        AuditLog auditLog = AuditLog.builder()
                .auditId(successAuditId(command.getOperationId()))
                .userId(mask(command.getAccountId()))
                .clientType(properties.effectiveClientType())
                .eventType(AuditEventType.BINDING_RELATION_REVOKED.getCategory())
                .eventName(AuditEventType.BINDING_RELATION_REVOKED.getDescription())
                .operationResult(1)
                .requestUri(REQUEST_URI)
                .requestMethod(REQUEST_METHOD)
                .responseCode(SUCCESS_CODE)
                .traceId(command.getOperationId())
                .requestSnapshot(snapshot(command, receivedAt, processedAt, revoked, STATUS_SUCCEEDED))
                .description("status=" + STATUS_SUCCEEDED + ";revokedSessionCount=" + revoked)
                .eventTime(processedAt)
                .build();
        try {
            auditLogRepository.insert(auditLog);
        } catch (DuplicateKeyException e) {
            // 并发同 operationId：主键唯一约束兜底，视为已记录（幂等），不重复生成撤销事实
            log.info("[binding-revoke] 并发重复请求，审计已由唯一键去重 operationId={}",
                    command.getOperationId());
            return;
        }
        log.info("[binding-revoke] 撤销完成 operationId={} relationId={} vehicleId={} revokedSessionCount={} cost={}ms",
                command.getOperationId(), mask(command.getRelationId()), mask(command.getVin()),
                revoked, processedAt.toEpochMilli() - receivedAt.toEpochMilli());
    }

    private boolean hasSuccessAudit(String operationId) {
        if (operationId == null || operationId.isBlank()) {
            return false;
        }
        // 按确定性 auditId（主键唯一索引）判定，避免 trace_id 无索引的全表扫描
        return auditLogRepository.findByAuditId(successAuditId(operationId.trim()))
                .filter(log -> AuditEventType.BINDING_RELATION_REVOKED.getCategory().equals(log.getEventType()))
                .filter(log -> Integer.valueOf(1).equals(log.getOperationResult()))
                .isPresent();
    }

    /**
     * 审计快照：只含操作/关系/车辆摘要、结果、原因、时间与数量；不含账号明文、token 原值（D007-07）。
     */
    static String snapshot(RevokeBindingCommand command, Instant receivedAt, Instant processedAt,
                           int revoked, String status) {
        return "operationId=" + command.getOperationId()
                + ";relationId=" + mask(command.getRelationId())
                + ";vin=" + mask(command.getVin())
                + ";occurredAt=" + command.getOccurredAt()
                + ";receivedAt=" + receivedAt
                + ";processedAt=" + processedAt
                + ";reason=" + (command.getReason() == null ? "" : command.getReason())
                + ";status=" + status
                + ";revokedSessionCount=" + revoked;
    }

    static String generateAuditId() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    /**
     * 成功审计的确定性标识：同一 operationId 恒得同一 auditId，由主键唯一约束兜底并发去重。
     */
    static String successAuditId(String operationId) {
        String seed = AuditEventType.BINDING_RELATION_REVOKED.getCategory() + ":" + operationId;
        return UUID.nameUUIDFromBytes(seed.getBytes(StandardCharsets.UTF_8)).toString().replace("-", "");
    }

    static String mask(String value) {
        if (value == null || value.isBlank()) {
            return "****";
        }
        String trimmed = value.trim();
        if (trimmed.length() <= 8) {
            return "****";
        }
        return trimmed.substring(0, 4) + "****" + trimmed.substring(trimmed.length() - 4);
    }
}
