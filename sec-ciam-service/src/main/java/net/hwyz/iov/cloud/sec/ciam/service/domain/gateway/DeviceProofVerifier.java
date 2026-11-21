package net.hwyz.iov.cloud.sec.ciam.service.domain.gateway;

/**
 * 设备证明校验端口（SEC-CIAM-DSN-CR-005 §10.1/§10.7，D005-01）。
 * <p>
 * SEC-VIAM 是设备证明的认证权威：只回答“这台设备是谁、是否可用”，
 * 不签发访问令牌、不返回 VIN。CIAM 只消费结论，失败一律 fail-closed。
 */
public interface DeviceProofVerifier {

    /**
     * 校验设备证明。
     *
     * @param deviceId  设备标识线索（MTLS_CERT 可空，KEY_SIGNATURE 必填）
     * @param proofType 证明类型：MTLS_CERT / KEY_SIGNATURE
     * @param proof     证明体（标准 Base64）
     * @param nonce     单次随机串（VIAM 一次性消费）
     * @return 校验结论；依赖不可用时返回 {@link DeviceProofVerification#unavailable()}
     */
    DeviceProofVerification verify(String deviceId, String proofType, String proof, String nonce);
}
