package net.hwyz.iov.cloud.sec.ciam.service.devicetoken;

import net.hwyz.iov.cloud.framework.common.exception.BusinessException;
import net.hwyz.iov.cloud.sec.ciam.service.common.exception.CiamErrorCode;
import net.hwyz.iov.cloud.sec.ciam.service.domain.enums.DeviceSessionStatus;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.DeviceSession;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.DeviceSessionRepository;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.DeviceSessionDomainService;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.DeviceTokenIssueCommand;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;


import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 设备会话领域服务测试（SEC-CIAM-DSN-CR-005 §10.4，D005-05/06/09，TC005-01/05/06）。
 * <p>
 * 使用可控的仓储桩验证：一设备一活跃会话（旧会话被替换）、并发冲突映射 701329、
 * 撤销幂等与原因码归一。
 */
class DeviceSessionDomainServiceTest {

    private static final String DEVICE_ID = "LSVAA1234567890AB-ivi";
    private static final String CLIENT_ID = "ivi-capp";

    private DeviceSessionRepository repository;
    private DeviceSessionDomainService service;

    @BeforeEach
    void setUp() {
        repository = mock(DeviceSessionRepository.class);
        service = new DeviceSessionDomainService(repository);
    }

    private DeviceTokenIssueCommand command() {
        return DeviceTokenIssueCommand.builder()
                .deviceId(DEVICE_ID)
                .devicePrincipal("principal-001")
                .clientId(CLIENT_ID)
                .clientType("IVI")
                .scope("vehicle.activation")
                .vehicleId("LSVAA1234567890AB")
                .proofType("MTLS_CERT")
                .proofDigest("d".repeat(64))
                .ttlSeconds(900)
                .build();
    }

    @Test
    @DisplayName("TC005-01：首次签发写入 ACTIVE 设备会话，携带服务端事实（IVI/VIN）")
    void issueCreatesActiveSession() {
        when(repository.findByDeviceIdAndStatus(eq(DEVICE_ID), anyInt())).thenReturn(List.of());
        when(repository.supersedeActiveByDeviceId(eq(DEVICE_ID), any(), anyString())).thenReturn(0);
        when(repository.insert(any(DeviceSession.class))).thenReturn(1);

        DeviceSession session = service.issue(command());

        assertEquals(DeviceSessionStatus.ACTIVE.getCode(), session.getSessionStatus());
        assertEquals("IVI", session.getClientType());
        assertEquals("LSVAA1234567890AB", session.getVehicleId());
        assertEquals("vehicle.activation", session.getScope());
        assertNull(session.getLastRenewedAt(), "首次签发不应标记续期");
        assertNotNull(session.getSessionId());
        verify(repository).supersedeActiveByDeviceId(eq(DEVICE_ID), any(), eq(DeviceSessionDomainService.REASON_SUPERSEDED));
        verify(repository).insert(any(DeviceSession.class));
    }

    @Test
    @DisplayName("TC005-05：续期换新 → 旧会话状态收敛为已过期/被替换，仅 1 条活跃会话")
    void issueSupersedesPreviousActiveSession() {
        DeviceSession previous = DeviceSession.builder()
                .sessionId("old-session")
                .deviceId(DEVICE_ID)
                .sessionStatus(DeviceSessionStatus.ACTIVE.getCode())
                .expireTime(Instant.now().plusSeconds(300))
                .build();
        when(repository.findByDeviceIdAndStatus(eq(DEVICE_ID), eq(DeviceSessionStatus.ACTIVE.getCode())))
                .thenReturn(List.of(previous), List.of(previous), List.of(previous));
        when(repository.supersedeActiveByDeviceId(eq(DEVICE_ID), any(), eq(DeviceSessionDomainService.REASON_SUPERSEDED)))
                .thenReturn(1);
        when(repository.insert(any(DeviceSession.class))).thenReturn(1);

        DeviceSession session = service.issue(command());

        assertNotEquals("old-session", session.getSessionId());
        assertNotNull(session.getLastRenewedAt(), "续期应记录最近续期时刻");
        verify(repository).supersedeActiveByDeviceId(eq(DEVICE_ID), any(),
                eq(DeviceSessionDomainService.REASON_SUPERSEDED));
    }

    @Test
    @DisplayName("TC005-05：并发签发触发唯一约束兜底 → 701329（可重试）")
    void concurrentIssueMapsToConflict() {
        when(repository.findByDeviceIdAndStatus(eq(DEVICE_ID), anyInt())).thenReturn(new ArrayList<>());
        when(repository.supersedeActiveByDeviceId(eq(DEVICE_ID), any(), anyString())).thenReturn(0);
        when(repository.insert(any(DeviceSession.class)))
                .thenThrow(new DuplicateKeyException("Duplicate entry for key 'uk_active_device'"));

        BusinessException ex = assertThrows(BusinessException.class, () -> service.issue(command()));
        assertEquals(CiamErrorCode.DEVICE_SESSION_CONFLICT, ex.getErrorCode());
    }

    @Test
    @DisplayName("TC005-06：按设备撤销返回影响行数，撤销原因缺省归一为 REVOKED")
    void revokeByDeviceId() {
        when(repository.revokeActiveByDeviceId(eq(DEVICE_ID), any(), eq("REVOKED"))).thenReturn(1);

        assertEquals(1, service.revoke(DEVICE_ID, null, null));
        verify(repository).revokeActiveByDeviceId(eq(DEVICE_ID), any(), eq("REVOKED"));
    }

    @Test
    @DisplayName("TC005-06：撤销幂等 —— 无活跃会话时返回 0 且不抛错")
    void revokeIsIdempotent() {
        when(repository.revokeActiveBySessionId(eq("session-1"), any(), eq("DEVICE_RETIRED"))).thenReturn(0);

        assertEquals(0, service.revoke(null, "session-1", "DEVICE_RETIRED"));
    }

    @Test
    @DisplayName("撤销原因超长按 64 截断（与 DDL 对齐），不产生写库失败")
    void revokeTruncatesReason() {
        String longReason = "R".repeat(80);
        when(repository.revokeActiveByDeviceId(eq(DEVICE_ID), any(), anyString())).thenReturn(1);

        service.revoke(DEVICE_ID, null, longReason);

        verify(repository).revokeActiveByDeviceId(eq(DEVICE_ID), any(), eq("R".repeat(64)));
    }

    @Test
    @DisplayName("撤销缺少 device_id 与 session_id → 参数错误")
    void revokeWithoutTargetRejected() {
        BusinessException ex = assertThrows(BusinessException.class, () -> service.revoke(" ", null, null));
        assertEquals(CiamErrorCode.INVALID_PARAM, ex.getErrorCode());
    }

    @Test
    @DisplayName("按会话撤销优先于按设备撤销")
    void revokePrefersSessionId() {
        when(repository.revokeActiveBySessionId(eq("session-2"), any(), anyString())).thenReturn(1);

        service.revoke(DEVICE_ID, "session-2", "OPS");

        verify(repository).revokeActiveBySessionId(eq("session-2"), any(), eq("OPS"));
        verify(repository, never()).revokeActiveByDeviceId(anyString(), any(), anyString());
    }

    @Test
    @DisplayName("仓储查询在签发时不得按过期时间过滤（过期收敛由状态字段承担）")
    void issueLooksUpByStatusOnly() {
        when(repository.findByDeviceIdAndStatus(anyString(), anyInt())).thenReturn(List.of());
        when(repository.insert(any(DeviceSession.class))).thenReturn(1);

        service.issue(command());

        verify(repository).findByDeviceIdAndStatus(DEVICE_ID, DeviceSessionStatus.ACTIVE.getCode());
    }
}
