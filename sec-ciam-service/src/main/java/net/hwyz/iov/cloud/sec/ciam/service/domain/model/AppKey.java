package net.hwyz.iov.cloud.sec.ciam.service.domain.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * APP 请求签名 AppKey 领域模型（SEC-CIAM-DSN-CR-010 §15.2）。
 * <p>
 * CIAM 是 AppId/Secret 的唯一事实源；Secret 由 OpenBao Transit 托管，本模型只持有密文，
 * 明文仅在签发/轮换响应与受信查询的内存窗口内短暂存在，不落库、不落日志/审计/指标。
 * <p>
 * 单一活跃 Secret 为上游契约前提（SGW 签名串不含密钥版本），同一 AppId 仅保留当前版本，
 * 轮换原地替换 {@code appSecretCiphertext} 并递增 {@code secretVersion}。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AppKey {

    private Long id;
    /** AppId，全局唯一（app_ + 32 位十六进制） */
    private String appId;
    /** 属主用户 */
    private String userId;
    /** 签发客户端（认证上下文） */
    private String clientId;
    /** 签发设备（认证会话事实） */
    private String deviceId;
    /** SDK 上报设备指纹（仅审计补充，不覆盖会话 deviceId） */
    private String deviceFingerprint;
    /** Secret 单调版本（轮换递增） */
    private Integer secretVersion;
    /** OpenBao Transit 密文（仅存密文） */
    private String appSecretCiphertext;
    /** 见 {@link net.hwyz.iov.cloud.sec.ciam.service.domain.enums.AppKeyStatus} */
    private String status;
    private Instant issuedAt;
    /** Secret 到期绝对时刻（UTC） */
    private Instant expiresAt;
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
