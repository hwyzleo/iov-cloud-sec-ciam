package net.hwyz.iov.cloud.sec.ciam.service.infrastructure.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * 车机绑定票据换用户令牌配置属性（SEC-CIAM-DSN-CR-006 D006-01/D006-03/D006-07）。
 * <p>
 * 配置契约：
 * <pre>
 * ciam:
 *   binding-ticket:
 *     enabled: ${CIAM_BINDING_TICKET_ENABLED:false}
 *     grant-type: urn:openiov:params:oauth:grant-type:binding-ticket
 *     client-type: IVI
 *     allowed-client-ids: ${CIAM_BINDING_TICKET_CLIENT_IDS:ivi-capp}
 *     user-scopes: ivi.user.session
 *     access-ttl: PT60M
 *     refresh-ttl: P30D
 * </pre>
 * 外部依赖超时不在本类声明：票据消费的 Feign 超时按 contextId {@code tspLoginTicketService}
 * 在 {@code spring.cloud.openfeign.client.config} 配置（连接 500ms / 读取 1s）。
 * <p>
 * {@code enabled=false}（默认）时该 grant 统一返回 {@code DEVICE_GRANT_NOT_ALLOWED}，
 * 不影响 device-identity grant 与既有四类 grant；配置仅启动生效。
 */
@Data
@Component
@ConfigurationProperties(prefix = "ciam.binding-ticket")
public class CiamBindingTicketProperties {

    /** 功能开关：关闭时绑定票据 grant 统一拒绝，不半启用 */
    private boolean enabled = false;

    /** 绑定票据专用 grant 类型 */
    private String grantType = "urn:openiov:params:oauth:grant-type:binding-ticket";

    /** 车机用户令牌 client_type 声明（固定 IVI，不接受请求体自报） */
    private String clientType = "IVI";

    /** 获准使用绑定票据 grant 的 OAuth 客户端标识允许清单 */
    private List<String> allowedClientIds = new ArrayList<>(List.of("ivi-capp"));

    /**
     * 车机用户令牌允许的最小 scope 目录。
     * <p>
     * 签发时取“本目录 ∩ 客户端已登记 scope”（V13 为 ivi-capp 登记 {@code ivi.user.session}），
     * 交集为空则拒绝，不隐式放大授权（D006-03：账号级敏感 scope 一律不下发）。
     */
    private List<String> userScopes = new ArrayList<>(List.of("ivi.user.session"));

    /** 用户 access token 有效期（默认 60 分钟） */
    private Duration accessTtl = Duration.ofMinutes(60);

    /** 设备绑定 refresh token 有效期（默认 30 天），同时作为 IVI 用户会话绝对到期边界 */
    private Duration refreshTtl = Duration.ofDays(30);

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
     * 返回去除空白后的车机用户 scope 目录。
     */
    public List<String> effectiveUserScopes() {
        if (userScopes == null) {
            return List.of();
        }
        return userScopes.stream()
                .filter(scope -> scope != null && !scope.isBlank())
                .map(String::trim)
                .toList();
    }

    /** access token 有效期（秒），配置为 0 或负数时按设计默认 60 分钟处理 */
    public int accessTtlSeconds() {
        long seconds = accessTtl == null ? 0 : accessTtl.getSeconds();
        return seconds > 0 ? (int) seconds : (int) Duration.ofMinutes(60).getSeconds();
    }

    /** refresh token 有效期（秒），配置为 0 或负数时按设计默认 30 天处理 */
    public int refreshTtlSeconds() {
        long seconds = refreshTtl == null ? 0 : refreshTtl.getSeconds();
        return seconds > 0 ? (int) Duration.ofDays(30).getSeconds() : (int) Duration.ofDays(30).getSeconds();
    }

    /** grant 类型，空配置时回落到设计默认值 */
    public String effectiveGrantType() {
        return grantType == null || grantType.isBlank()
                ? "urn:openiov:params:oauth:grant-type:binding-ticket" : grantType.trim();
    }

    /** 车机用户令牌 client_type，空配置时回落到固定 IVI */
    public String effectiveClientType() {
        return clientType == null || clientType.isBlank() ? "IVI" : clientType.trim();
    }
}
