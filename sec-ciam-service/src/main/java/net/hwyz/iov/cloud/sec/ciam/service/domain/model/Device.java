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
public class Device {
    private String deviceId;
    private String userId;
    private String clientType;
    private String clientId;
    private String appVersion;
    private String deviceName;
    private String deviceOs;
    private String deviceFingerprint;
    private String language;
    private Integer trustedFlag;
    private Integer deviceStatus;
    private Instant firstLoginTime;
    private Instant lastLoginTime;
    /** 最近活跃时间（登录/手机刷新/推送上报成功，SEC-CIAM-DSN-CR-009） */
    private Instant lastSeenTime;
    private String description;
    private Instant createTime;
}
