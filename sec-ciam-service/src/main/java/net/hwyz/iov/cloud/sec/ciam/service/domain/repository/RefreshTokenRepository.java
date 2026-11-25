package net.hwyz.iov.cloud.sec.ciam.service.domain.repository;

import net.hwyz.iov.cloud.sec.ciam.service.domain.model.RefreshToken;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.TokenSearchCriteria;

import java.util.List;
import java.util.Optional;

/**
 * 刷新令牌仓储接口。
 */
public interface RefreshTokenRepository {

    /** 根据业务 ID 查询 */
    Optional<RefreshToken> findByRefreshTokenId(String refreshTokenId);

    /** 插入令牌记录 */
    int insert(RefreshToken entity);

    /** 根据业务 ID 更新 */
    int updateByRefreshTokenId(RefreshToken entity);

    /** 撤销该会话下的所有活跃令牌 */
    int revokeAllBySessionId(String sessionId);

    /** 撤销该用户下的所有活跃令牌 */
    int revokeAllByUserId(String userId);

    /** 根据令牌指纹查询 */
    Optional<RefreshToken> findByTokenFingerprint(String tokenFingerprint);

    /**
     * 条件更新实现单成功者轮换（SEC-CIAM-DSN-CR-003 RD-003-6，§5.2）。
     * <p>
     * 条件：{@code refresh_token_id = ?} AND {@code token_status = ACTIVE} AND {@code row_valid = 1}。
     * 跨实例并发下只有一次更新能成功（affected rows = 1）。
     *
     * @param refreshTokenId 令牌业务唯一标识
     * @param usedTime       使用时间
     * @return 受影响行数（1 表示 CAS 成功）
     */
    int compareAndSetActiveToRotated(String refreshTokenId, java.time.Instant usedTime);

    /** 检索令牌列表（支持条件过滤） */
    List<RefreshToken> search(TokenSearchCriteria criteria);

    /** 根据用户 ID 查询 */
    List<RefreshToken> findByUserId(String userId);

    /** 根据会话 ID 查询 */
    List<RefreshToken> findBySessionId(String sessionId);

    /**
     * 判断该会话是否曾为指定车辆签发过令牌（SEC-CIAM-DSN-CR-007 D007-02 的 VIN 校验）。
     * <p>
     * 车机会话建立时 refresh 与 {@code vehicle_id} 快照同事务写入（CR-006），旋转只改变状态不改车辆，
     * 故按 {@code session_id + vehicle_id + row_valid=1} 的存在性即可判定会话目标车辆，
     * 不因令牌已轮换/撤销/过期而失效。
     *
     * @param sessionId 会话业务唯一标识
     * @param vehicleId 车辆 VIN
     * @return 存在匹配的令牌行则为 true
     */
    boolean existsBySessionIdAndVehicleId(String sessionId, String vehicleId);

    /**
     * 撤销该设备会话下所有活跃令牌（SEC-CIAM-DSN-CR-006 D006-05 撤销联动）。
     *
     * @param deviceSessionId 设备会话业务唯一标识
     * @return 受影响行数
     */
    int revokeAllByDeviceSessionId(String deviceSessionId);

    /**
     * 查询“账号 + 车辆”维度下所有活跃令牌（SEC-CIAM-DSN-CR-006 预留的内部撤销能力）。
     *
     * @param userId    用户业务唯一标识
     * @param vehicleId 车辆 VIN
     * @return 活跃令牌列表
     */
    List<RefreshToken> findActiveByUserIdAndVehicleId(String userId, String vehicleId);
}
