package net.hwyz.iov.cloud.sec.ciam.service.domain.repository;

import net.hwyz.iov.cloud.sec.ciam.service.domain.model.Device;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.DevicePushEndpoint;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.DeviceSearchCriteria;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * 设备表仓储接口。
 */
public interface DeviceRepository {

    /** 根据业务 ID 查询 */
    Optional<Device> findByDeviceId(String deviceId);

    /** 根据用户 ID 和设备状态查询 */
    List<Device> findByUserIdAndStatus(String userId, int deviceStatus);

    /** 根据用户 ID 查询 */
    List<Device> findByUserId(String userId);

    /** 检索设备列表（支持条件过滤） */
    List<Device> search(DeviceSearchCriteria criteria);

    /** 根据设备指纹查询 */
    Optional<Device> findByDeviceFingerprint(String deviceFingerprint);

    /** 插入设备记录 */
    int insert(Device device);

    /** 根据业务 ID 更新 */
    int updateByDeviceId(Device device);

    // ---- 设备最近活跃与当前归属（SEC-CIAM-DSN-CR-009 D009-02/D009-05/D009-06）----
    // 活跃时间与归属均按 deviceId 定向写入，不使用包含全部列的旧对象快照覆盖 CR-008 推送列。

    /**
     * 根据业务 ID 加行锁读取设备（登录归属决策用，必须在事务内调用）。
     *
     * @param deviceId 设备业务唯一标识
     * @return 加锁后的设备（不存在或逻辑无效时为空）
     */
    Optional<Device> findByDeviceIdForUpdate(String deviceId);

    /**
     * 已存在设备同归属登录：定向更新 {@code last_login_time} 与单调推进的 {@code last_seen_time}。
     *
     * @param deviceId   设备业务唯一标识
     * @param eventTime  本次登录事件时刻
     * @param appVersion 应用版本（可空，空则保留原值）
     * @param language   语言（可空，空则保留原值）
     * @return 受影响行数（0 表示设备不存在或逻辑无效）
     */
    int recordLoginFact(String deviceId, Instant eventTime, String appVersion, String language);

    /**
     * 跨账号当前归属转移：定向更新 {@code user_id} 与登录/活跃事实。
     *
     * @param deviceId       设备业务唯一标识
     * @param expectedUserId 转移前归属（并发守卫）
     * @param newUserId      当前登录账号
     * @param eventTime      本次登录事件时刻
     * @param appVersion     应用版本（可空）
     * @param language       语言（可空）
     * @return 受影响行数（1 表示转移成功；0 表示设备不存在或归属已被并发修改）
     */
    int transferOwnershipAndRecordLogin(String deviceId, String expectedUserId, String newUserId,
                                        Instant eventTime, String appVersion, String language);

    /**
     * 定向推进设备最近活跃时间（单调：仅当为空或早于事件时刻时写入）。
     *
     * @param deviceId  设备业务唯一标识
     * @param eventTime 事件时刻
     * @return 受影响行数（0 为设备未命中或已有更新时刻，后者按幂等处理）
     */
    int touchLastSeenTime(String deviceId, Instant eventTime);

    // ---- 设备推送端点（SEC-CIAM-DSN-CR-008 D008-02）----
    // 推送字段一律通过以下专用方法读写：既有 updateByDeviceId / recordDevice 不承载这些字段，
    // 避免登录更新把 APP 刚上报的 token 覆盖为 null。

    /** 按设备业务 ID 查询推送端点（含密文，调用方自行解密） */
    Optional<DevicePushEndpoint> findPushEndpointByDeviceId(String deviceId);

    /**
     * 查询账号全部“可推送”目标：MOBILE、device_status=1、逻辑有效、token 非空。
     *
     * @param userId 用户业务唯一标识
     */
    List<DevicePushEndpoint> findPushTargetsByUserId(String userId);

    /**
     * 查询账号全部设备推送状态（不过滤 device_status / token，用于 MPT 只读排查）。
     *
     * @param userId 用户业务唯一标识
     */
    List<DevicePushEndpoint> findPushEndpointsByUserId(String userId);

    /**
     * 查询指定设备的推送状态（按 deviceId 限定，用于设备维度只读排查）。
     * <p>
     * 设备表 `uk_device_id` 唯一且一行仅一个当前归属账号（SEC-CIAM-DSN-CR-009 方案 B），
     * 因此当前最多返回一条；保留 List 形状以兼容后续多账号模型演进。
     *
     * @param deviceId 设备业务唯一标识
     * @return 该设备的推送状态视图列表（不存在返回空列表）
     */
    List<DevicePushEndpoint> findPushEndpointsByDeviceId(String deviceId);

    /**
     * 定向更新推送端点四列（上报成功路径）。
     *
     * @return 受影响行数（0 表示设备不存在或逻辑无效）
     */
    int updatePushEndpoint(String deviceId, String pushTokenCipher, String pushChannel,
                           String pushAppId, Instant pushUpdatedTime);

    /**
     * 上报为显式空 token 时的定向清除：清空 token/channel/appId，保留并更新最后上报时间。
     *
     * @return 受影响行数（0 表示设备不存在或逻辑无效）
     */
    int clearPushEndpointOnReport(String deviceId, Instant pushUpdatedTime);

    /**
     * 通道失效回写：仅当当前密文与期望密文一致时清空 token/channel/appId，保留最后上报时间。
     *
     * @return 受影响行数（0 表示设备不存在、已清空或 token 已被新上报覆盖）
     */
    int clearPushEndpointIfTokenMatches(String deviceId, String expectedPushTokenCipher);

    /**
     * 账号生命周期清理：清空该用户全部设备的四列（含最后上报时间），保留设备行与审计。
     *
     * @return 受影响行数
     */
    int clearPushEndpointsByUserId(String userId);
}
