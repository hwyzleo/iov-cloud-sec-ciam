package net.hwyz.iov.cloud.sec.ciam.service.infrastructure.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 绑定解除撤销配置属性（SEC-CIAM-DSN-CR-007 D007-01/D007-02）。
 * <p>
 * 配置契约：
 * <pre>
 * ciam:
 *   ivi-user-session:
 *     allowed-callers: ${CIAM_IVI_USER_SESSION_CALLERS:iov-tsp}
 *     client-type: IVI
 * </pre>
 * 仅受信服务（默认 TSP）可调用
 * {@code POST /api/service/ivi-user-session/v1/revoke-binding}；
 * 调用方身份取框架 Feign 自动写入的 {@code X-Caller-Service}，不取请求体自报。
 * <p>
 * 本 CR 无 DDL、无新 Topic、无功能开关：接口按“暗部署 + TSP 侧停止调用/重试”回滚（§7）。
 */
@Data
@Component
@ConfigurationProperties(prefix = "ciam.ivi-user-session")
public class CiamIviUserSessionProperties {

    /** 获准调用绑定撤销服务接口的受信调用方（X-Caller-Service allowlist） */
    private List<String> allowedCallers = new ArrayList<>(List.of("iov-tsp"));

    /** 目标会话的客户端类型（车机用户会话固定 IVI） */
    private String clientType = "IVI";

    /**
     * 返回去除空白后的调用方允许清单，避免空配置被当作合法调用方。
     */
    public List<String> effectiveAllowedCallers() {
        if (allowedCallers == null) {
            return List.of();
        }
        return allowedCallers.stream()
                .filter(caller -> caller != null && !caller.isBlank())
                .map(String::trim)
                .toList();
    }

    /** 目标会话客户端类型，空配置时回落到固定 IVI */
    public String effectiveClientType() {
        return clientType == null || clientType.isBlank() ? "IVI" : clientType.trim();
    }
}
