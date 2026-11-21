package net.hwyz.iov.cloud.sec.ciam.service.domain.gateway;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * 设备→当前绑定车辆结论（SEC-CIAM-DSN-CR-005 §10.7，EDD-VMD CR-076 只读契约）。
 * <p>
 * 三态显式区分：{@link State#BOUND} 才返回 VIN；其余状态不返回任何 VIN。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class VehicleBindingFact {

    /**
     * 绑定结论。
     */
    public enum State {
        /** 唯一 active 绑定：返回 VIN */
        BOUND,
        /** 无 active 绑定 */
        NO_ACTIVE_BINDING,
        /** 数据冲突：同一设备存在多个不同 VIN 的 active 绑定（不返回 VIN） */
        BINDING_CONFLICT,
        /** 依赖不可用（超时/异常，fail-closed） */
        UNAVAILABLE
    }

    private State state;
    /** 车架号：仅 BOUND 时返回 */
    private String vin;
    /** 绑定事实聚合摘要：仅 BOUND 时返回 */
    private String factRef;
    /** 绑定事实最后更新时间（UTC） */
    private Instant updatedAt;

    /**
     * 依赖不可用结论。
     */
    public static VehicleBindingFact unavailable() {
        return VehicleBindingFact.builder().state(State.UNAVAILABLE).build();
    }
}
