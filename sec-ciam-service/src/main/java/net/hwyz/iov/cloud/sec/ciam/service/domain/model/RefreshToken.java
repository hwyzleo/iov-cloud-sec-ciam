package net.hwyz.iov.cloud.sec.ciam.service.domain.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RefreshToken {
    private String refreshTokenId;
    private String userId;
    private String sessionId;
    private String clientId;
    /** 关联 IVI 设备会话（SEC-CIAM-DSN-CR-006；设备绑定令牌才有值） */
    private String deviceSessionId;
    /** 车辆 VIN（SEC-CIAM-DSN-CR-006；设备绑定令牌才有值） */
    private String vehicleId;
    /** 客户端类型（SEC-CIAM-DSN-CR-006；车机为 IVI，历史行为 null） */
    private String clientType;
    private String tokenFingerprint;
    private String parentTokenId;
    private Integer tokenStatus;
    private Instant issueTime;
    private Instant usedTime;
    private Instant revokeTime;
    private Instant expireTime;
    private String description;
}
