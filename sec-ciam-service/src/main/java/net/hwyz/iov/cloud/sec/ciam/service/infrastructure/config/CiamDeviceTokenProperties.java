package net.hwyz.iov.cloud.sec.ciam.service.infrastructure.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * IVI 车机设备身份令牌配置属性（SEC-CIAM-DSN-CR-005 §10.6）。
 * <p>
 * 配置契约：
 * <pre>
 * ciam:
 *   device-token:
 *     enabled: ${CIAM_DEVICE_TOKEN_ENABLED:true}
 *     grant-type: urn:openiov:params:oauth:grant-type:device-identity
 *     client-type: IVI
 *     allowed-client-ids: ${CIAM_DEVICE_TOKEN_CLIENT_IDS:ivi-capp}
 *     device-scopes: vehicle.activation,vehicle.privacy.report
 *     token-ttl: PT15M
 *     renew-before: PT5M
 *     rate-limit:
 *       per-device-per-minute: 12
 * </pre>
 * 外部依赖超时不在本类声明：Feign 超时按 contextId（{@code viamDeviceProofService}、
 * {@code vehiclePartBindingService}）在 {@code spring.cloud.openfeign.client.config} 配置，
 * 连接 500ms / 读取 1s（§10.6）。
 * <p>
 * {@code enabled=false} 时该 grant 统一返回 {@code DEVICE_GRANT_NOT_ALLOWED}，
 * 不影响既有四类 grant；配置仅启动生效。
 */
@Data
@Component
@ConfigurationProperties(prefix = "ciam.device-token")
public class CiamDeviceTokenProperties {

    /** 功能开关：关闭时设备身份 grant 统一拒绝，不半启用 */
    private boolean enabled = true;

    /** 设备身份专用 grant 类型 */
    private String grantType = "urn:openiov:params:oauth:grant-type:device-identity";

    /**
     * 设备令牌 client_type 声明（固定 IVI）。
     * <p>
     * {@code ciam_oauth_client.client_type} 语义为 public/confidential/internal，
     * 不承载终端类型，故终端类型由服务端配置固定，不接受请求体自报。
     */
    private String clientType = "IVI";

    /** 获准使用设备身份 grant 的 OAuth 客户端标识允许清单 */
    private List<String> allowedClientIds = new ArrayList<>(List.of("ivi-capp"));

    /** 设备令牌允许申请的 scope 目录（账号级 scope 一律拒绝） */
    private List<String> deviceScopes = new ArrayList<>(
            List.of("vehicle.activation", "vehicle.privacy.report"));

    /** 设备令牌有效期（短 TTL，无 refresh_token） */
    private Duration tokenTtl = Duration.ofMinutes(15);

    /** 建议续期窗口（剩余寿命进入该窗口时车机重新证明） */
    private Duration renewBefore = Duration.ofMinutes(5);

    /** 限流策略 */
    private RateLimit rateLimit = new RateLimit();

    /** 受信撤销调用方策略 */
    private Revoke revoke = new Revoke();

    @Data
    public static class RateLimit {

        /** 单设备（device_id + client_id）每分钟签发/续期次数上限 */
        private int perDevicePerMinute = 12;
    }

    @Data
    public static class Revoke {

        /** 获准调用设备会话撤销接口的调用方服务名（X-Caller-Service） */
        private List<String> allowedCallers = new ArrayList<>(List.of("sec-viam"));
    }

    /**
     * 返回去除空白后的撤销调用方 allowlist。
     */
    public List<String> revokeAllowedCallers() {
        if (revoke == null || revoke.getAllowedCallers() == null) {
            return List.of();
        }
        return revoke.getAllowedCallers().stream()
                .filter(caller -> caller != null && !caller.isBlank())
                .map(String::trim)
                .toList();
    }

    /**
     * 返回去除空白后的客户端允许清单，避免空配置被当作合法 clientId。
     */
    public List<String> effectiveAllowedClientIds() {
        if (allowedClientIds == null) {
            return List.of();
        }
        return allowedClientIds.stream()
                .filter(id -> id != null && !id.isBlank())
                .map(String::trim)
                .toList();
    }

    /**
     * 返回去除空白后的设备 scope 目录。
     */
    public List<String> effectiveDeviceScopes() {
        if (deviceScopes == null) {
            return List.of();
        }
        return deviceScopes.stream()
                .filter(scope -> scope != null && !scope.isBlank())
                .map(String::trim)
                .toList();
    }

    /**
     * 设备令牌有效期（秒），配置为 0 或负数时按设计默认 15 分钟处理。
     */
    public int tokenTtlSeconds() {
        long seconds = tokenTtl == null ? 0 : tokenTtl.getSeconds();
        return seconds > 0 ? (int) seconds : (int) Duration.ofMinutes(15).getSeconds();
    }

    /**
     * grant 类型，空配置时回落到设计默认值。
     */
    public String effectiveGrantType() {
        return grantType == null || grantType.isBlank()
                ? "urn:openiov:params:oauth:grant-type:device-identity" : grantType.trim();
    }

    /**
     * 设备令牌 client_type，空配置时回落到固定 IVI。
     */
    public String effectiveClientType() {
        return clientType == null || clientType.isBlank() ? "IVI" : clientType.trim();
    }
}
