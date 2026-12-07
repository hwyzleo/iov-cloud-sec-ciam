package net.hwyz.iov.cloud.sec.ciam.service.domain.service;

import net.hwyz.iov.cloud.framework.common.exception.BusinessException;
import net.hwyz.iov.cloud.sec.ciam.service.common.exception.CiamErrorCode;
import net.hwyz.iov.cloud.sec.ciam.service.domain.enums.AppKeyStatus;
import net.hwyz.iov.cloud.sec.ciam.service.domain.enums.ClientType;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.AppKey;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.config.CiamAppKeyProperties;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.regex.Pattern;

/**
 * AppKey 领域服务（SEC-CIAM-DSN-CR-010 §15.2/§15.4）。
 * <p>
 * 只承载“纯规则”：AppId/Secret 生成、设备指纹与原因的规范化校验、生命周期状态判定、
 * 脱敏与到期计算，不访问仓储、不接触加密实现，便于单元测试穷举断言。
 */
@Service
public class AppKeyDomainService {

    /** AppId：app_ + 32 位小写十六进制随机（§15.10 定稿） */
    private static final int APP_ID_RANDOM_BYTES = 16;

    /** Secret：32 字节高熵随机，Base64URL 无填充编码（43 字符） */
    private static final int SECRET_RANDOM_BYTES = 32;

    /** 设备指纹最小长度 */
    private static final int FINGERPRINT_MIN_LENGTH = 8;

    /** 设备指纹允许字符集：十六进制、UUID、常见厂商摘要格式 */
    private static final Pattern FINGERPRINT_PATTERN = Pattern.compile("^[A-Za-z0-9_:.\\-]+$");

    /** 吊销原因允许字符集（原因码，不接受任意文本） */
    private static final Pattern REVOKE_REASON_PATTERN = Pattern.compile("^[A-Za-z0-9_:.\\-]+$");

    private final SecureRandom secureRandom = new SecureRandom();

    /**
     * 生成全局唯一 AppId（app_ + 32 位小写十六进制）。
     */
    public String newAppId() {
        byte[] bytes = new byte[APP_ID_RANDOM_BYTES];
        secureRandom.nextBytes(bytes);
        return CiamAppKeyProperties.APP_ID_PREFIX + HexFormat.of().formatHex(bytes);
    }

    /**
     * 生成高熵 Secret 明文（32 字节随机 → Base64URL 无填充）。
     * <p>
     * 返回值仅在签发/轮换响应与受信查询的内存窗口内存在，调用方不得落库/落日志。
     */
    public String newSecret() {
        byte[] bytes = new byte[SECRET_RANDOM_BYTES];
        secureRandom.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /**
     * Secret 明文字节（供托管端口加密）。
     */
    public byte[] secretBytes(String secret) {
        return secret.getBytes(java.nio.charset.StandardCharsets.UTF_8);
    }

    /**
     * 规范化并校验 SDK 上报的设备指纹。
     * <p>
     * 指纹仅作审计补充，不覆盖认证会话的 device_id；缺失/超长/非法字符一律 701001。
     *
     * @param fingerprint 原始指纹
     * @param maxLength   列宽上限
     * @return 规范化后的指纹
     * @throws BusinessException 701001
     */
    public String requireFingerprint(String fingerprint, int maxLength) {
        if (fingerprint == null || fingerprint.isBlank()) {
            throw new BusinessException(CiamErrorCode.INVALID_PARAM, "deviceFingerprint 不能为空");
        }
        String normalized = fingerprint.trim();
        if (normalized.length() < FINGERPRINT_MIN_LENGTH) {
            throw new BusinessException(CiamErrorCode.INVALID_PARAM,
                    "deviceFingerprint 长度不得小于 " + FINGERPRINT_MIN_LENGTH);
        }
        if (normalized.length() > maxLength) {
            throw new BusinessException(CiamErrorCode.INVALID_PARAM,
                    "deviceFingerprint 长度不得大于 " + maxLength);
        }
        if (!FINGERPRINT_PATTERN.matcher(normalized).matches()) {
            throw new BusinessException(CiamErrorCode.INVALID_PARAM, "deviceFingerprint 含非法字符");
        }
        return normalized;
    }

    /**
     * 规范化吊销原因码（可空，空取 {@code UNSPECIFIED}）。
     *
     * @param reason    原始原因
     * @param maxLength 列宽上限
     * @return 规范化原因码
     * @throws BusinessException 701001
     */
    public String normalizeRevokeReason(String reason, int maxLength) {
        if (reason == null || reason.isBlank()) {
            return "UNSPECIFIED";
        }
        String normalized = reason.trim();
        if (normalized.length() > maxLength) {
            throw new BusinessException(CiamErrorCode.INVALID_PARAM,
                    "reason 长度不得大于 " + maxLength);
        }
        if (!REVOKE_REASON_PATTERN.matcher(normalized).matches()) {
            throw new BusinessException(CiamErrorCode.INVALID_PARAM, "reason 含非法字符");
        }
        return normalized;
    }

    /**
     * 要求调用方为 MOBILE 活跃终端（取认证上下文，不接受请求体自报）。
     *
     * @param clientType    认证上下文终端类型
     * @param expectedType  配置要求的终端类型
     * @throws BusinessException 701303
     */
    public void requireMobileClient(String clientType, String expectedType) {
        String expected = expectedType == null || expectedType.isBlank()
                ? ClientType.MOBILE.getCode() : expectedType.trim();
        if (clientType == null || !expected.equalsIgnoreCase(clientType.trim())) {
            throw new BusinessException(CiamErrorCode.FORBIDDEN, "仅手机端可签发或轮换 AppKey");
        }
    }

    /**
     * 要求认证上下文齐全（用户/客户端/设备）。
     *
     * @throws BusinessException 701302
     */
    public void requireAuthenticatedContext(String userId, String clientId, String deviceId) {
        if (isBlank(userId) || isBlank(clientId) || isBlank(deviceId)) {
            throw new BusinessException(CiamErrorCode.UNAUTHORIZED, "缺少认证上下文");
        }
    }

    /**
     * 判断 AppKey 是否已到期（无状态判定，仅看 expiresAt）。
     */
    public boolean isExpired(AppKey appKey, Instant now) {
        return appKey == null || appKey.getExpiresAt() == null || !now.isBefore(appKey.getExpiresAt());
    }

    /**
     * 判断 AppKey 是否处于“可用于查询/轮换”的活跃状态（ACTIVE 且未到期）。
     */
    public boolean isUsable(AppKey appKey, Instant now) {
        return appKey != null
                && AppKeyStatus.ACTIVE.getCode().equals(appKey.getStatus())
                && !isExpired(appKey, now);
    }

    /**
     * 是否属于同一所有者（用户 + 客户端 + 设备一致）。
     */
    public boolean isOwner(AppKey appKey, String userId, String clientId, String deviceId) {
        return appKey != null
                && userId != null && userId.equals(appKey.getUserId())
                && clientId != null && clientId.equals(appKey.getClientId())
                && deviceId != null && deviceId.equals(appKey.getDeviceId());
    }

    /**
     * 计算 Secret 到期时刻（签发/轮换同一口径）。
     *
     * @param now 事件时刻（UTC）
     * @param ttl Secret TTL（已通过启动边界校验）
     * @return 到期绝对时刻
     */
    public Instant expiresAt(Instant now, java.time.Duration ttl) {
        return now.plus(ttl);
    }

    /**
     * 标识摘要（管理后台展示用）：保留首尾各 4 位，其余掩码。
     * <p>
     * 过短的标识一律全掩码，避免通过“首尾拼接”还原完整值。
     */
    public String maskIdentifier(String value) {
        if (value == null || value.isBlank()) {
            return "-";
        }
        String trimmed = value.trim();
        if (trimmed.length() <= 8) {
            return "****";
        }
        return trimmed.substring(0, 4) + "****" + trimmed.substring(trimmed.length() - 4);
    }

    /**
     * 指纹摘要：仅暴露长度与首尾各 2 位，供审计/排障关联，不暴露可复用的完整指纹。
     */
    public String fingerprintDigest(String fingerprint) {
        if (fingerprint == null || fingerprint.isBlank()) {
            return "-";
        }
        String trimmed = fingerprint.trim();
        if (trimmed.length() <= 8) {
            return "len=" + trimmed.length();
        }
        return "len=" + trimmed.length() + ",fp=" + trimmed.substring(0, 2)
                + "****" + trimmed.substring(trimmed.length() - 2);
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
