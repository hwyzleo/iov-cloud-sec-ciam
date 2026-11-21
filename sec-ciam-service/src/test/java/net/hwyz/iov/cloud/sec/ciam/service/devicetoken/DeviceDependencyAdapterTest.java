package net.hwyz.iov.cloud.sec.ciam.service.devicetoken;

import feign.FeignException;
import feign.Request;
import feign.Response;
import net.hwyz.iov.cloud.edd.vmd.api.service.VmdVehiclePartBindingService;
import net.hwyz.iov.cloud.edd.vmd.api.vo.enums.VehicleBindingState;
import net.hwyz.iov.cloud.edd.vmd.api.vo.response.VehiclePartBindingByDeviceExResponse;
import net.hwyz.iov.cloud.sec.ciam.service.domain.gateway.DeviceProofVerification;
import net.hwyz.iov.cloud.sec.ciam.service.domain.gateway.VehicleBindingFact;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.gateway.http.ViamDeviceProofAdapter;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.gateway.http.VmdVehicleBindingAdapter;
import net.hwyz.iov.cloud.sec.viam.api.service.ViamDeviceProofService;
import net.hwyz.iov.cloud.sec.viam.api.vo.DeviceProofVerifyResultVo;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 外部依赖适配器测试（SEC-CIAM-DSN-CR-005 §10.7，TC005-03/04）。
 * <p>
 * 验证契约映射与 fail-closed：任何超时/异常/null 响应一律不得放行。
 */
class DeviceDependencyAdapterTest {

    private static FeignException feignStatus(int status) {
        Request request = Request.create(Request.HttpMethod.POST, "/verify", Map.of(),
                null, StandardCharsets.UTF_8, null);
        Response response = Response.builder()
                .status(status)
                .reason("test")
                .request(request)
                .headers(Map.of())
                .build();
        return FeignException.errorStatus("verify", response);
    }

    // ---- VIAM ----

    @Test
    @DisplayName("TC005-01：VIAM 有效结论按契约映射（主体/sn/状态/原因码）")
    void viamValidMapped() {
        ViamDeviceProofService service = mock(ViamDeviceProofService.class);
        when(service.verify(any())).thenReturn(DeviceProofVerifyResultVo.builder()
                .valid(true)
                .devicePrincipal("principal-1")
                .deviceSn("SN-1")
                .deviceStatus("ACTIVE")
                .reasonCode("PROOF_VALID")
                .verifiedAt(Instant.now())
                .build());

        DeviceProofVerification result = new ViamDeviceProofAdapter(service)
                .verify("SN-1", "MTLS_CERT", "cHJvb2Y=", "nonce-0123456789abcdef");

        assertTrue(result.isValid());
        assertEquals("principal-1", result.getDevicePrincipal());
        assertEquals("SN-1", result.getDeviceSn());
        assertEquals("ACTIVE", result.getDeviceStatus());
    }

    @Test
    @DisplayName("TC005-03：VIAM 业务拒绝结论原样透传（PROOF_INVALID / SUBJECT_UNAVAILABLE）")
    void viamRejectionMapped() {
        ViamDeviceProofService service = mock(ViamDeviceProofService.class);
        when(service.verify(any())).thenReturn(DeviceProofVerifyResultVo.builder()
                .valid(false).reasonCode("PROOF_INVALID").build());

        DeviceProofVerification result = new ViamDeviceProofAdapter(service)
                .verify("SN-1", "MTLS_CERT", "cHJvb2Y=", "nonce-0123456789abcdef");

        assertFalse(result.isValid());
        assertEquals("PROOF_INVALID", result.getReasonCode());
    }

    @Test
    @DisplayName("TC005-04：VIAM 5xx → DEPENDENCY_UNAVAILABLE（fail-closed）")
    void viamServerErrorFailClosed() {
        ViamDeviceProofService service = mock(ViamDeviceProofService.class);
        when(service.verify(any())).thenThrow(feignStatus(503));

        DeviceProofVerification result = new ViamDeviceProofAdapter(service)
                .verify("SN-1", "MTLS_CERT", "cHJvb2Y=", "nonce-0123456789abcdef");

        assertFalse(result.isValid());
        assertEquals("DEPENDENCY_UNAVAILABLE", result.getReasonCode());
    }

    @Test
    @DisplayName("TC005-03：VIAM 400（契约参数拒绝）→ PROOF_INVALID")
    void viamBadRequestMappedToInvalidProof() {
        ViamDeviceProofService service = mock(ViamDeviceProofService.class);
        when(service.verify(any())).thenThrow(feignStatus(400));

        DeviceProofVerification result = new ViamDeviceProofAdapter(service)
                .verify("SN-1", "MTLS_CERT", "cHJvdg==", "nonce-0123456789abcdef");

        assertFalse(result.isValid());
        assertEquals("PROOF_INVALID", result.getReasonCode());
    }

    @Test
    @DisplayName("TC005-04：VIAM 空响应 / 运行时异常 → DEPENDENCY_UNAVAILABLE")
    void viamEmptyAndRuntimeFailClosed() {
        ViamDeviceProofService nullService = mock(ViamDeviceProofService.class);
        when(nullService.verify(any())).thenReturn(null);
        assertEquals("DEPENDENCY_UNAVAILABLE", new ViamDeviceProofAdapter(nullService)
                .verify("SN-1", "MTLS_CERT", "cHJvdg==", "nonce-0123456789abcdef").getReasonCode());

        ViamDeviceProofService broken = mock(ViamDeviceProofService.class);
        when(broken.verify(any())).thenThrow(new IllegalStateException("boom"));
        assertEquals("DEPENDENCY_UNAVAILABLE", new ViamDeviceProofAdapter(broken)
                .verify("SN-1", "MTLS_CERT", "cHJvdg==", "nonce-0123456789abcdef").getReasonCode());
    }

    // ---- VMD ----

    @Test
    @DisplayName("TC005-01：VMD BOUND → 返回 VIN 与绑定事实摘要")
    void vmdBoundMapped() {
        VmdVehiclePartBindingService service = mock(VmdVehiclePartBindingService.class);
        when(service.getVehicleByDevice(anyString(), anyString()))
                .thenReturn(VehiclePartBindingByDeviceExResponse.builder()
                        .bindingState(VehicleBindingState.BOUND)
                        .vin("LSVAA1234567890AB")
                        .factRef("vehiclePartBinding:LSVAA1234567890AB:1")
                        .updatedAt(Instant.now())
                        .build());

        VehicleBindingFact fact = new VmdVehicleBindingAdapter(service).resolve("SN-1", null);

        assertEquals(VehicleBindingFact.State.BOUND, fact.getState());
        assertEquals("LSVAA1234567890AB", fact.getVin());
    }

    @Test
    @DisplayName("TC005-03：VMD 无绑定/冲突 → 明确状态且不返回 VIN")
    void vmdNoBindingAndConflict() {
        VmdVehiclePartBindingService service = mock(VmdVehiclePartBindingService.class);
        when(service.getVehicleByDevice(anyString(), anyString()))
                .thenReturn(VehiclePartBindingByDeviceExResponse.builder()
                        .bindingState(VehicleBindingState.NO_ACTIVE_BINDING).build());

        assertEquals(VehicleBindingFact.State.NO_ACTIVE_BINDING,
                new VmdVehicleBindingAdapter(service).resolve("SN-1", "IVI").getState());

        when(service.getVehicleByDevice(anyString(), anyString()))
                .thenReturn(VehiclePartBindingByDeviceExResponse.builder()
                        .bindingState(VehicleBindingState.BINDING_CONFLICT).build());
        VehicleBindingFact conflict = new VmdVehicleBindingAdapter(service).resolve("SN-1", "IVI");
        assertEquals(VehicleBindingFact.State.BINDING_CONFLICT, conflict.getState());
        assertNull(conflict.getVin());
    }

    @Test
    @DisplayName("TC005-04：VMD 异常/空响应 → UNAVAILABLE（fail-closed）")
    void vmdFailClosed() {
        VmdVehiclePartBindingService service = mock(VmdVehiclePartBindingService.class);
        when(service.getVehicleByDevice(anyString(), anyString())).thenThrow(feignStatus(500));
        assertEquals(VehicleBindingFact.State.UNAVAILABLE,
                new VmdVehicleBindingAdapter(service).resolve("SN-1", "IVI").getState());

        VmdVehiclePartBindingService nullService = mock(VmdVehiclePartBindingService.class);
        when(nullService.getVehicleByDevice(anyString(), anyString())).thenReturn(null);
        assertEquals(VehicleBindingFact.State.UNAVAILABLE,
                new VmdVehicleBindingAdapter(nullService).resolve("SN-1", "IVI").getState());
    }
}
