package net.hwyz.iov.cloud.sec.ciam.service.domain.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.hwyz.iov.cloud.framework.common.exception.BusinessException;
import net.hwyz.iov.cloud.framework.common.util.DateTimeUtil;
import net.hwyz.iov.cloud.sec.ciam.service.common.exception.CiamErrorCode;
import net.hwyz.iov.cloud.sec.ciam.service.domain.enums.DeviceSessionStatus;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.DeviceSession;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.DeviceSessionRepository;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 设备会话领域服务（SEC-CIAM-DSN-CR-005 §10.4，D005-05/06/09）。
 * <p>
 * 规则：
 * <ul>
 *   <li>一设备一活跃会话：签发/续期在事务内先把旧活跃会话收敛为“已过期/被替换”，再写入新会话；
 *       生成列唯一索引 {@code uk_active_device} 为并发兜底，冲突返回 701329 并可重试；</li>
 *   <li>无 refresh_token：续期 = 重新执行设备证明后换新会话（本服务不区分“续期”，
 *       传入 {@code renewed=true} 时仅额外记录 {@code lastRenewedAt} 便于审计）；</li>
 *   <li>撤销幂等：已撤销/已过期会话再次撤销视为成功；</li>
 *   <li>只保存签发时 VIN 快照，不做长期映射缓存。</li>
 * </ul>
 * 事务边界由应用层控制（签发与 JWT 签发同事务）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DeviceSessionDomainService {

    /** 旧会话被续期/重新签发替换的原因码 */
    public static final String REASON_SUPERSEDED = "SUPERSEDED";
    /** 撤销原因码长度上限（与 DDL 一致） */
    private static final int REASON_MAX_LENGTH = 64;

    private final DeviceSessionRepository deviceSessionRepository;

    /**
     * 签发设备会话（覆盖该设备既有活跃会话）。
     *
     * @param command 签发命令（字段均来自服务端事实）
     * @return 已持久化的 ACTIVE 设备会话
     * @throws BusinessException DEVICE_SESSION_CONFLICT 并发签发冲突（可重试）
     */
    public DeviceSession issue(DeviceTokenIssueCommand command) {
        Instant now = DateTimeUtil.getNowInstant();
        Instant expireTime = now.plusSeconds(command.getTtlSeconds());

        List<DeviceSession> actives = deviceSessionRepository.findByDeviceIdAndStatus(
                command.getDeviceId(), DeviceSessionStatus.ACTIVE.getCode());
        int superseded = deviceSessionRepository.supersedeActiveByDeviceId(
                command.getDeviceId(), now, REASON_SUPERSEDED);
        boolean renewed = superseded > 0 || !actives.isEmpty();

        DeviceSession session = DeviceSession.builder()
                .sessionId(UUID.randomUUID().toString())
                .deviceId(command.getDeviceId())
                .devicePrincipal(command.getDevicePrincipal())
                .clientId(command.getClientId())
                .clientType(command.getClientType())
                .scope(command.getScope())
                .vehicleId(command.getVehicleId())
                .sessionStatus(DeviceSessionStatus.ACTIVE.getCode())
                .proofType(command.getProofType())
                .proofDigest(command.getProofDigest())
                .issuedAt(now)
                .lastRenewedAt(renewed ? now : null)
                .expireTime(expireTime)
                .description(renewed ? "Device identity token renewed" : "Device identity token issued")
                .createBy(command.getClientId())
                .createTime(now)
                .modifyTime(now)
                .rowVersion(1)
                .rowValid(1)
                .build();

        try {
            deviceSessionRepository.insert(session);
        } catch (DuplicateKeyException e) {
            // uk_active_device 并发兜底：另一并发签发已写入活跃会话
            log.warn("[device-session] 并发签发冲突 clientId={} deviceId={}",
                    command.getClientId(), mask(command.getDeviceId()));
            throw new BusinessException(CiamErrorCode.DEVICE_SESSION_CONFLICT);
        }

        log.info("[device-session] 设备会话签发成功 sessionId={} clientId={} deviceId={} renewed={}",
                session.getSessionId(), command.getClientId(), mask(command.getDeviceId()), renewed);
        return session;
    }

    /**
     * 撤销设备会话（幂等）。
     * <p>
     * 按 {@code sessionId} 或 {@code deviceId} 撤销其活跃会话；两者均空视为参数错误。
     * 已撤销/已过期会话再次撤销视为成功，不报错。
     *
     * @param deviceId  设备标识（与 sessionId 二选一）
     * @param sessionId 会话业务唯一标识（与 deviceId 二选一）
     * @param reason    撤销原因码（可空，超长按 64 截断）
     * @return 实际撤销的会话数（0 表示本就没有活跃会话，仍视为成功）
     * @throws BusinessException INVALID_PARAM 两参数均为空
     */
    public int revoke(String deviceId, String sessionId, String reason) {
        boolean hasDevice = deviceId != null && !deviceId.isBlank();
        boolean hasSession = sessionId != null && !sessionId.isBlank();
        if (!hasDevice && !hasSession) {
            throw new BusinessException(CiamErrorCode.INVALID_PARAM, "device_id 与 session_id 至少提供一个");
        }

        Instant now = DateTimeUtil.getNowInstant();
        String sanitizedReason = sanitizeReason(reason);
        int affected = hasSession
                ? deviceSessionRepository.revokeActiveBySessionId(sessionId.trim(), now, sanitizedReason)
                : deviceSessionRepository.revokeActiveByDeviceId(deviceId.trim(), now, sanitizedReason);

        log.info("[device-session] 设备会话撤销 sessionId={} deviceId={} reason={} affected={}",
                hasSession ? sessionId : null, hasDevice ? mask(deviceId) : null, sanitizedReason, affected);
        return affected;
    }

    /**
     * 收集撤销前该设备/会话下的活跃设备会话标识（SEC-CIAM-DSN-CR-006 D006-05）。
     * <p>
     * 设备会话撤销会联动失效关联的车机用户会话与 refresh，因此需在收敛状态前取到
     * 被撤销的会话标识；只读，不修改状态。
     *
     * @param deviceId  设备标识（与 sessionId 二选一）
     * @param sessionId 会话业务唯一标识（与 deviceId 二选一）
     * @return 活跃设备会话标识列表
     */
    public List<String> collectActiveSessionIds(String deviceId, String sessionId) {
        if (sessionId != null && !sessionId.isBlank()) {
            return deviceSessionRepository.findBySessionId(sessionId.trim())
                    .filter(session -> session.getSessionStatus() != null
                            && session.getSessionStatus() == DeviceSessionStatus.ACTIVE.getCode())
                    .map(session -> List.of(session.getSessionId()))
                    .orElseGet(List::of);
        }
        if (deviceId == null || deviceId.isBlank()) {
            return List.of();
        }
        return deviceSessionRepository.findByDeviceIdAndStatus(
                        deviceId.trim(), DeviceSessionStatus.ACTIVE.getCode())
                .stream().map(DeviceSession::getSessionId).toList();
    }

    private static String sanitizeReason(String reason) {        if (reason == null || reason.isBlank()) {
            return "REVOKED";
        }
        String trimmed = reason.trim();
        return trimmed.length() > REASON_MAX_LENGTH ? trimmed.substring(0, REASON_MAX_LENGTH) : trimmed;
    }

    private static String mask(String deviceId) {
        if (deviceId == null || deviceId.length() <= 8) {
            return "****";
        }
        return deviceId.substring(0, 4) + "****" + deviceId.substring(deviceId.length() - 4);
    }
}
