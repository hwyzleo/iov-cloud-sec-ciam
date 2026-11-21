package net.hwyz.iov.cloud.sec.ciam.service.domain.gateway;

/**
 * 设备令牌签发限流端口（SEC-CIAM-DSN-CR-005 §10.8，FR-005-12）。
 * <p>
 * 维度为 {@code device_id + client_id}，防止证明爆破与会话耗尽。
 * 依赖不可用时按 fail-closed 处理（拒绝签发），不放行。
 */
public interface DeviceTokenRateLimiter {

    /**
     * 限流判定结果。
     */
    enum Result {
        /** 放行 */
        ALLOWED,
        /** 超出配额（701003） */
        LIMITED,
        /** 限流依赖不可用（fail-closed，701326） */
        UNAVAILABLE
    }

    /**
     * 尝试获取一次签发/续期配额。
     *
     * @param deviceId 设备标识
     * @param clientId 客户端标识
     * @return 判定结果
     */
    Result tryAcquire(String deviceId, String clientId);
}
