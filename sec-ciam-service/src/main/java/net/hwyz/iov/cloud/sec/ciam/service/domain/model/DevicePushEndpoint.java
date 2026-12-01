package net.hwyz.iov.cloud.sec.ciam.service.domain.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * 设备推送端点读模型（SEC-CIAM-DSN-CR-008 D008-02）。
 * <p>
 * 刻意与 {@link Device} 分离：
 * <ul>
 *   <li>推送字段只允许通过专用定向 SQL/仓储方法读写；</li>
 *   <li>既有的 {@code recordDevice}、登录设备更新与 {@code /devices} 查询不承载这些字段，
 *       避免旧对象快照把新上报的 token 覆盖为 null（丢失更新）；</li>
 *   <li>{@code pushTokenCipher} 为数据库中的密文，解密只在应用服务内按需进行。</li>
 * </ul>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DevicePushEndpoint {

    /** 设备业务唯一标识 */
    private String deviceId;

    /** 用户业务唯一标识 */
    private String userId;

    /** 设备登记的 OAuth 客户端标识 */
    private String clientId;

    /** 客户端类型（MOBILE/IVI/...） */
    private String clientType;

    /** 设备操作系统（上报的 os 不覆盖本字段） */
    private String deviceOs;

    /** 设备状态：1-正常，0-失效 */
    private Integer deviceStatus;

    /** 推送 token 密文（AES-256-GCM Base64），无 token 时为 null */
    private String pushTokenCipher;

    /** 推送通道编码，无 token 时为 null */
    private String pushChannel;

    /** 推送应用标识，无 token 时为 null */
    private String pushAppId;

    /** 最后上报时间（UTC），失效清除时保留 */
    private Instant pushUpdatedTime;

    /** 设备最后登录时间（UTC） */
    private Instant lastLoginTime;

    /** 是否已配置推送端点 */
    public boolean isPushConfigured() {
        return pushTokenCipher != null && !pushTokenCipher.isBlank();
    }
}
