package net.hwyz.iov.cloud.sec.ciam.service.infrastructure.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.persistence.po.DevicePo;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;

/**
 * 设备表 Mapper。
 * <p>
 * 除 MyBatis-Plus 基础能力外，SEC-CIAM-DSN-CR-009 D009-02 要求的“按 deviceId 定向写入活跃事实”
 * 以显式 SQL 实现：不使用包含全部列的旧对象快照覆盖 CR-008 推送列，
 * 并对 {@code last_seen_time} 施加单调保护（较旧事件不得覆盖较新值）。
 */
@Mapper
public interface CiamDeviceMapper extends BaseMapper<DevicePo> {

    /**
     * 已存在设备同归属登录：定向更新登录事实与最近活跃时间。
     * <p>
     * {@code last_seen_time} 采用单调保护；{@code app_version}/{@code language} 为空时保留原值，
     * 不触碰推送端点列。
     *
     * @param deviceId   设备业务唯一标识
     * @param eventTime  本次登录事件时刻
     * @param appVersion 应用版本（可空）
     * @param language   语言（可空）
     * @return 受影响行数（0 表示设备不存在或逻辑无效）
     */
    @Update("UPDATE ciam_device SET "
            + "last_login_time = #{eventTime}, "
            + "last_seen_time = CASE WHEN last_seen_time IS NULL OR last_seen_time < #{eventTime} "
            + "THEN #{eventTime} ELSE last_seen_time END, "
            + "app_version = COALESCE(#{appVersion}, app_version), "
            + "language = COALESCE(#{language}, language) "
            + "WHERE device_id = #{deviceId} AND row_valid = 1")
    int recordLoginFact(@Param("deviceId") String deviceId,
                        @Param("eventTime") Instant eventTime,
                        @Param("appVersion") String appVersion,
                        @Param("language") String language);

    /**
     * 跨账号归属转移：定向更新当前归属与登录事实（SEC-CIAM-DSN-CR-009 D009-05/D009-06）。
     * <p>
     * {@code expectedUserId} 为转移前归属，作为并发守卫：调用方先加行锁并重读，
     * 条件不满足即返回 0，避免覆盖其它事务已提交的归属变更。
     *
     * @param deviceId       设备业务唯一标识
     * @param expectedUserId 转移前归属（旧 userId）
     * @param newUserId      当前登录账号
     * @param eventTime      本次登录事件时刻
     * @param appVersion     应用版本（可空）
     * @param language       语言（可空）
     * @return 受影响行数（1 表示转移成功；0 表示设备不存在或归属已被并发修改）
     */
    @Update("UPDATE ciam_device SET "
            + "user_id = #{newUserId}, "
            + "last_login_time = #{eventTime}, "
            + "last_seen_time = CASE WHEN last_seen_time IS NULL OR last_seen_time < #{eventTime} "
            + "THEN #{eventTime} ELSE last_seen_time END, "
            + "app_version = COALESCE(#{appVersion}, app_version), "
            + "language = COALESCE(#{language}, language) "
            + "WHERE device_id = #{deviceId} AND user_id = #{expectedUserId} AND row_valid = 1")
    int transferOwnershipAndRecordLogin(@Param("deviceId") String deviceId,
                                        @Param("expectedUserId") String expectedUserId,
                                        @Param("newUserId") String newUserId,
                                        @Param("eventTime") Instant eventTime,
                                        @Param("appVersion") String appVersion,
                                        @Param("language") String language);

    /**
     * 定向推进最近活跃时间（单调，SEC-CIAM-DSN-CR-009 D009-02）。
     * <p>
     * 仅当当前值为 NULL 或早于事件时刻时写入。返回 0 有两种原因：设备不存在/无效，
     * 或已有更新时刻不早于本次事件 —— 后者由调用方按幂等成功处理（不误报设备未命中）。
     *
     * @param deviceId  设备业务唯一标识
     * @param eventTime 事件时刻
     * @return 受影响行数
     */
    @Update("UPDATE ciam_device SET last_seen_time = #{eventTime} "
            + "WHERE device_id = #{deviceId} AND row_valid = 1 "
            + "AND (last_seen_time IS NULL OR last_seen_time < #{eventTime})")
    int touchLastSeenIfLater(@Param("deviceId") String deviceId,
                             @Param("eventTime") Instant eventTime);
}
