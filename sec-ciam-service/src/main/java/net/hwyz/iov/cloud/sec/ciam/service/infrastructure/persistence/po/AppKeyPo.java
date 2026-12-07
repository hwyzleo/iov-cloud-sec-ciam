package net.hwyz.iov.cloud.sec.ciam.service.infrastructure.persistence.po;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.Instant;

/**
 * APP 请求签名 AppKey 表数据对象（SEC-CIAM-DSN-CR-010 §15.2，V16）。
 */
@Data
@TableName("ciam_app_key")
public class AppKeyPo {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    @TableField("app_id")
    private String appId;

    @TableField("user_id")
    private String userId;

    @TableField("client_id")
    private String clientId;

    @TableField("device_id")
    private String deviceId;

    @TableField("device_fingerprint")
    private String deviceFingerprint;

    @TableField("secret_version")
    private Integer secretVersion;

    @TableField("app_secret_ciphertext")
    private String appSecretCiphertext;

    @TableField("status")
    private String status;

    @TableField("issued_at")
    private Instant issuedAt;

    @TableField("expires_at")
    private Instant expiresAt;

    @TableField("revoked_at")
    private Instant revokedAt;

    @TableField("revoke_reason")
    private String revokeReason;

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
