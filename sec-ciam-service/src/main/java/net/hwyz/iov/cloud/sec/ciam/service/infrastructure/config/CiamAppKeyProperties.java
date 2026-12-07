package net.hwyz.iov.cloud.sec.ciam.service.infrastructure.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * APP 请求签名 AppKey 配置属性（SEC-CIAM-DSN-CR-010 §15.3/§15.4/§15.10）。
 * <p>
 * 配置契约：
 * <pre>
 * ciam:
 *   app-key:
 *     enabled: ${CIAM_APP_KEY_ENABLED:false}
 *     secret-ttl: PT168H            # 默认 7 天，可配 7~30 天，越界拒绝启动
 *     mobile-client-type: MOBILE
 *     allowed-query-callers: edd-sgw
 *     allowed-revoke-callers: edd-mpt
 *     openbao:
 *       address: ${CIAM_APP_KEY_OPENBAO_ADDRESS:}
 *       token: ${CIAM_APP_KEY_OPENBAO_TOKEN:}
 *       transit-key: ${CIAM_APP_KEY_OPENBAO_TRANSIT_KEY:}
 *       connect-timeout: 500ms
 *       read-timeout: 1s
 * </pre>
 * 开关默认关闭：OpenBao 地址/令牌由目标环境统一提供，代码不硬编码；
 * 关闭时签发/轮换/查询/吊销统一按 {@code 701342 APP_KEY_KMS_UNAVAILABLE} fail-closed 处理，
 * 已签发 AppKey 与密文保留（回滚不恢复已吊销/已轮换 Secret）。
 * <p>
 * OpenBao 令牌只允许经环境变量/密钥系统注入，不写入日志、异常、审计或指标。
 */
@Data
@Component
@ConfigurationProperties(prefix = "ciam.app-key")
public class CiamAppKeyProperties {

    /** Secret TTL 下限：7 天（§15.10 定稿） */
    public static final Duration MIN_SECRET_TTL = Duration.ofDays(7);

    /** Secret TTL 上限：30 天（§15.10 定稿） */
    public static final Duration MAX_SECRET_TTL = Duration.ofDays(30);

    /** AppId 前缀（app_ + 32 位十六进制随机） */
    public static final String APP_ID_PREFIX = "app_";

    /** 功能开关：关闭时四个能力统一拒绝，不半启用 */
    private boolean enabled = false;

    /** Secret 有效期（默认 7 天，可配 7~30 天） */
    private Duration secretTtl = Duration.ofHours(168);

    /** 签发要求的终端类型（固定 MOBILE，取认证上下文而非请求体自报） */
    private String mobileClientType = "MOBILE";

    /** 获准按 AppId 查询当前活跃 Secret 的受信调用方（X-Caller-Service allowlist） */
    private List<String> allowedQueryCallers = new ArrayList<>(List.of("edd-sgw"));

    /** 获准吊销 AppKey 的受信调用方（X-Caller-Service allowlist） */
    private List<String> allowedRevokeCallers = new ArrayList<>(List.of("edd-mpt"));

    /** OpenBao Transit 托管参数（由目标环境统一提供） */
    private OpenBao openbao = new OpenBao();

    /** 设备指纹最大长度（与 ciam_app_key.device_fingerprint 列宽一致） */
    private int deviceFingerprintMaxLength = 128;

    /** 吊销原因最大长度（与 ciam_app_key.revoke_reason 列宽一致） */
    private int revokeReasonMaxLength = 64;

    @Data
    public static class OpenBao {

        /** OpenBao 地址（含协议与端口），为空时签发/查询 fail-closed */
        private String address;

        /** 访问令牌（仅经密钥系统注入，不落日志/异常/审计） */
        private String token;

        /** Transit 引擎中的密钥名（transit-key） */
        private String transitKey = "ciam-app-secret";

        /** Transit 数据路径挂载点 */
        private String transitMount = "transit";

        /** 连接超时 */
        private Duration connectTimeout = Duration.ofMillis(500);

        /** 读取超时 */
        private Duration readTimeout = Duration.ofSeconds(1);
    }

    /**
     * 返回去除空白后的查询调用方允许清单，避免空配置被当作合法调用方。
     */
    public List<String> effectiveQueryCallers() {
        return normalize(allowedQueryCallers);
    }

    /**
     * 返回去除空白后的吊销调用方允许清单。
     */
    public List<String> effectiveRevokeCallers() {
        return normalize(allowedRevokeCallers);
    }

    /**
     * 判断调用方是否获准按 AppId 查询 Secret。
     */
    public boolean isAllowedQueryCaller(String caller) {
        return matches(effectiveQueryCallers(), caller);
    }

    /**
     * 判断调用方是否获准吊销 AppKey。
     */
    public boolean isAllowedRevokeCaller(String caller) {
        return matches(effectiveRevokeCallers(), caller);
    }

    /**
     * 签发要求的终端类型，空配置回落固定 MOBILE。
     */
    public String effectiveMobileClientType() {
        return mobileClientType == null || mobileClientType.isBlank()
                ? "MOBILE" : mobileClientType.trim();
    }

    /**
     * Secret TTL 是否落在 7~30 天区间内（越界拒绝启动/就绪）。
     */
    public boolean isSecretTtlWithinBounds() {
        Duration ttl = secretTtl;
        return ttl != null && !ttl.isNegative() && !ttl.isZero()
                && ttl.compareTo(MIN_SECRET_TTL) >= 0 && ttl.compareTo(MAX_SECRET_TTL) <= 0;
    }

    /**
     * OpenBao 三项参数是否齐备（缺一即视为未配置，启用时必须 fail-fast）。
     */
    public boolean isOpenBaoConfigured() {
        OpenBao config = openbao;
        return config != null
                && config.getAddress() != null && !config.getAddress().isBlank()
                && config.getToken() != null && !config.getToken().isBlank()
                && config.getTransitKey() != null && !config.getTransitKey().isBlank();
    }

    private static List<String> normalize(List<String> callers) {
        if (callers == null) {
            return List.of();
        }
        return callers.stream()
                .filter(caller -> caller != null && !caller.isBlank())
                .map(String::trim)
                .toList();
    }

    private static boolean matches(List<String> callers, String caller) {
        return caller != null && !caller.isBlank() && callers.contains(caller.trim());
    }
}
