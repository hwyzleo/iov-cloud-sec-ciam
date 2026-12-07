package net.hwyz.iov.cloud.sec.ciam.api.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * AppId → 当前活跃 Secret 查询结果（SEC-CIAM-DSN-CR-010 §15.4）。
 * <p>
 * 仅通过受信服务接口（{@code GET /api/service/app-key/v1/{appId}/secret}）返回给 EDD-SGW。
 * {@code secret} 为 OpenBao Transit 解密后的当前明文，属敏感值：
 * <ul>
 *   <li>调用方不得写入日志、审计、指标或本地持久化（仅内存缓存）；</li>
 *   <li>非受信调用方一律拒绝，不得返回任何 Secret。</li>
 * </ul>
 * {@code secretVersion}/{@code updatedAt} 供 SGW 做本地缓存命中与失配主动刷新判定。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AppKeySecretVo {

    /** AppId */
    private String appId;

    /** 当前活跃 Secret 明文（敏感值，禁止落日志/审计） */
    private String secret;

    /** 状态：本契约仅在 ACTIVE 时成功返回 */
    private String status;

    /** Secret 版本（轮换递增，供缓存判定） */
    private Integer secretVersion;

    /** Secret 到期时刻（UTC） */
    private Instant expiresAt;

    /** 最近更新时间（UTC，轮换/签发时刻） */
    private Instant updatedAt;
}
