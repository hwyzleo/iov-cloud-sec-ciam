package net.hwyz.iov.cloud.sec.ciam.service.domain.service;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 设备推送端点上报命令（SEC-CIAM-DSN-CR-008 D008-03/D008-04）。
 * <p>
 * 认证相关字段（userId / authenticatedClientId / authenticatedClientType）来自服务端认证上下文，
 * 绝不取请求体自报；{@code os} 仅为客户端声明，不作为授权证明，也不覆盖既有 {@code device_os}。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DevicePushReportCommand {

    /** 认证上下文中的用户业务唯一标识 */
    private String userId;

    /** 认证上下文中的 OAuth 客户端标识 */
    private String authenticatedClientId;

    /** 认证上下文中的客户端类型（必须为 MOBILE） */
    private String authenticatedClientType;

    /** 请求体设备标识 */
    private String deviceId;

    /** 请求体推送 token（null=字段缺失，空白=显式清除） */
    private String pushToken;

    /** 请求体推送通道编码 */
    private String channel;

    /** 请求体推送应用标识 */
    private String appId;

    /** 请求体客户端声明的操作系统（可空，仅用于日志与审计） */
    private String os;
}
