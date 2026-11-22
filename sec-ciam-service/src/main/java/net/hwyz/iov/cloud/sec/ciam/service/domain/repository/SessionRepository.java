package net.hwyz.iov.cloud.sec.ciam.service.domain.repository;

import net.hwyz.iov.cloud.sec.ciam.service.domain.model.Session;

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

    /** 插入会话记录 */
    int insert(Session entity);

    /** 根据业务 ID 更新 */
    int updateBySessionId(Session entity);

    /** 批量失效用户所有有效会话 */
    int invalidateAllByUserId(String userId);
}
