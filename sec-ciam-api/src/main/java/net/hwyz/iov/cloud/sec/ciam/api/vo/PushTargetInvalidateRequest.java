package net.hwyz.iov.cloud.sec.ciam.api.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 推送端点失效回写请求（SEC-CIAM-DSN-CR-008 D008-06）。
 * <p>
 * 语义为“条件清除”：仅当设备当前 token 与 {@code pushToken} 一致时才清空端点，
 * 防止通道侧旧失效结论误删 APP 刚上报的新 token。
 * {@code pushToken} 为明文敏感值，仅允许出现在受信服务调用的请求体中。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PushTargetInvalidateRequest {

    /** 设备业务唯一标识 */
    private String deviceId;

    /** 判定失效的推送 token 明文（不匹配时幂等成功且不修改数据） */
    private String pushToken;

    /** 通道原因码（长度受限，不参与业务分支） */
    private String reason;
}
