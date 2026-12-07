package net.hwyz.iov.cloud.sec.ciam.api.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * AppKey 吊销请求（SEC-CIAM-DSN-CR-010 §15.4）。
 * <p>
 * 仅受信调用方（{@code X-Caller-Service} allowlist，默认 {@code edd-mpt}）可提交；
 * {@code reason} 为长度受限的原因码，不接受任意文本，不进入任何 Secret 材料。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AppKeyRevokeRequest {

    /** 吊销原因码（可空；空按 UNSPECIFIED 处理，长度受限） */
    private String reason;
}
