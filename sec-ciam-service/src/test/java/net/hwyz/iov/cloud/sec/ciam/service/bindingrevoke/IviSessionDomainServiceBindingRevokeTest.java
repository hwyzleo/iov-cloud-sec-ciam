package net.hwyz.iov.cloud.sec.ciam.service.bindingrevoke;

import net.hwyz.iov.cloud.sec.ciam.service.domain.enums.SessionStatus;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.Session;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.RefreshTokenRepository;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.SessionRepository;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.IviSessionDomainService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 绑定关系解除撤销领域规则测试（SEC-CIAM-DSN-CR-007 AC007-02/03/05/06）。
 * <p>
 * 覆盖精确范围（relationId + accountId + VIN + IVI）、VIN 快照校验、主键顺序锁定后的状态复核、
 * 逐会话 refresh 撤销、不匹配不误撤、重复调用幂等。
 */
class IviSessionDomainServiceBindingRevokeTest {

    private static final String RELATION_ID = "REL-0001";
    private static final String ACCOUNT_ID = "ACC-0001";
    private static final String VIN = "LSVAA1234567890AB";

    private SessionRepository sessionRepository;
    private RefreshTokenRepository refreshTokenRepository;
    private IviSessionDomainService domainService;

    @BeforeEach
    void setUp() {
        sessionRepository = mock(SessionRepository.class);
        refreshTokenRepository = mock(RefreshTokenRepository.class);
        domainService = new IviSessionDomainService(sessionRepository, refreshTokenRepository);
    }

    private static Session session(String sessionId, int status) {
        return Session.builder()
                .sessionId(sessionId)
                .userId(ACCOUNT_ID)
                .clientType("IVI")
                .bindingRelationId(RELATION_ID)
                .sessionStatus(status)
                .expireTime(Instant.now().plusSeconds(3600))
                .build();
    }

    private void givenCandidates(Session... sessions) {
        when(sessionRepository.findActiveByBindingRelation(
                RELATION_ID, ACCOUNT_ID, "IVI", SessionStatus.ACTIVE.getCode()))
                .thenReturn(List.of(sessions));
    }

    @Test
    @DisplayName("AC007-02：精确匹配会话置 INVALID 并逐会话撤销 refresh")
    void revokesMatchedSessionsAndRefresh() {
        givenCandidates(session("S-1", SessionStatus.ACTIVE.getCode()),
                session("S-2", SessionStatus.ACTIVE.getCode()));
        when(refreshTokenRepository.existsBySessionIdAndVehicleId(anyString(), anyString())).thenReturn(true);
        when(sessionRepository.findBySessionIdsForUpdate(anyList()))
                .thenReturn(List.of(session("S-1", SessionStatus.ACTIVE.getCode()),
                        session("S-2", SessionStatus.ACTIVE.getCode())));
        when(sessionRepository.updateBySessionId(any())).thenReturn(1);

        int revoked = domainService.invalidateByBindingRelation(RELATION_ID, ACCOUNT_ID, VIN, "IVI", "TEST");

        assertEquals(2, revoked);
        verify(sessionRepository).findBySessionIdsForUpdate(List.of("S-1", "S-2"));
        verify(sessionRepository, times(2)).updateBySessionId(any(Session.class));
        verify(refreshTokenRepository).revokeAllBySessionId("S-1");
        verify(refreshTokenRepository).revokeAllBySessionId("S-2");
        // 不联动设备会话（AC007-03）
        verify(refreshTokenRepository, never()).revokeAllByDeviceSessionId(anyString());
    }

    @Test
    @DisplayName("AC007-03：会话车辆关联与请求 VIN 不匹配时跳过，不误撤")
    void skipsSessionsWithOtherVehicle() {
        givenCandidates(session("S-1", SessionStatus.ACTIVE.getCode()));
        when(refreshTokenRepository.existsBySessionIdAndVehicleId("S-1", VIN)).thenReturn(false);

        int revoked = domainService.invalidateByBindingRelation(RELATION_ID, ACCOUNT_ID, VIN, "IVI", "TEST");

        assertEquals(0, revoked);
        verify(sessionRepository, never()).findBySessionIdsForUpdate(anyList());
        verify(sessionRepository, never()).updateBySessionId(any());
        verify(refreshTokenRepository, never()).revokeAllBySessionId(anyString());
    }

    @Test
    @DisplayName("AC007-05：锁定后复核，等待锁期间已被其它事务撤销的会话不重复迁移")
    void skipsSessionAlreadyRevokedWhileWaitingLock() {
        givenCandidates(session("S-1", SessionStatus.ACTIVE.getCode()));
        when(refreshTokenRepository.existsBySessionIdAndVehicleId(anyString(), anyString())).thenReturn(true);
        when(sessionRepository.findBySessionIdsForUpdate(anyList()))
                .thenReturn(List.of(session("S-1", SessionStatus.INVALID.getCode())));

        int revoked = domainService.invalidateByBindingRelation(RELATION_ID, ACCOUNT_ID, VIN, "IVI", "TEST");

        assertEquals(0, revoked);
        verify(sessionRepository, never()).updateBySessionId(any());
        verify(refreshTokenRepository, never()).revokeAllBySessionId(anyString());
    }

    @Test
    @DisplayName("AC007-06：已无匹配活动会话（重复调用/零匹配）返回 0，不产生更新")
    void idempotentWhenNoActiveSession() {
        givenCandidates();

        int revoked = domainService.invalidateByBindingRelation(RELATION_ID, ACCOUNT_ID, VIN, "IVI", "TEST");

        assertEquals(0, revoked);
        verify(sessionRepository, never()).findBySessionIdsForUpdate(anyList());
        verify(sessionRepository, never()).updateBySessionId(any());
        verify(refreshTokenRepository, never()).revokeAllBySessionId(anyString());
    }

    @Test
    @DisplayName("四元组任一为空时不查询、不撤销")
    void blankInputsDoNothing() {
        assertEquals(0, domainService.invalidateByBindingRelation(null, ACCOUNT_ID, VIN, "IVI", "TEST"));
        assertEquals(0, domainService.invalidateByBindingRelation(RELATION_ID, " ", VIN, "IVI", "TEST"));
        assertEquals(0, domainService.invalidateByBindingRelation(RELATION_ID, ACCOUNT_ID, "", "IVI", "TEST"));
        assertEquals(0, domainService.invalidateByBindingRelation(RELATION_ID, ACCOUNT_ID, VIN, null, "TEST"));
        verifyNoInteractions(sessionRepository, refreshTokenRepository);
    }
}
