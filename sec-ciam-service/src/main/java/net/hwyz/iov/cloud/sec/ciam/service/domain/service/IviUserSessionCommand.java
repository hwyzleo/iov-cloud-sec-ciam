package net.hwyz.iov.cloud.sec.ciam.service.domain.service;

import lombok.Builder;
import lombok.Getter;

import java.time.Instant;

/**
 * 车机用户会话建立命令（SEC-CIAM-DSN-CR-006 D006-04）。
 * <p>
 * 所有字段均来自服务端事实：{@code accountId/vin/relationId} 来自 TSP 票据消费结论，
 * {@code deviceId/deviceSessionId} 来自 IVI 设备令牌声明，{@code scope} 来自
 * 配置与客户端登记 scope 的交集；不接受请求体自报。
 */
@Getter
@Builder
public class IviUserSessionCommand {

    /** 认领账号（票据事实） */
    private final String userId;
    /** OAuth 客户端标识 */
    private final String clientId;
    /** 客户端类型（固定 IVI） */
    private final String clientType;
    /** 设备标识（设备令牌 device_id） */
    private final String deviceId;
    /** 关联设备会话（设备令牌 session_id） */
    private final String deviceSessionId;
    /** 绑定关系标识（票据事实） */
    private final String bindingRelationId;
    /** 冻结的授权范围（空格分隔） */
    private final String scope;
    /** 绝对到期时间（登录时间 + refreshTokenTtl） */
    private final Instant expireTime;
}
