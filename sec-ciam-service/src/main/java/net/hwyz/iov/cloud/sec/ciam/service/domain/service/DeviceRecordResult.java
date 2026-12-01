package net.hwyz.iov.cloud.sec.ciam.service.domain.service;

/**
 * 设备记录结果（SEC-CIAM-DSN-CR-009 D009-06）。
 * <p>
 * 应用层据此编排“旧账号在该设备上的手机凭证收敛”，领域层只负责当前归属规则；
 * Controller 不感知该结果。
 *
 * @param deviceId         设备业务唯一标识（入参缺失时为生成值）
 * @param ownershipChanged 是否发生跨账号归属转移
 * @param formerUserId     转移前归属账号（未转移时为 {@code null}）
 */
public record DeviceRecordResult(String deviceId, boolean ownershipChanged, String formerUserId) {
}
