package net.hwyz.iov.cloud.sec.ciam.service.domain.service;

import lombok.Builder;
import lombok.Getter;

/**
 * 设备会话签发命令（SEC-CIAM-DSN-CR-005 §10.4 签发流程）。
 * <p>
 * 所有字段均来自服务端事实：{@code devicePrincipal/deviceSn} 取 VIAM 结论，
 * {@code vehicleId} 取 VMD 绑定事实，{@code clientType} 取服务端配置；不接受请求体自报。
 */
@Getter
@Builder
public class DeviceTokenIssueCommand {

    /** 设备标识（服务端规范化） */
    private final String deviceId;
    /** VIAM 安全主体ID */
    private final String devicePrincipal;
    /** OAuth 客户端标识 */
    private final String clientId;
    /** 终端类型（固定 IVI） */
    private final String clientType;
    /** 冻结的授权范围（空格分隔） */
    private final String scope;
    /** VIN 快照 */
    private final String vehicleId;
    /** 证明类型 */
    private final String proofType;
    /** 证明的 SHA-256 摘要 */
    private final String proofDigest;
    /** 令牌有效期（秒） */
    private final int ttlSeconds;
}
