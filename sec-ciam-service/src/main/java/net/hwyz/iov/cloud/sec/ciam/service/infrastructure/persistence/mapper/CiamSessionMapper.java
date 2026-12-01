package net.hwyz.iov.cloud.sec.ciam.service.infrastructure.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.persistence.po.SessionPo;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;

/**
 * 会话表 Mapper。
 */
@Mapper
public interface CiamSessionMapper extends BaseMapper<SessionPo> {

    /**
     * 定向推进会话最近活跃时间（单调，SEC-CIAM-DSN-CR-009 D009-02）。
     * <p>
     * 仅手机 Refresh Token 轮换成功分支调用；只写 {@code last_active_time}，
     * 不改变 {@code expire_time}、登录时间、状态或 Cookie/缓存结构。
     * 返回 0 可能是会话不存在，也可能是已有更新时刻不早于本次事件（幂等）。
     *
     * @param sessionId 会话业务唯一标识
     * @param eventTime 事件时刻
     * @return 受影响行数
     */
    @Update("UPDATE ciam_session SET last_active_time = #{eventTime} "
            + "WHERE session_id = #{sessionId} AND session_status = 1 AND row_valid = 1 "
            + "AND (last_active_time IS NULL OR last_active_time < #{eventTime})")
    int touchLastActiveIfLater(@Param("sessionId") String sessionId,
                               @Param("eventTime") Instant eventTime);
}
