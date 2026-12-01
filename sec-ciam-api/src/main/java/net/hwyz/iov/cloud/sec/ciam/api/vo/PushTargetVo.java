package net.hwyz.iov.cloud.sec.ciam.api.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * 账号设备推送目标（SEC-CIAM-DSN-CR-008 D008-05）。
 * <p>
 * 仅通过受信服务接口（{@code GET /api/service/device/v1/push-targets}）返回给 EDD-UMR。
 * {@code pushToken} 为解密后的明文推送 token，属敏感值：
 * <ul>
 *   <li>调用方不得写入日志、审计或指标；</li>
 *   <li>非受信调用方一律拒绝，不得返回设备数据。</li>
 * </ul>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PushTargetVo {

    /** 设备业务唯一标识 */
    private String deviceId;

    /** OAuth 客户端标识（设备登记值） */
    private String clientId;

    /** 客户端类型（本契约固定 MOBILE） */
    private String clientType;

    /** 推送 token 明文（敏感值，禁止落日志/审计） */
    private String pushToken;

    /** 推送通道：JPUSH/APNS/FCM/HMS/XIAOMI/OPPO/VIVO/HONOR */
    private String channel;

    /** 推送应用标识（与认证客户端一致） */
    private String appId;

    /** 设备最后登录时间（UTC） */
    private Instant lastLoginTime;
}
