package net.hwyz.iov.cloud.sec.ciam.service.adapter.web.controller.mpt.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * 管理后台 AppKey 只读视图（SEC-CIAM-DSN-CR-010 §15.5）。
 * <p>
 * 脱敏边界：不含 Secret 明文与 OpenBao 密文；属主/设备标识为摘要，指纹只给长度与前尾片段。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MptAppKeyVo {

    /** AppId */
    private String appId;

    /** 属主用户摘要 */
    private String userId;

    /** 签发客户端 */
    private String clientId;

    /** 签发设备摘要 */
    private String deviceId;

    /** 设备指纹摘要（长度 + 首尾片段） */
    private String deviceFingerprintDigest;

    /** Secret 版本 */
    private Integer secretVersion;

    /** 展示态状态：ACTIVE/ROTATED/REVOKED/EXPIRED */
    private String status;

    /** 签发时刻（UTC） */
    private Instant issuedAt;

    /** Secret 到期时刻（UTC） */
    private Instant expiresAt;

    /** 吊销时刻（UTC） */
    private Instant revokedAt;

    /** 吊销原因码 */
    private String revokeReason;

    /** 最近更新时刻（UTC） */
    private Instant updatedAt;
}
