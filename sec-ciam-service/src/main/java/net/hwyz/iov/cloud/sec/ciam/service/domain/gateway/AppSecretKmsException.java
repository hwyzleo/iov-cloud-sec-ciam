package net.hwyz.iov.cloud.sec.ciam.service.domain.gateway;

/**
 * AppSecret 托管失败异常（SEC-CIAM-DSN-CR-010 §15.3）。
 * <p>
 * 仅携带不可逆的失败原因类别，不携带 Secret 明文、密文、托管服务 Token 或原始响应体；
 * 调用方按 fail-closed 映射为 {@code 701342 APP_KEY_KMS_UNAVAILABLE}。
 */
public class AppSecretKmsException extends RuntimeException {

    public AppSecretKmsException(String message) {
        super(message);
    }

    public AppSecretKmsException(String message, Throwable cause) {
        super(message, cause);
    }
}
