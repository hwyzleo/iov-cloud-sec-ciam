package net.hwyz.iov.cloud.sec.ciam.service.infrastructure.cache;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.hwyz.iov.cloud.sec.ciam.service.domain.gateway.DeviceTokenRateLimiter;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.config.CiamDeviceTokenProperties;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

/**
 * 基于 Redis 固定窗口的设备令牌签发限流（SEC-CIAM-DSN-CR-005 §10.8）。
 * <p>
 * 维度 {@code device_id + client_id}，窗口 60 秒，默认配额 12 次/分钟。
 * 依赖不可用按 fail-closed 处理（拒绝签发），不放行。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RedisDeviceTokenRateLimiter implements DeviceTokenRateLimiter {

    /** 键前缀，与验证码、头像上传键空间隔离 */
    static final String KEY_PREFIX = "ciam:device-token:rate:";
    /** 窗口长度（秒） */
    static final long WINDOW_SECONDS = 60L;

    private final StringRedisTemplate redisTemplate;
    private final CiamDeviceTokenProperties properties;

    @Override
    public Result tryAcquire(String deviceId, String clientId) {
        int limit = properties.getRateLimit().getPerDevicePerMinute();
        if (limit <= 0) {
            // 配置为 0/负数视为未启用限流
            return Result.ALLOWED;
        }
        String key = KEY_PREFIX + clientId + ":" + deviceId;
        try {
            Long count = redisTemplate.opsForValue().increment(key);
            if (count == null) {
                log.error("[device-token] 限流计数返回空，fail-closed");
                return Result.UNAVAILABLE;
            }
            if (count == 1L) {
                redisTemplate.expire(key, WINDOW_SECONDS, TimeUnit.SECONDS);
            }
            if (count > limit) {
                log.warn("[device-token] 设备令牌签发限流命中 clientId={} limit={}", clientId, limit);
                return Result.LIMITED;
            }
            return Result.ALLOWED;
        } catch (RuntimeException e) {
            log.error("[device-token] 限流依赖不可用，fail-closed err={}", e.getClass().getSimpleName());
            return Result.UNAVAILABLE;
        }
    }
}
