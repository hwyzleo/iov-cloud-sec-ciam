package net.hwyz.iov.cloud.sec.ciam.service.infrastructure.gateway.http;

import feign.FeignException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.hwyz.iov.cloud.edd.vmd.api.service.VmdVehiclePartBindingService;
import net.hwyz.iov.cloud.edd.vmd.api.vo.enums.VehicleBindingState;
import net.hwyz.iov.cloud.edd.vmd.api.vo.response.VehiclePartBindingByDeviceExResponse;
import net.hwyz.iov.cloud.sec.ciam.service.domain.gateway.VehicleBindingFact;
import net.hwyz.iov.cloud.sec.ciam.service.domain.gateway.VehicleBindingResolver;
import org.springframework.stereotype.Component;

/**
 * EDD-VMD 设备→VIN 只读查询适配器（SEC-CIAM-DSN-CR-005 §10.7）。
 * <p>
 * 契约：{@code GET /api/service/vehiclePartBinding/v1/vehicleByDevice?deviceId=&deviceCategory=}
 * （EDD-VMD-DSN-CR-076）。三态结论显式映射：
 * BOUND → 返回 VIN；NO_ACTIVE_BINDING/BINDING_CONFLICT → 拒绝签发（不返回任何 VIN）；
 * 超时/异常 → {@code UNAVAILABLE}（fail-closed）。
 * <p>
 * 日志只记录脱敏设备标识与结论，不记录完整 VIN。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class VmdVehicleBindingAdapter implements VehicleBindingResolver {

    private static final String DEFAULT_DEVICE_CATEGORY = "IVI";

    private final VmdVehiclePartBindingService vmdVehiclePartBindingService;

    @Override
    public VehicleBindingFact resolve(String deviceId, String deviceCategory) {
        String category = deviceCategory == null || deviceCategory.isBlank()
                ? DEFAULT_DEVICE_CATEGORY : deviceCategory.trim();
        try {
            VehiclePartBindingByDeviceExResponse response =
                    vmdVehiclePartBindingService.getVehicleByDevice(deviceId, category);
            if (response == null || response.getBindingState() == null) {
                log.error("[VMD] 设备绑定查询返回空响应，fail-closed deviceId={}", mask(deviceId));
                return VehicleBindingFact.unavailable();
            }
            VehicleBindingFact.State state = mapState(response.getBindingState());
            log.info("[VMD] 设备绑定查询完成 deviceId={} category={} state={}",
                    mask(deviceId), category, state);
            return VehicleBindingFact.builder()
                    .state(state)
                    .vin(state == VehicleBindingFact.State.BOUND ? response.getVin() : null)
                    .factRef(response.getFactRef())
                    .updatedAt(response.getUpdatedAt())
                    .build();
        } catch (FeignException e) {
            log.error("[VMD] 设备绑定查询失败 status={} deviceId={}，fail-closed",
                    e.status(), mask(deviceId));
            return VehicleBindingFact.unavailable();
        } catch (RuntimeException e) {
            log.error("[VMD] 设备绑定查询异常 deviceId={} err={}，fail-closed",
                    mask(deviceId), e.getClass().getSimpleName());
            return VehicleBindingFact.unavailable();
        }
    }

    private static VehicleBindingFact.State mapState(VehicleBindingState state) {
        return switch (state) {
            case BOUND -> VehicleBindingFact.State.BOUND;
            case NO_ACTIVE_BINDING -> VehicleBindingFact.State.NO_ACTIVE_BINDING;
            case BINDING_CONFLICT -> VehicleBindingFact.State.BINDING_CONFLICT;
        };
    }

    /**
     * 设备标识脱敏（保留前 4 与后 4 位）。
     */
    private static String mask(String deviceId) {
        if (deviceId == null || deviceId.length() <= 8) {
            return "****";
        }
        return deviceId.substring(0, 4) + "****" + deviceId.substring(deviceId.length() - 4);
    }
}
