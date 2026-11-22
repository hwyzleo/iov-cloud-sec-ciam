package net.hwyz.iov.cloud.sec.ciam.service.infrastructure.gateway.http;

import feign.Response;
import net.hwyz.iov.cloud.framework.common.constant.ServiceNameConstants;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.gateway.http.vo.ConsumeLoginTicketRequest;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

/**
 * TSP 登录票据消费 Feign 契约（SEC-CIAM-DSN-CR-006 D006-02，配套 IOV-TSP-DSN-CR-019 D019-03）。
 * <p>
 * canonical 端点：{@code POST /api/service/activation/v1/login-ticket/consume}，
 * 请求 {@code {ticket}}，响应 {@code {accountId, vin, sessionId, bindingOperationId, relationId, expiresAt}}。
 * <p>
 * 说明（CIAM 侧实现口径，已对账 TSP 实现 2026-11-22 提交 05e2811）：
 * <ul>
 *   <li>TSP 端点与本题契约一致：{@code ServiceActivationTicketController#consume}，
 *       返回 {@code ApiResponse<ConsumeLoginTicketResult>}（信封 {@code code/message/data}，成功码 {@code 000000}）；</li>
 *   <li>TSP 票据错误码：401115 不可用 / 401116 已消费 / 401117 已过期；限流 701003；</li>
 *   <li>TSP 侧不校验调用方白名单，未携带 {@code X-Caller-Service} 时按配置的消费方 {@code sec-ciam} 落审计；</li>
 *   <li>{@code iov-tsp-api} 新增的 ticket VO 尚未发布到制品库，故 CIAM 仍本地声明 VO 并返回原始
 *       {@link Response}，由 {@link TspLoginTicketAdapter} 解析（兼容信封与裸对象、snake_case 与 camelCase）。
 *       TSP 发布 {@code iov-tsp-api} 后可按正式 VO 替换解析实现，端点与语义不变。</li>
 * </ul>
 */
@FeignClient(contextId = "tspLoginTicketService", value = ServiceNameConstants.IOV_TSP,
        path = "/api/service/activation/v1/login-ticket")
public interface TspLoginTicketService {

    /**
     * 消费一次性登录票据（仅 CIAM 消费）。
     *
     * @param request 票据消费请求
     * @return 原始响应（由适配器解析与映射失败语义）
     */
    @PostMapping("/consume")
    Response consume(@RequestBody ConsumeLoginTicketRequest request);
}
