package net.hwyz.iov.cloud.sec.ciam.service.infrastructure.persistence.po;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.Instant;

/**
 * 设备表数据对象。
 */
@Data
@TableName("ciam_device")
public class DevicePo {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    @TableField("device_id")
    private String deviceId;

    @TableField("user_id")
    private String userId;

    @TableField("client_type")
    private String clientType;

    @TableField("client_id")
    private String clientId;

    @TableField("device_name")
    private String deviceName;

    @TableField("device_os")
    private String deviceOs;

    @TableField("app_version")
    private String appVersion;

    @TableField("device_fingerprint")
    private String deviceFingerprint;

    @TableField("language")
    private String language;

    @TableField("trusted_flag")
    private Integer trustedFlag;

    @TableField("first_login_time")
    private Instant firstLoginTime;

    @TableField("last_login_time")
    private Instant lastLoginTime;

    /** 最近活跃时间（UTC，SEC-CIAM-DSN-CR-009 V15） */
    @TableField("last_seen_time")
    private Instant lastSeenTime;

    @TableField("device_status")
    private Integer deviceStatus;

    /** 推送 token 密文（AES-256-GCM Base64，SEC-CIAM-DSN-CR-008 V14） */
    @TableField("push_token")
    private String pushToken;

    /** 推送通道编码（SEC-CIAM-DSN-CR-008 V14） */
    @TableField("push_channel")
    private String pushChannel;

    /** 推送应用标识（SEC-CIAM-DSN-CR-008 V14） */
    @TableField("push_app_id")
    private String pushAppId;

    /** 最后推送端点上报时间（UTC，SEC-CIAM-DSN-CR-008 V14） */
    @TableField("push_updated_time")
    private Instant pushUpdatedTime;

    @TableField("description")
    private String description;

    @TableField("create_time")
    private Instant createTime;

    @TableField("create_by")
    private String createBy;

    @TableField("modify_time")
    private Instant modifyTime;

    @TableField("modify_by")
    private String modifyBy;

    @TableField("row_version")
    private Integer rowVersion;

    @TableField("row_valid")
    private Integer rowValid;
}
