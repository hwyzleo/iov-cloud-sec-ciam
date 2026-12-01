package net.hwyz.iov.cloud.sec.ciam.service.infrastructure.persistence.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import lombok.RequiredArgsConstructor;
import net.hwyz.iov.cloud.framework.common.util.DateTimeUtil;
import net.hwyz.iov.cloud.sec.ciam.service.domain.enums.SessionStatus;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.Session;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.SessionRepository;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.persistence.converter.SessionPoConverter;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.persistence.mapper.CiamSessionMapper;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.persistence.po.SessionPo;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

@Repository
@RequiredArgsConstructor
public class SessionRepositoryImpl implements SessionRepository {

    private final CiamSessionMapper mapper;
    private final SessionPoConverter converter;

    @Override
    public Optional<Session> findBySessionId(String sessionId) {
        return Optional.ofNullable(mapper.selectOne(
                new LambdaQueryWrapper<SessionPo>()
                        .eq(SessionPo::getSessionId, sessionId))).map(converter::toDomain);
    }

    @Override
    public List<Session> findByUserIdAndStatus(String userId, int sessionStatus) {
        return mapper.selectList(
                new LambdaQueryWrapper<SessionPo>()
                        .eq(SessionPo::getUserId, userId)
                        .eq(SessionPo::getSessionStatus, sessionStatus)
                        .eq(SessionPo::getRowValid, 1))
                .stream().map(converter::toDomain).collect(Collectors.toList());
    }

    @Override
    public List<Session> findByDeviceId(String deviceId) {
        return mapper.selectList(
                new LambdaQueryWrapper<SessionPo>()
                        .eq(SessionPo::getDeviceId, deviceId)
                        .eq(SessionPo::getRowValid, 1))
                .stream().map(converter::toDomain).collect(Collectors.toList());
    }

    @Override
    public List<Session> findByDeviceIdAndStatus(String deviceId, int sessionStatus) {
        return mapper.selectList(
                new LambdaQueryWrapper<SessionPo>()
                        .eq(SessionPo::getDeviceId, deviceId)
                        .eq(SessionPo::getSessionStatus, sessionStatus)
                        .eq(SessionPo::getRowValid, 1))
                .stream().map(converter::toDomain).collect(Collectors.toList());
    }

    @Override
    public List<Session> findByDeviceIdAndClientTypeAndStatus(String deviceId, String clientType, int status) {
        return mapper.selectList(
                new LambdaQueryWrapper<SessionPo>()
                        .eq(SessionPo::getDeviceId, deviceId)
                        .eq(SessionPo::getClientType, clientType)
                        .eq(SessionPo::getSessionStatus, status)
                        .eq(SessionPo::getRowValid, 1))
                .stream().map(converter::toDomain).collect(Collectors.toList());
    }

    @Override
    public List<Session> findByDeviceSessionIdAndStatus(String deviceSessionId, int status) {
        return mapper.selectList(
                new LambdaQueryWrapper<SessionPo>()
                        .eq(SessionPo::getDeviceSessionId, deviceSessionId)
                        .eq(SessionPo::getSessionStatus, status)
                        .eq(SessionPo::getRowValid, 1))
                .stream().map(converter::toDomain).collect(Collectors.toList());
    }

    @Override
    public List<Session> findActiveByBindingRelation(String relationId, String userId,
                                                     String clientType, int status) {
        // D007-02：按关系/账号/终端类型筛选候选（无锁），VIN 由 refresh vehicle_id 快照校验
        return mapper.selectList(
                new LambdaQueryWrapper<SessionPo>()
                        .eq(SessionPo::getBindingRelationId, relationId)
                        .eq(SessionPo::getUserId, userId)
                        .eq(SessionPo::getClientType, clientType)
                        .eq(SessionPo::getSessionStatus, status)
                        .eq(SessionPo::getRowValid, 1)
                        .orderByAsc(SessionPo::getId))
                .stream().map(converter::toDomain).collect(Collectors.toList());
    }

    @Override
    public List<Session> findBySessionIdsForUpdate(Collection<String> sessionIds) {
        if (sessionIds == null || sessionIds.isEmpty()) {
            return List.of();
        }
        // D007-02：主键等值锁 + 稳定主键顺序（避开范围 next-key 锁与状态更新索引变更的死锁）
        return mapper.selectList(
                new LambdaQueryWrapper<SessionPo>()
                        .in(SessionPo::getSessionId, sessionIds)
                        .orderByAsc(SessionPo::getId)
                        .last("FOR UPDATE"))
                .stream().map(converter::toDomain).collect(Collectors.toList());
    }

    @Override
    public int insert(Session entity) {
        return mapper.insert(converter.toPo(entity));
    }

    @Override
    public int touchLastActiveTimeIfLater(String sessionId, java.time.Instant eventTime) {
        return mapper.touchLastActiveIfLater(sessionId, eventTime);
    }

    @Override
    public List<Session> findActiveByUserDeviceAndClientType(String userId, String deviceId,
                                                            String clientType, int status) {
        // D009-06：固定条件（旧 userId + deviceId + MOBILE + ACTIVE + row_valid），候选无锁读
        return mapper.selectList(new LambdaQueryWrapper<SessionPo>()
                .eq(SessionPo::getUserId, userId)
                .eq(SessionPo::getDeviceId, deviceId)
                .eq(SessionPo::getClientType, clientType)
                .eq(SessionPo::getSessionStatus, status)
                .eq(SessionPo::getRowValid, 1)
                .orderByAsc(SessionPo::getId))
                .stream().map(converter::toDomain).collect(Collectors.toList());
    }

    @Override
    public int updateBySessionId(Session entity) {
        return mapper.update(converter.toPo(entity),
                new LambdaUpdateWrapper<SessionPo>()
                        .eq(SessionPo::getSessionId, entity.getSessionId()));
    }

    @Override
    public int invalidateAllByUserId(String userId) {
        SessionPo update = new SessionPo();
        update.setSessionStatus(SessionStatus.INVALID.getCode());
        update.setLogoutTime(DateTimeUtil.getNowInstant());
        return mapper.update(update,
                new LambdaUpdateWrapper<SessionPo>()
                        .eq(SessionPo::getUserId, userId)
                        .eq(SessionPo::getSessionStatus, SessionStatus.ACTIVE.getCode()));
    }
}
