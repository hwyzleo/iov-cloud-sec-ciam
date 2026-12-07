package net.hwyz.iov.cloud.sec.ciam.service.domain.gateway;

/**
 * AppSecret 托管端口（SEC-CIAM-DSN-CR-010 §15.3/§15.1）。
 * <p>
 * 领域只依赖本端口，默认实现走 OpenBao Transit（Vault 兼容 API），便于替换其它密钥托管方案。
 * 实现契约：
 * <ul>
 *   <li>{@code encrypt} 返回密文（形如 {@code vault:v1:<base64>}），可持久化；</li>
 *   <li>{@code decrypt} 仅接受本端口产生的密文，失败必须抛出，<strong>不得降级</strong>；</li>
 *   <li>实现不得记录明文、密文、托管服务 Token 或原始响应体。</li>
 * </ul>
 * 任何不可用/失败一律由调用方映射为 {@code 701342 APP_KEY_KMS_UNAVAILABLE}（fail-closed）。
 */
public interface AppSecretKms {

    /**
     * 加密 Secret 明文。
     *
     * @param plaintext 明文（不得为 null 或空）
     * @return 可持久化密文
     * @throws AppSecretKmsException 托管服务不可用、鉴权失败或响应非法
     */
    String encrypt(byte[] plaintext);

    /**
     * 解密密文。
     *
     * @param ciphertext 本端口产生的密文
     * @return 明文
     * @throws AppSecretKmsException 托管服务不可用、鉴权失败、密文非法或解密失败
     */
    byte[] decrypt(String ciphertext);
}
