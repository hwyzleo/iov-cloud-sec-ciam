package net.hwyz.iov.cloud.sec.ciam.service.domain.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * IVI 设备会话领域模型（SEC-CIAM-DSN-CR-005 §10.3）。
 * <p>
 * 承载“无用户上下文”的设备会话：{@code ciam_session.user_id} 为 NOT NULL，
 * 不能承载设备令牌会话，故独立建模。
 * <p>
 * 不保存证书/签名原文与访问令牌；{@code proofDigest} 仅为证明的不可逆摘要。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DeviceSession {

    private String sessionId;
    /** 设备标识（服务端规范化，取 VIAM deviceSn） */
    private String deviceId;
    /** VIAM 安全主体ID */
    private String devicePrincipal;
    private String clientId;
    /** 终端类型：固定 IVI（服务端配置，不接受请求体自报） */
    private String clientType;
    /** 冻结的授权范围（空格分隔） */
    private String scope;
    /** VIN 快照（服务端查 VMD 得到） */
    private String vehicleId;
    /** 见 {@link net.hwyz.iov.cloud.sec.ciam.service.domain.enums.DeviceSessionStatus} */
    private Integer sessionStatus;
    /** 证明类型：MTLS_CERT / KEY_SIGNATURE */
    private String proofType;
    /** 证明的 SHA-256 摘要（小写十六进制） */
    private String proofDigest;
    private Instant issuedAt;
    private Instant lastRenewedAt;
    private Instant expireTime;
    private Instant revokedAt;
    private String revokeReason;
    private String description;
    private Instant createTime;
    private String createBy;
    private Instant modifyTime;
    private String modifyBy;
    private Integer rowVersion;
    private Integer rowValid;
}
