package net.hwyz.iov.cloud.sec.ciam.service.domain.repository;

import net.hwyz.iov.cloud.sec.ciam.service.domain.model.Session;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * 会话表仓储接口。
 */
public interface SessionRepository {

    /** 根据业务 ID 查询 */
    Optional<Session> findBySessionId(String sessionId);

    /** 根据用户 ID 和会话状态查询 */
    List<Session> findByUserIdAndStatus(String userId, int sessionStatus);

    /** 根据设备 ID 查询 */
    List<Session> findByDeviceId(String deviceId);

    /** 根据设备 ID 和会话状态查询 */
    List<Session> findByDeviceIdAndStatus(String deviceId, int sessionStatus);

    /**
     * 根据设备 ID、客户端类型和会话状态查询（SEC-CIAM-DSN-CR-006 D006-04）。
     *
     * @param deviceId   设备标识
     * @param clientType 客户端类型（车机为 IVI）
     * @param status     会话状态
     * @return 会话列表
     */
    List<Session> findByDeviceIdAndClientTypeAndStatus(String deviceId, String clientType, int status);

    /**
     * 根据关联的设备会话与状态查询（SEC-CIAM-DSN-CR-006 D006-05）。
     *
     * @param deviceSessionId 设备会话业务唯一标识
     * @param status          会话状态
     * @return 会话列表
     */
    List<Session> findByDeviceSessionIdAndStatus(String deviceSessionId, int status);

    /**
     * 按绑定关系筛选当前可撤销的会话（SEC-CIAM-DSN-CR-007 D007-02，无锁读）。
     * <p>
     * 条件：{@code binding_relation_id} + {@code user_id} + {@code client_type} +
     * {@code session_status} + {@code row_valid=1}，按主键升序返回。
     * <p>
     * 四元组中的 VIN 不在此条件内：{@code ciam_session} 无 {@code vehicle_id} 列（CR-006 未新增，
     * 本 CR 无 DDL），由调用方按会话已持久化的 refresh 令牌 {@code vehicle_id} 快照校验（§12 实施修订）。
     * 锁定通过 {@link #findBySessionIdsForUpdate} 以主键等值锁完成，避免范围 next-key 锁与状态更新死锁。
     *
     * @param relationId 绑定关系标识
     * @param userId     账号业务唯一标识
     * @param clientType 客户端类型（车机为 IVI）
     * @param status     会话状态（传 ACTIVE）
     * @return 按主键升序的候选会话
     */
    List<Session> findActiveByBindingRelation(String relationId, String userId,
                                              String clientType, int status);

    /**
     * 按会话业务标识集合以主键升序加行锁读取（SEC-CIAM-DSN-CR-007 D007-02）。
     * <p>
     * 使用主键等值锁（{@code session_id IN (...)} + {@code ORDER BY id} + {@code FOR UPDATE}），
     * 固定加锁顺序为稳定主键顺序，避免同设备重签与解绑并发造成死锁。必须在事务中调用；
     * 锁定后需复核会话状态，因等待行锁期间其它事务可能已完成撤销。
     *
     * @param sessionIds 会话业务唯一标识集合
     * @return 按主键升序、已加行锁的会话（含已被其它事务变更的当前状态）
     */
    List<Session> findBySessionIdsForUpdate(Collection<String> sessionIds);

    /** 插入会话记录 */
    int insert(Session entity);

    /**
     * 定向推进会话最近活跃时间（单调，SEC-CIAM-DSN-CR-009 D009-02）。
     *
     * @param sessionId 会话业务唯一标识
     * @param eventTime 事件时刻
     * @return 受影响行数（0 为会话未命中/非活跃或已有更新时刻，后者按幂等处理）
     */
    int touchLastActiveTimeIfLater(String sessionId, java.time.Instant eventTime);

    /**
     * 查询指定账号在该设备上的活跃会话（SEC-CIAM-DSN-CR-009 D009-06 换账号旧凭证收敛，无锁读）。
     *
     * @param userId     用户业务唯一标识
     * @param deviceId   设备业务唯一标识
     * @param clientType 客户端类型（手机为 MOBILE）
     * @param status     会话状态（传 ACTIVE）
     * @return 按主键升序的候选会话
     */
    List<Session> findActiveByUserDeviceAndClientType(String userId, String deviceId,
                                                      String clientType, int status);

    /** 根据业务 ID 更新 */
    int updateBySessionId(Session entity);

    /** 批量失效用户所有有效会话 */
    int invalidateAllByUserId(String userId);
}
