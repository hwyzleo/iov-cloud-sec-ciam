package net.hwyz.iov.cloud.sec.ciam.service.domain.gateway;

/**
 * 设备→VIN 只读查询端口（SEC-CIAM-DSN-CR-005 §10.1/§10.7，D005-07）。
 * <p>
 * EDD-VMD 是 device→VIN 绑定事实的权威：CIAM 只读查询，不建立/修改绑定，
 * 不缓存长期映射；无绑定与冲突均返回明确状态，不以空成功或 404 表达。
 */
public interface VehicleBindingResolver {

    /**
     * 查询设备当前绑定的车辆。
     *
     * @param deviceId       设备序列号（= 绑定事实 sn）
     * @param deviceCategory 设备类别（IVI）
     * @return 三态绑定结论；依赖不可用时返回 {@link VehicleBindingFact#unavailable()}
     */
    VehicleBindingFact resolve(String deviceId, String deviceCategory);
}
