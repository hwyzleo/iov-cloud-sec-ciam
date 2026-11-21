package net.hwyz.iov.cloud.sec.ciam.service.adapter.web.controller.service.vo;

import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 设备会话撤销请求（SEC-CIAM-DSN-CR-005 §10.5）。
 * <p>
 * {@code device_id} 与 {@code session_id} 至少提供一个；全部为空的请求按参数错误拒绝。
 * 调用方身份不取请求体，取平台调用方头（受信服务 allowlist）。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class DeviceSessionRevokeRequest {

    /** 设备标识（按设备撤销其活跃会话） */
    private String deviceId;

    /** 会话业务唯一标识（按会话撤销） */
    private String sessionId;

    /** 撤销原因码（可空，最大 64 字符） */
    @Size(max = 64, message = "撤销原因码长度不能超过 64")
    private String reason;
}
