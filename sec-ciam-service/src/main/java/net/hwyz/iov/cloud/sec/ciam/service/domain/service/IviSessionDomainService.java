package net.hwyz.iov.cloud.sec.ciam.service.domain.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.hwyz.iov.cloud.framework.common.util.DateTimeUtil;
import net.hwyz.iov.cloud.sec.ciam.service.domain.enums.SessionStatus;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.RefreshToken;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.Session;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.RefreshTokenRepository;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.SessionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * 车机用户会话领域服务（SEC-CIAM-DSN-CR-006 D006-04/D006-05）。
 * <p>
 * 与手机登录会话共用 {@code ciam_session}，但语义独立：
 * <ul>
 *   <li>会话记录 {@code client_type=IVI}、设备令牌的 {@code device_id}、
 *       关联的 {@code device_session_id} 与 {@code binding_relation_id}（票据事实快照）；</li>
 *   <li>同一设备重复换票（票据重签）时关闭该设备既有 IVI 会话并撤销其 refresh，
 *       不影响其它设备会话（D006-04）；</li>
 *   <li>设备会话撤销时按 {@code device_session_id} 失效关联用户会话与 refresh（D006-05）；</li>
 *   <li>“按 {accountId, vehicleId} 撤销车机会话”仅作为内部预留能力，不对外暴露端点。</li>
 * </ul>
 * 事务边界由应用层控制；唯一例外是“疑似凭据泄露即时撤销”使用 REQUIRES_NEW，
 * 保证拒绝响应前撤销结果已提交。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class IviSessionDomainService {

    /** 同设备重签时旧会话的下线原因 */
    public static final String REASON_SUPERSEDED = "IVI_REISSUED";
    /** 设备会话撤销联动原因 */
    public static final String REASON_DEVICE_SESSION_REVOKED = "DEVICE_SESSION_REVOKED";
    /** 设备绑定不一致导致令牌族撤销原因 */
    public static final String REASON_DEVICE_BINDING_VIOLATION = "DEVICE_BINDING_VIOLATION";
    /** 绑定关系解除（TSP 关系 RELEASED）撤销原因（SEC-CIAM-DSN-CR-007） */
    public static final String REASON_BINDING_RELATION_RELEASED = "BINDING_RELATION_RELEASED";

    private final SessionRepository sessionRepository;
    private final RefreshTokenRepository refreshTokenRepository;

    /**
     * 建立车机用户会话（先关闭同设备既有 IVI 会话）。
     *
     * @param command 会话建立命令（字段均来自服务端事实）
     * @return 已持久化的 ACTIVE 会话
     */
    public Session openIviSession(IviUserSessionCommand command) {
        Instant now = DateTimeUtil.getNowInstant();
        closeActiveDeviceSessions(command.getDeviceId(), command.getClientType(), now);

        Session session = Session.builder()
                .sessionId(UUID.randomUUID().toString())
                .userId(command.getUserId())
                .deviceId(command.getDeviceId())
                .clientId(command.getClientId())
                .clientType(command.getClientType())
                .deviceSessionId(command.getDeviceSessionId())
                .bindingRelationId(command.getBindingRelationId())
                .scope(command.getScope())
                .riskLevel(0)
                .sessionStatus(SessionStatus.ACTIVE.getCode())
                .loginTime(now)
                .lastActiveTime(now)
                .expireTime(command.getExpireTime())
                .modifyTime(now)
                .description("IVI binding-ticket login")
                .build();
        sessionRepository.insert(session);
        log.info("[binding-ticket] 建立车机会话 sessionId={} clientId={} deviceId={} deviceSessionId={}",
                session.getSessionId(), command.getClientId(), mask(command.getDeviceId()),
                command.getDeviceSessionId());
        return session;
    }

    /**
     * 按绑定关系撤销车机用户会话及其 refresh（SEC-CIAM-DSN-CR-007 D007-02/D007-03）。
     * <p>
     * 范围固定：{@code binding_relation_id} + {@code user_id} + {@code client_type=IVI} + 当前可撤销状态，
     * 并按会话已持久化的 refresh {@code vehicle_id} 快照校验 VIN，避免误撤同账号其它车辆。
     * 两步锁定：先无锁筛选候选并校验车辆，再按主键升序以等值锁 {@code FOR UPDATE} 固定加锁顺序，
     * 避免范围 next-key 锁与状态更新索引变更的并发死锁；锁定后复核会话仍为 ACTIVE。
     * 逐会话置 INVALID 并撤销其 refresh/令牌族；不更新 {@code ciam_device_session}，
     * 不触碰手机会话与其它 relationId。
     * <p>
     * 必须在调用方事务内执行（本方法不声明事务，也不使用 {@code REQUIRES_NEW}），
     * 以保证会话、refresh 与审计的原子回滚。重复调用幂等：已撤销会话不再命中或复核时被跳过，返回 0。
     *
     * @param relationId 绑定关系标识
     * @param userId     账号业务唯一标识
     * @param vehicleId  车辆 VIN
     * @param clientType 客户端类型（车机为 IVI）
     * @param reason     原因码（仅用于日志）
     * @return 本次实际迁移（ACTIVE→INVALID）的会话数
     */
    public int invalidateByBindingRelation(String relationId, String userId, String vehicleId,
                                           String clientType, String reason) {
        if (isBlank(relationId) || isBlank(userId) || isBlank(vehicleId) || isBlank(clientType)) {
            return 0;
        }
        String vin = vehicleId.trim();
        List<Session> candidates = sessionRepository.findActiveByBindingRelation(
                relationId.trim(), userId.trim(), clientType.trim(), SessionStatus.ACTIVE.getCode());

        // 四元组中的 VIN 由会话已持久化的 refresh vehicle_id 快照校验（ciam_session 无该列，本 CR 无 DDL）
        List<String> matchedSessionIds = new ArrayList<>();
        int skipped = 0;
        for (Session session : candidates) {
            if (refreshTokenRepository.existsBySessionIdAndVehicleId(session.getSessionId(), vin)) {
                matchedSessionIds.add(session.getSessionId());
            } else {
                skipped++;
                log.warn("[binding-revoke] 会话车辆关联不匹配，跳过 relationId={} sessionId={}",
                        mask(relationId), session.getSessionId());
            }
        }

        Instant now = DateTimeUtil.getNowInstant();
        int invalidated = 0;
        if (!matchedSessionIds.isEmpty()) {
            // 按主键升序加锁后复核：等待锁期间其它事务可能已完成撤销（幂等/并发安全）
            for (Session session : sessionRepository.findBySessionIdsForUpdate(matchedSessionIds)) {
                if (session.getSessionStatus() == null
                        || session.getSessionStatus() != SessionStatus.ACTIVE.getCode()) {
                    continue;
                }
                if (invalidateSession(session, now) > 0) {
                    invalidated++;
                }
            }
        }
        log.info("[binding-revoke] 关系解除撤销 relationId={} userId={} vehicleId={} candidates={} revoked={} skipped={} reason={}",
                mask(relationId), mask(userId), mask(vin), candidates.size(), invalidated, skipped,
                reason == null ? REASON_BINDING_RELATION_RELEASED : reason);
        return invalidated;
    }

    /**
     * 按设备会话失效关联的车机用户会话并撤销其 refresh（D006-05）。
     *
     * @param deviceSessionId 设备会话业务唯一标识
     * @param reason          失效原因码
     * @return 实际失效的会话数
     */
    public int invalidateByDeviceSessionId(String deviceSessionId, String reason) {
        if (deviceSessionId == null || deviceSessionId.isBlank()) {
            return 0;
        }
        Instant now = DateTimeUtil.getNowInstant();
        List<Session> actives = sessionRepository.findByDeviceSessionIdAndStatus(
                deviceSessionId.trim(), SessionStatus.ACTIVE.getCode());
        for (Session session : actives) {
            invalidateSession(session, now);
        }
        // 兜底：即使会话行关联缺失，也撤销该设备会话名下的活跃 refresh
        int revokedTokens = refreshTokenRepository.revokeAllByDeviceSessionId(deviceSessionId.trim());
        if (!actives.isEmpty() || revokedTokens > 0) {
            log.info("[binding-ticket] 设备会话撤销联动 deviceSessionId={} sessions={} tokens={} reason={}",
                    deviceSessionId, actives.size(), revokedTokens, reason);
        }
        return actives.size();
    }

    /**
     * 按 {accountId, vehicleId} 失效车机会话与 refresh（D006-05 预留的内部能力）。
     * <p>
     * 权威事件来源（TSP 关系释放 / VMD 事件 / 主动撤销接口）确认后再接线，当前不暴露端点。
     *
     * @param userId    账号业务唯一标识
     * @param vehicleId 车辆 VIN
     * @return 实际失效的会话数
     */
    public int invalidateByAccountAndVehicle(String userId, String vehicleId) {
        if (userId == null || userId.isBlank() || vehicleId == null || vehicleId.isBlank()) {
            return 0;
        }
        Instant now = DateTimeUtil.getNowInstant();
        List<RefreshToken> actives = refreshTokenRepository.findActiveByUserIdAndVehicleId(
                userId.trim(), vehicleId.trim());
        Set<String> sessionIds = new LinkedHashSet<>();
        Set<String> deviceSessionIds = new LinkedHashSet<>();
        for (RefreshToken token : actives) {
            if (token.getSessionId() != null) {
                sessionIds.add(token.getSessionId());
            }
            if (token.getDeviceSessionId() != null) {
                deviceSessionIds.add(token.getDeviceSessionId());
            }
        }

        int invalidated = 0;
        for (String sessionId : sessionIds) {
            Session session = sessionRepository.findBySessionId(sessionId).orElse(null);
            if (session != null && session.getSessionStatus() != null
                    && session.getSessionStatus() == SessionStatus.ACTIVE.getCode()) {
                invalidateSession(session, now);
                invalidated++;
            } else {
                refreshTokenRepository.revokeAllBySessionId(sessionId);
            }
        }
        for (String deviceSessionId : deviceSessionIds) {
            refreshTokenRepository.revokeAllByDeviceSessionId(deviceSessionId);
        }
        log.info("[binding-ticket] 账号-车辆维度会话失效 userId={} vehicleId={} sessions={}",
                mask(userId), mask(vehicleId), invalidated);
        return invalidated;
    }

    /**
     * 设备绑定不一致时即时撤销令牌族（独立事务提交，随后由调用方拒绝请求）。
     * <p>
     * 使用 {@code REQUIRES_NEW}：外层续期事务随后抛出业务异常回滚，撤销结果不随之回滚。
     *
     * @param token 触发不一致的 refresh token
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public void revokeCompromisedFamily(RefreshToken token) {
        Instant now = DateTimeUtil.getNowInstant();
        String sessionId = token.getSessionId();
        if (sessionId != null && !sessionId.isBlank()) {
            Session session = sessionRepository.findBySessionId(sessionId).orElse(null);
            if (session != null && session.getSessionStatus() != null
                    && session.getSessionStatus() == SessionStatus.ACTIVE.getCode()) {
                invalidateSession(session, now);
            } else {
                refreshTokenRepository.revokeAllBySessionId(sessionId);
            }
        }
        String deviceSessionId = token.getDeviceSessionId();
        if (deviceSessionId != null && !deviceSessionId.isBlank()) {
            refreshTokenRepository.revokeAllByDeviceSessionId(deviceSessionId);
            for (Session session : sessionRepository.findByDeviceSessionIdAndStatus(
                    deviceSessionId, SessionStatus.ACTIVE.getCode())) {
                invalidateSession(session, now);
            }
        }
        log.warn("[binding-ticket] 设备绑定不一致，已撤销令牌族 refreshTokenId={} sessionId={}",
                token.getRefreshTokenId(), sessionId);
    }

    private void closeActiveDeviceSessions(String deviceId, String clientType, Instant now) {
        if (deviceId == null || deviceId.isBlank() || clientType == null || clientType.isBlank()) {
            return;
        }
        List<Session> actives = sessionRepository.findByDeviceIdAndClientTypeAndStatus(
                deviceId, clientType, SessionStatus.ACTIVE.getCode());
        for (Session session : actives) {
            session.setSessionStatus(SessionStatus.KICKED.getCode());
            session.setLogoutTime(now);
            session.setModifyTime(now);
            sessionRepository.updateBySessionId(session);
            refreshTokenRepository.revokeAllBySessionId(session.getSessionId());
        }
        if (!actives.isEmpty()) {
            log.info("[binding-ticket] 同设备重签关闭旧车机会话 deviceId={} closed={} reason={}",
                    mask(deviceId), actives.size(), REASON_SUPERSEDED);
        }
    }

    private int invalidateSession(Session session, Instant now) {
        session.setSessionStatus(SessionStatus.INVALID.getCode());
        session.setLogoutTime(now);
        session.setModifyTime(now);
        int affected = sessionRepository.updateBySessionId(session);
        refreshTokenRepository.revokeAllBySessionId(session.getSessionId());
        return affected;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static String mask(String value) {
        if (value == null || value.length() <= 8) {
            return "****";
        }
        return value.substring(0, 4) + "****" + value.substring(value.length() - 4);
    }
}
