package net.hwyz.iov.cloud.sec.ciam.service.domain.repository;

import net.hwyz.iov.cloud.sec.ciam.service.domain.model.DeviceSession;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * IVI 设备会话表仓储接口（SEC-CIAM-DSN-CR-005 §10.3/§10.4）。
 * <p>
 * 一设备一活跃会话（D005-06）：签发/续期在事务内先按条件更新把旧活跃会话收敛为“已过期/被替换”，
 * 再写入新会话；条件更新影响行数用于识别并发冲突。
 */
public interface DeviceSessionRepository {

    /** 根据业务 ID 查询 */
    Optional<DeviceSession> findBySessionId(String sessionId);

    /** 根据设备 ID 查询状态为指定值的会话（按签发时间倒序） */
    List<DeviceSession> findByDeviceIdAndStatus(String deviceId, int sessionStatus);

    /**
     * 条件更新：把该设备的活跃会话收敛为“已过期/被替换”。
     *
     * @param deviceId 设备标识
     * @param now      当前时刻
     * @param reason   替换原因码
     * @return 受影响行数（0 表示无活跃会话，可忽略）
     */
    int supersedeActiveByDeviceId(String deviceId, Instant now, String reason);

    /**
     * 条件更新：按会话 ID 撤销活跃会话（幂等，已撤销返回 0）。
     *
     * @param sessionId 会话业务唯一标识
     * @param now       当前时刻
     * @param reason    撤销原因码
     * @return 受影响行数
     */
    int revokeActiveBySessionId(String sessionId, Instant now, String reason);

    /**
     * 条件更新：按设备 ID 撤销其全部活跃会话（幂等）。
     *
     * @param deviceId 设备标识
     * @param now      当前时刻
     * @param reason   撤销原因码
     * @return 受影响行数
     */
    int revokeActiveByDeviceId(String deviceId, Instant now, String reason);

    /** 插入设备会话记录 */
    int insert(DeviceSession session);

    /** 统计该设备当前未过期的活跃会话数（用于并发冲突判定与观测） */
    int countActiveByDeviceId(String deviceId, Instant now);
}
