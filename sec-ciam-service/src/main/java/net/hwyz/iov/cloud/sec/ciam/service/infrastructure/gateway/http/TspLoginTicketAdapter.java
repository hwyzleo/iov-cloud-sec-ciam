package net.hwyz.iov.cloud.sec.ciam.service.infrastructure.gateway.http;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import feign.FeignException;
import feign.Response;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.hwyz.iov.cloud.sec.ciam.service.domain.gateway.LoginTicketConsumer;
import net.hwyz.iov.cloud.sec.ciam.service.domain.gateway.LoginTicketFact;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.gateway.http.vo.ConsumeLoginTicketRequest;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;

/**
 * TSP 登录票据消费适配器（SEC-CIAM-DSN-CR-006 D006-02）。
 * <p>
 * 只做契约映射与失败语义转换：
 * <ul>
 *   <li>TSP 明确拒绝（401115/401116/401117）→ 对应失败状态，原样透传；</li>
 *   <li>超时、5xx、空响应、字段缺失、无法解析 → {@code UNAVAILABLE}（fail-closed），
 *       不重试签发、不本地降级；</li>
 *   <li>日志只记录结论与原因码，不记录票据原值、账号或完整 VIN。</li>
 * </ul>
 * 已对账 TSP 实现（IOV-TSP-DSN-CR-019，2026-11-22 提交 05e2811）：成功响应为
 * {@code ApiResponse<ConsumeLoginTicketResult>}（{@code data} 字段名随 TSP 序列化策略，适配器同时兼容
 * snake_case 与 camelCase）；票据错误 401115/401116/401117；限流 701003 按可重试的 701336 处理。
 * 注意：TSP 的 {@code relationId} 在绑定操作缺少结果关系时可空，CIAM 按 D006-02
 * “四要素齐备”要求 fail-closed（701336）。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TspLoginTicketAdapter implements LoginTicketConsumer {

    /** TSP 错误码：票据不可用（不存在/状态非 ISSUED/车辆不匹配/登录已完成） */
    static final String TSP_CODE_TICKET_INVALID = "401115";
    /** TSP 错误码：票据已消费 */
    static final String TSP_CODE_TICKET_CONSUMED = "401116";
    /** TSP 错误码：票据已过期 */
    static final String TSP_CODE_TICKET_EXPIRED = "401117";
    /** 框架成功码 */
    private static final String SUCCESS_CODE = "000000";

    private final TspLoginTicketService tspLoginTicketService;
    private final ObjectMapper objectMapper;

    @Override
    public LoginTicketFact consume(String ticket) {
        try {
            Response response = tspLoginTicketService.consume(
                    ConsumeLoginTicketRequest.builder().ticket(ticket).build());
            if (response == null || response.body() == null) {
                log.error("[TSP] 登录票据消费返回空响应，fail-closed");
                return LoginTicketFact.unavailable();
            }
            String body = readBody(response);
            if (body == null || body.isBlank()) {
                log.error("[TSP] 登录票据消费响应体为空，fail-closed");
                return LoginTicketFact.unavailable();
            }
            LoginTicketFact fact = parse(body);
            log.info("[TSP] 登录票据消费结论 state={}", fact.getState());
            return fact;
        } catch (FeignException e) {
            // 依赖异常/超时/非 2xx 一律 fail-closed，不降级放行
            log.error("[TSP] 登录票据消费失败 status={}，fail-closed", e.status());
            return LoginTicketFact.unavailable();
        } catch (RuntimeException e) {
            log.error("[TSP] 登录票据消费异常 err={}，fail-closed", e.getClass().getSimpleName());
            return LoginTicketFact.unavailable();
        }
    }

    private String readBody(Response response) {
        try (InputStream in = response.body().asInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            log.error("[TSP] 登录票据消费响应读取失败 err={}", e.getClass().getSimpleName());
            return null;
        }
    }

    /**
     * 解析响应：兼容框架 {@code ApiResponse} 信封（code/message/data）与裸对象两种形态。
     */
    private LoginTicketFact parse(String body) {
        JsonNode root;
        try {
            root = objectMapper.readTree(body);
        } catch (Exception e) {
            log.error("[TSP] 登录票据消费响应无法解析，fail-closed err={}", e.getClass().getSimpleName());
            return LoginTicketFact.unavailable();
        }
        if (root == null || !root.isObject()) {
            return LoginTicketFact.unavailable();
        }

        String code = root.path("code").isTextual() ? root.path("code").asText() : null;
        if (code != null && !SUCCESS_CODE.equals(code)) {
            return switch (code) {
                case TSP_CODE_TICKET_INVALID -> LoginTicketFact.rejected(LoginTicketFact.State.INVALID);
                case TSP_CODE_TICKET_CONSUMED -> LoginTicketFact.rejected(LoginTicketFact.State.ALREADY_CONSUMED);
                case TSP_CODE_TICKET_EXPIRED -> LoginTicketFact.rejected(LoginTicketFact.State.EXPIRED);
                default -> {
                    log.error("[TSP] 登录票据消费返回未预期错误码 code={}，fail-closed", code);
                    yield LoginTicketFact.unavailable();
                }
            };
        }

        JsonNode payload = root.path("data").isObject() ? root.path("data") : root;
        String accountId = text(payload, "account_id", "accountId");
        String vin = text(payload, "vin");
        String sessionId = text(payload, "session_id", "sessionId");
        String bindingOperationId = text(payload, "binding_operation_id", "bindingOperationId");
        String relationId = text(payload, "relation_id", "relationId");
        if (isBlank(accountId) || isBlank(vin) || isBlank(sessionId)
                || isBlank(bindingOperationId) || isBlank(relationId)) {
            log.error("[TSP] 登录票据消费响应缺少必要绑定事实，fail-closed");
            return LoginTicketFact.unavailable();
        }

        return LoginTicketFact.builder()
                .state(LoginTicketFact.State.CONSUMED)
                .accountId(accountId)
                .vin(vin)
                .sessionId(sessionId)
                .bindingOperationId(bindingOperationId)
                .relationId(relationId)
                .expiresAt(readInstant(payload, "expires_at", "expiresAt"))
                .build();
    }

    private static String text(JsonNode node, String... names) {
        for (String name : names) {
            JsonNode value = node.path(name);
            if (value.isTextual() && !value.asText().isBlank()) {
                return value.asText();
            }
        }
        return null;
    }

    private static Instant readInstant(JsonNode node, String... names) {
        String value = text(node, names);
        if (value == null) {
            return null;
        }
        try {
            return Instant.parse(value);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
