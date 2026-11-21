package net.hwyz.iov.cloud.sec.ciam.service.domain.gateway;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * 设备证明校验结论（SEC-CIAM-DSN-CR-005 §10.7，SEC-VIAM 设备证明契约）。
 * <p>
 * 只承载认证结论与 VIAM 已登记事实；不承载 VIN/绑定信息（由 VMD 提供）。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DeviceProofVerification {

    /** 证明是否有效（仅 PROOF_VALID 为 true） */
    private boolean valid;
    /** VIAM 安全主体ID（稳定 ID） */
    private String devicePrincipal;
    /** 设备序列号（取自 VIAM 资产映射事实，可空） */
    private String deviceSn;
    /** 设备安全开通状态：PRE_ACTIVE/ACTIVATING/ACTIVE/BLOCKED/RETIRED */
    private String deviceStatus;
    /** 结论原因码（原样保留，用于审计与错误映射） */
    private String reasonCode;
    /** 校验完成时间（UTC） */
    private Instant verifiedAt;

    /**
     * 依赖不可用（fail-closed）结论。
     */
    public static DeviceProofVerification unavailable() {
        return DeviceProofVerification.builder()
                .valid(false)
                .reasonCode("DEPENDENCY_UNAVAILABLE")
                .verifiedAt(Instant.now())
                .build();
    }
}
