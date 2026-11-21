package net.hwyz.iov.cloud.sec.ciam.service.infrastructure.persistence.po;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.Instant;

/**
 * IVI 设备会话表数据对象（SEC-CIAM-DSN-CR-005 §10.3，V10）。
 */
@Data
@TableName("ciam_device_session")
public class DeviceSessionPo {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    @TableField("session_id")
    private String sessionId;

    @TableField("device_id")
    private String deviceId;

    @TableField("device_principal")
    private String devicePrincipal;

    @TableField("client_id")
    private String clientId;

    @TableField("client_type")
    private String clientType;

    @TableField("scope")
    private String scope;

    @TableField("vehicle_id")
    private String vehicleId;

    @TableField("session_status")
    private Integer sessionStatus;

    @TableField("proof_type")
    private String proofType;

    @TableField("proof_digest")
    private String proofDigest;

    @TableField("issued_at")
    private Instant issuedAt;

    @TableField("last_renewed_at")
    private Instant lastRenewedAt;

    @TableField("expire_time")
    private Instant expireTime;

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
