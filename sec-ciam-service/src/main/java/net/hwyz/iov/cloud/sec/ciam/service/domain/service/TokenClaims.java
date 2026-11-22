package net.hwyz.iov.cloud.sec.ciam.service.domain.service;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

import java.time.Instant;

/**
 * JWT Access Token 解析后的标准声明集 DTO。
 */
@Getter
@Builder
@AllArgsConstructor
public class TokenClaims {

    /** 用户业务唯一标识 */
    private String sub;
    /** 设备标识（具体设备） */
    private String deviceId;
    /** OAuth 客户端标识（应用类型） */
    private String clientId;
    /** 终端类型（手机为 MOBILE，SEC-CIAM-DSN-CR-003） */
    private String clientType;
    /** 授权范围 */
    private String scope;
    /** 会话业务唯一标识 */
    private String sessionId;
    /** 车架号（vehicle_id，仅车辆类设备令牌携带，SEC-CIAM-DSN-CR-005） */
    private String vehicleId;
    /** 车辆绑定关系标识（binding_relation_id，SEC-CIAM-DSN-CR-006） */
    private String bindingRelationId;
    /** 关联设备会话（device_session_id，SEC-CIAM-DSN-CR-006） */
    private String deviceSessionId;
    /** 签发者 */
    private String iss;
    /** 签发时间 */
    private Instant iat;
    /** 过期时间 */
    private Instant exp;
}
