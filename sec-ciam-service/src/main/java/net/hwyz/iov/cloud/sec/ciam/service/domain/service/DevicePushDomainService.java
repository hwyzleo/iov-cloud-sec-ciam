package net.hwyz.iov.cloud.sec.ciam.service.domain.service;

import net.hwyz.iov.cloud.framework.common.exception.BusinessException;
import net.hwyz.iov.cloud.sec.ciam.service.common.exception.CiamErrorCode;
import net.hwyz.iov.cloud.sec.ciam.service.domain.enums.PushChannel;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * 设备推送端点领域规则（SEC-CIAM-DSN-CR-008 D008-02/D008-03/D008-09）。
 * <p>
 * 只承载与存储无关的纯规则：token 长度与清除语义、通道枚举、应用标识一致性、
 * 密文长度兜底与脱敏后缀。加密解密由 {@code FieldEncryptor} 承担，读写由仓储专用方法承担。
 * <p>
 * 约束来源：
 * <ul>
 *   <li>明文 token 最大 128 字节（按 UTF-8 字节判定，保证密文 ≤ 208 个 Base64 字符，列宽 256 足够）；</li>
 *   <li>密文超出列宽一律拒绝，禁止截断；</li>
 *   <li>日志、审计、MPT 最多保留 token 后 4 位，长度不足 4 位返回全掩码。</li>
 * </ul>
 */
@Service
public class DevicePushDomainService {

    /** 推送 token 明文最大字节数（UTF-8） */
    public static final int MAX_TOKEN_BYTES = 128;

    /** 推送 token 密文最大字符数（列宽 VARCHAR(256)） */
    public static final int MAX_CIPHER_CHARS = 256;

    /** 通道原因码最大长度 */
    public static final int MAX_REASON_LENGTH = 64;

    /** 脱敏后缀可暴露的最小 token 长度 */
    public static final int SUFFIX_MIN_LENGTH = 4;

    /** 全掩码输出 */
    private static final String FULL_MASK = "****";

    /**
     * 规范化上报的推送 token。
     * <p>
     * {@code null} 代表字段缺失，必须拒绝（不能把缺失当作清除）；
     * 空白字符串代表 APP 显式清除，返回空串；其余去除首尾空白后校验长度。
     *
     * @param rawPushToken 请求体中的原始 token
     * @return 规范化后的明文 token，空串表示清除
     * @throws BusinessException 字段缺失或超长
     */
    public String normalizePushToken(String rawPushToken) {
        if (rawPushToken == null) {
            throw new BusinessException(CiamErrorCode.INVALID_PARAM, "pushToken 字段必须存在");
        }
        String trimmed = rawPushToken.trim();
        if (trimmed.isEmpty()) {
            return "";
        }
        if (trimmed.getBytes(StandardCharsets.UTF_8).length > MAX_TOKEN_BYTES) {
            throw new BusinessException(CiamErrorCode.INVALID_PARAM,
                    "pushToken 超过 " + MAX_TOKEN_BYTES + " 字节");
        }
        return trimmed;
    }

    /**
     * 校验并规范化推送通道编码。
     *
     * @param rawChannel 请求体中的通道编码
     * @return 受支持的通道枚举
     * @throws BusinessException 字段缺失或枚举非法
     */
    public PushChannel requireChannel(String rawChannel) {
        if (rawChannel == null || rawChannel.isBlank()) {
            throw new BusinessException(CiamErrorCode.INVALID_PARAM, "channel 字段必须存在");
        }
        String normalized = rawChannel.trim().toUpperCase(Locale.ROOT);
        return PushChannel.fromCode(normalized)
                .orElseThrow(() -> new BusinessException(CiamErrorCode.INVALID_PARAM,
                        "channel 不在允许的推送通道枚举内"));
    }

    /**
     * 校验上报的推送应用标识。
     * <p>
     * appId 必须同时等于认证客户端与设备登记的客户端：前者防止跨客户端冒用会话，
     * 后者防止把 token 挂到别的客户端设备行上。
     *
     * @param rawAppId           请求体 appId
     * @param authenticatedClientId 认证上下文 client_id
     * @param deviceClientId     设备登记的 client_id（历史数据可能为空）
     * @return 规范化后的 appId
     * @throws BusinessException 字段缺失或与客户端/设备登记不一致
     */
    public String requireAppId(String rawAppId, String authenticatedClientId, String deviceClientId) {
        if (rawAppId == null || rawAppId.isBlank()) {
            throw new BusinessException(CiamErrorCode.INVALID_PARAM, "appId 字段必须存在");
        }
        String appId = rawAppId.trim();
        if (authenticatedClientId == null || authenticatedClientId.isBlank()
                || !appId.equals(authenticatedClientId.trim())) {
            throw new BusinessException(CiamErrorCode.FORBIDDEN, "appId 与认证客户端不一致");
        }
        if (deviceClientId != null && !deviceClientId.isBlank()
                && !appId.equals(deviceClientId.trim())) {
            throw new BusinessException(CiamErrorCode.FORBIDDEN, "appId 与设备登记客户端不一致");
        }
        return appId;
    }

    /**
     * 校验加密后的密文长度（禁止截断落库）。
     *
     * @param ciphertext Base64 密文
     * @throws BusinessException 密文为空或超出列宽
     */
    public void requireCipherFits(String ciphertext) {
        if (ciphertext == null || ciphertext.isBlank()) {
            throw new BusinessException(CiamErrorCode.INTERNAL_ERROR, "推送 token 加密结果为空");
        }
        if (ciphertext.length() > MAX_CIPHER_CHARS) {
            throw new BusinessException(CiamErrorCode.INVALID_PARAM,
                    "pushToken 密文超过 " + MAX_CIPHER_CHARS + " 字符");
        }
    }

    /**
     * 校验失效回写的原因码（仅长度受限，不参与业务分支）。
     *
     * @param rawReason 原因码
     * @return 规范化后的原因码，可空
     * @throws BusinessException 超长
     */
    public String validateReason(String rawReason) {
        if (rawReason == null) {
            return null;
        }
        String reason = rawReason.trim();
        if (reason.length() > MAX_REASON_LENGTH) {
            throw new BusinessException(CiamErrorCode.INVALID_PARAM,
                    "reason 长度不能超过 " + MAX_REASON_LENGTH);
        }
        return reason.isEmpty() ? null : reason;
    }

    /**
     * 生成用于日志/审计/MPT 的脱敏 token 后缀。
     *
     * @param plainToken 明文 token（可为空）
     * @return 未配置返回 {@code null}；长度不足 4 位返回全掩码；否则返回后 4 位
     */
    public String suffixOf(String plainToken) {
        if (plainToken == null || plainToken.isBlank()) {
            return null;
        }
        if (plainToken.length() < SUFFIX_MIN_LENGTH) {
            return FULL_MASK;
        }
        return plainToken.substring(plainToken.length() - SUFFIX_MIN_LENGTH);
    }

    /**
     * 生成用于日志的脱敏设备标识（仅保留首尾片段，避免完整设备号入日志）。
     *
     * @param deviceId 设备业务唯一标识
     * @return 脱敏结果
     */
    public String maskDeviceId(String deviceId) {
        if (deviceId == null || deviceId.isBlank()) {
            return "-";
        }
        String trimmed = deviceId.trim();
        if (trimmed.length() <= 6) {
            return "***";
        }
        return trimmed.substring(0, 3) + "***" + trimmed.substring(trimmed.length() - 3);
    }
}
