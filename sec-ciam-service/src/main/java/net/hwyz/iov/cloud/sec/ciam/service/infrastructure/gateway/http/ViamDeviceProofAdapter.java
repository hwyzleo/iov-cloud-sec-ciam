package net.hwyz.iov.cloud.sec.ciam.service.infrastructure.gateway.http;

import feign.FeignException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.hwyz.iov.cloud.sec.ciam.service.domain.gateway.DeviceProofVerification;
import net.hwyz.iov.cloud.sec.ciam.service.domain.gateway.DeviceProofVerifier;
import net.hwyz.iov.cloud.sec.viam.api.service.ViamDeviceProofService;
import net.hwyz.iov.cloud.sec.viam.api.vo.DeviceProofVerifyRequestVo;
import net.hwyz.iov.cloud.sec.viam.api.vo.DeviceProofVerifyResultVo;
import org.springframework.stereotype.Component;

/**
 * SEC-VIAM 设备证明校验适配器（SEC-CIAM-DSN-CR-005 §10.7）。
 * <p>
 * 契约：{@code POST /api/service/deviceProof/v1/verify}（SEC-VIAM-DSN-CR-003）。
 * 只做契约映射与失败语义转换：
 * <ul>
 *   <li>VIAM 业务结论（valid/reasonCode）原样透传给领域层；</li>
 *   <li>Feign 异常、超时、空响应一律映射为 {@code DEPENDENCY_UNAVAILABLE}（fail-closed），
 *       不降级放行、不缓存负结果；</li>
 *   <li>日志只记录证明类型的摘要与结论，不记录 proof/nonce 原文。</li>
 * </ul>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ViamDeviceProofAdapter implements DeviceProofVerifier {

    private final ViamDeviceProofService viamDeviceProofService;

    @Override
    public DeviceProofVerification verify(String deviceId, String proofType, String proof, String nonce) {
        try {
            DeviceProofVerifyResultVo result = viamDeviceProofService.verify(DeviceProofVerifyRequestVo.builder()
                    .proofType(proofType)
                    .proof(proof)
                    .nonce(nonce)
                    .deviceId(deviceId)
                    .build());
            if (result == null) {
                log.error("[VIAM] 设备证明校验返回空响应，fail-closed proofType={}", proofType);
                return DeviceProofVerification.unavailable();
            }
            log.info("[VIAM] 设备证明校验完成 proofType={} valid={} reason={}",
                    proofType, result.isValid(), result.getReasonCode());
            return DeviceProofVerification.builder()
                    .valid(result.isValid())
                    .devicePrincipal(result.getDevicePrincipal())
                    .deviceSn(result.getDeviceSn())
                    .deviceStatus(result.getDeviceStatus())
                    .reasonCode(result.getReasonCode())
                    .verifiedAt(result.getVerifiedAt())
                    .build();
        } catch (FeignException e) {
            // 参数错误（400）说明请求体与 VIAM 契约不符，按证明无效处理，不伪装为依赖故障
            if (e.status() == 400) {
                log.warn("[VIAM] 设备证明校验请求被拒绝 status=400，按证明无效处理");
                return DeviceProofVerification.builder()
                        .valid(false)
                        .reasonCode("PROOF_INVALID")
                        .build();
            }
            log.error("[VIAM] 设备证明校验失败 status={}，fail-closed", e.status());
            return DeviceProofVerification.unavailable();
        } catch (RuntimeException e) {
            log.error("[VIAM] 设备证明校验异常，fail-closed err={}", e.getClass().getSimpleName());
            return DeviceProofVerification.unavailable();
        }
    }
}
