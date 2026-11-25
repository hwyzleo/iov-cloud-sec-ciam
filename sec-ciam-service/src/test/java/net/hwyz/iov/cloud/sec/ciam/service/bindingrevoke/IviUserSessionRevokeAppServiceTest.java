package net.hwyz.iov.cloud.sec.ciam.service.bindingrevoke;

import net.hwyz.iov.cloud.sec.ciam.service.application.service.IviUserSessionRevokeAppService;
import net.hwyz.iov.cloud.sec.ciam.service.common.audit.AuditEventType;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.AuditLog;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.AuditLogRepository;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.IviSessionDomainService;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.RevokeBindingCommand;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.config.CiamIviUserSessionProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.springframework.dao.DuplicateKeyException;

/**
 * 绑定关系解除撤销用例测试（SEC-CIAM-DSN-CR-007 AC007-02/04/06/08/09）。
 * <p>
 * 覆盖：领域调用参数（IVI 类型取自配置）、同事务成功审计与去重、审计失败向上抛出以触发回滚、
 * 审计快照脱敏（无账号明文与 token 原值）。
 */
class IviUserSessionRevokeAppServiceTest {

    private static final String OPERATION_ID = "UBO-0001";
    private static final String RELATION_ID = "REL-0001";
    private static final String ACCOUNT_ID = "ACCOUNT-INTERNAL-0001";
    private static final String VIN = "LSVAA1234567890AB";

    private IviSessionDomainService domainService;
    private AuditLogRepository auditLogRepository;
    private IviUserSessionRevokeAppService appService;
    private RevokeBindingCommand command;

    @BeforeEach
    void setUp() {
        domainService = mock(IviSessionDomainService.class);
        auditLogRepository = mock(AuditLogRepository.class);
        appService = new IviUserSessionRevokeAppService(
                domainService, auditLogRepository, new CiamIviUserSessionProperties());
        command = RevokeBindingCommand.builder()
                .operationId(OPERATION_ID)
                .relationId(RELATION_ID)
                .accountId(ACCOUNT_ID)
                .vin(VIN)
                .occurredAt(Instant.parse("2026-11-25T02:00:00Z"))
                .reason("CUSTOMER_VERIFIED_REQUEST")
                .build();
    }

    @Test
    @DisplayName("AC007-02/09：撤销并按 IVI 范围审计，快照不含账号明文与 token 原值")
    void revokesAndWritesMaskedAudit() {
        when(domainService.invalidateByBindingRelation(RELATION_ID, ACCOUNT_ID, VIN, "IVI",
                "CUSTOMER_VERIFIED_REQUEST")).thenReturn(2);

        int revoked = appService.revokeBinding(command);

        assertEquals(2, revoked);
        ArgumentCaptor<AuditLog> captor = ArgumentCaptor.forClass(AuditLog.class);
        verify(auditLogRepository).insert(captor.capture());
        AuditLog audit = captor.getValue();
        assertEquals(AuditEventType.BINDING_RELATION_REVOKED.getCategory(), audit.getEventType());
        assertEquals(OPERATION_ID, audit.getTraceId());
        assertEquals("IVI", audit.getClientType());
        assertEquals(1, audit.getOperationResult());
        assertFalse(audit.getRequestSnapshot().contains(ACCOUNT_ID), "审计不得包含账号明文");
        assertTrue(audit.getRequestSnapshot().contains("revokedSessionCount=2"));
        assertEquals("ACCO****0001", audit.getUserId());
    }

    @Test
    @DisplayName("AC007-06：同 operationId 重试已有成功审计 → 本次 0 且不重复写审计")
    void retryDoesNotDuplicateAudit() {
        when(domainService.invalidateByBindingRelation(anyString(), anyString(), anyString(), anyString(), any()))
                .thenReturn(0);
        AuditLog existing = AuditLog.builder()
                .eventType(AuditEventType.BINDING_RELATION_REVOKED.getCategory())
                .operationResult(1)
                .traceId(OPERATION_ID)
                .build();
        when(auditLogRepository.findByAuditId(anyString())).thenReturn(java.util.Optional.of(existing));

        int revoked = appService.revokeBinding(command);

        assertEquals(0, revoked);
        verify(auditLogRepository, never()).insert(any());
    }

    @Test
    @DisplayName("AC007-05/06：并发同 operationId 触发审计主键唯一冲突 → 视为已记录（幂等，不失败）")
    void duplicateAuditKeyTreatedAsIdempotent() {
        when(domainService.invalidateByBindingRelation(anyString(), anyString(), anyString(), anyString(), any()))
                .thenReturn(0);
        when(auditLogRepository.findByAuditId(anyString())).thenReturn(java.util.Optional.empty());
        when(auditLogRepository.insert(any())).thenThrow(new DuplicateKeyException("uk_audit_id"));

        assertEquals(0, appService.revokeBinding(command));
    }

    @Test
    @DisplayName("AC007-04：审计写入失败向上抛出（同事务回滚语义），不返回成功")
    void auditFailurePropagates() {
        when(domainService.invalidateByBindingRelation(anyString(), anyString(), anyString(), anyString(), any()))
                .thenReturn(1);
        when(auditLogRepository.findByAuditId(anyString())).thenReturn(java.util.Optional.empty());
        when(auditLogRepository.insert(any())).thenThrow(new IllegalStateException("audit insert failed"));

        assertThrows(IllegalStateException.class, () -> appService.revokeBinding(command));
    }

    @Test
    @DisplayName("零匹配首次请求：SUCCEEDED 语义下仍写一条数量为 0 的审计")
    void zeroMatchStillAudited() {
        when(domainService.invalidateByBindingRelation(anyString(), anyString(), anyString(), anyString(), any()))
                .thenReturn(0);
        when(auditLogRepository.findByAuditId(anyString())).thenReturn(java.util.Optional.empty());

        assertEquals(0, appService.revokeBinding(command));
        verify(auditLogRepository).findByAuditId(org.mockito.ArgumentMatchers.anyString());
        verify(auditLogRepository).insert(any());
    }
}
