package net.hwyz.iov.cloud.sec.ciam.service.bindingticket;

import com.fasterxml.jackson.databind.ObjectMapper;
import feign.FeignException;
import feign.Request;
import feign.Response;
import net.hwyz.iov.cloud.sec.ciam.service.domain.gateway.LoginTicketFact;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.gateway.http.TspLoginTicketAdapter;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.gateway.http.TspLoginTicketService;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.gateway.http.vo.ConsumeLoginTicketRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * TSP 登录票据消费适配器测试（SEC-CIAM-DSN-CR-006 D006-02/D006-06，A006-06）。
 * <p>
 * 断言：成功消费解析四要素绑定事实；TSP 明确拒绝映射 701332/701333/701334；
 * 超时、5xx、空响应、字段缺失、未知错误码一律 fail-closed（对应 701336）。
 */
class TspLoginTicketAdapterTest {

    private TspLoginTicketService feignClient;
    private TspLoginTicketAdapter adapter;

    @BeforeEach
    void setUp() {
        feignClient = mock(TspLoginTicketService.class);
        adapter = new TspLoginTicketAdapter(feignClient, new ObjectMapper());
    }

    private static Response response(int status, String body) {
        Request request = Request.create(Request.HttpMethod.POST, "/api/service/activation/v1/login-ticket/consume",
                Map.of(), new byte[0], StandardCharsets.UTF_8, null);
        Response.Builder builder = Response.builder()
                .status(status)
                .reason("reason")
                .request(request)
                .headers(Map.of());
        if (body != null) {
            builder.body(body, StandardCharsets.UTF_8);
        }
        return builder.build();
    }

    private static String successBody() {
        return """
                {
                  "code": "000000",
                  "data": {
                    "account_id": "user-001",
                    "vin": "LSVAA1234567890AB",
                    "session_id": "activation-session-1",
                    "binding_operation_id": "binding-op-1",
                    "relation_id": "relation-1",
                    "expires_at": "2026-11-22T10:03:00Z"
                  }
                }
                """;
    }

    @Test
    @DisplayName("成功消费（ApiResponse 信封）→ CONSUMED + 四要素绑定事实")
    void consumeEnvelope() {
        when(feignClient.consume(any(ConsumeLoginTicketRequest.class)))
                .thenReturn(response(200, successBody()));

        LoginTicketFact fact = adapter.consume("ticket-raw");

        assertEquals(LoginTicketFact.State.CONSUMED, fact.getState());
        assertEquals("user-001", fact.getAccountId());
        assertEquals("LSVAA1234567890AB", fact.getVin());
        assertEquals("activation-session-1", fact.getSessionId());
        assertEquals("binding-op-1", fact.getBindingOperationId());
        assertEquals("relation-1", fact.getRelationId());
        assertNotNull(fact.getExpiresAt());
    }

    @Test
    @DisplayName("成功消费（裸对象响应）→ CONSUMED（兼容 TSP 直接返回 VO）")
    void consumeBareObject() {
        when(feignClient.consume(any(ConsumeLoginTicketRequest.class))).thenReturn(response(200, """
                {
                  "accountId": "user-001",
                  "vin": "LSVAA1234567890AB",
                  "sessionId": "activation-session-1",
                  "bindingOperationId": "binding-op-1",
                  "relationId": "relation-1"
                }
                """));

        LoginTicketFact fact = adapter.consume("ticket-raw");

        assertEquals(LoginTicketFact.State.CONSUMED, fact.getState());
        assertEquals("relation-1", fact.getRelationId());
    }

    @Test
    @DisplayName("契约对账（TSP 05e2811）：ApiResponse 信封 + camelCase data + message 字段 → CONSUMED")
    void consumeTspActualEnvelope() {
        when(feignClient.consume(any(ConsumeLoginTicketRequest.class))).thenReturn(response(200, """
                {
                  "code": "000000",
                  "message": "成功",
                  "data": {
                    "accountId": "account-1",
                    "vin": "LSVAA1234567890AB",
                    "sessionId": "SES-1",
                    "bindingOperationId": "BOP-1",
                    "relationId": "REL-1",
                    "expiresAt": "2026-11-22T10:03:00Z"
                  },
                  "timestamp": 1795345380000
                }
                """));

        LoginTicketFact fact = adapter.consume("TICKET-VALUE");

        assertEquals(LoginTicketFact.State.CONSUMED, fact.getState());
        assertEquals("account-1", fact.getAccountId());
        assertEquals("SES-1", fact.getSessionId());
        assertEquals("BOP-1", fact.getBindingOperationId());
        assertEquals("REL-1", fact.getRelationId());
    }

    @Test
    @DisplayName("契约对账：TSP relationId 为 null（绑定操作缺结果关系）→ 按四要素齐备要求 fail-closed")
    void consumeTspMissingRelationIdFailClosed() {
        when(feignClient.consume(any(ConsumeLoginTicketRequest.class))).thenReturn(response(200, """
                {"code":"000000","message":"成功","data":{
                  "accountId":"account-1","vin":"LSVAA1234567890AB","sessionId":"SES-1",
                  "bindingOperationId":"BOP-1","relationId":null}}
                """));

        assertEquals(LoginTicketFact.State.UNAVAILABLE, adapter.consume("t").getState());
    }

    @Test
    @DisplayName("TSP 401115/401116/401117 → INVALID/ALREADY_CONSUMED/EXPIRED")
    void mapTspErrorCodes() {
        when(feignClient.consume(any(ConsumeLoginTicketRequest.class)))
                .thenReturn(response(200, "{\"code\":\"401115\",\"message\":\"票据不可用\"}"));
        assertEquals(LoginTicketFact.State.INVALID, adapter.consume("t1").getState());

        when(feignClient.consume(any(ConsumeLoginTicketRequest.class)))
                .thenReturn(response(200, "{\"code\":\"401116\",\"message\":\"票据已消费\"}"));
        assertEquals(LoginTicketFact.State.ALREADY_CONSUMED, adapter.consume("t2").getState());

        when(feignClient.consume(any(ConsumeLoginTicketRequest.class)))
                .thenReturn(response(200, "{\"code\":\"401117\",\"message\":\"票据已过期\"}"));
        assertEquals(LoginTicketFact.State.EXPIRED, adapter.consume("t3").getState());
    }

    @Test
    @DisplayName("未知错误码 → UNAVAILABLE（fail-closed）")
    void unknownCodeFailClosed() {
        when(feignClient.consume(any(ConsumeLoginTicketRequest.class)))
                .thenReturn(response(200, "{\"code\":\"701003\",\"message\":\"限流\"}"));

        assertEquals(LoginTicketFact.State.UNAVAILABLE, adapter.consume("t").getState());
    }

    @Test
    @DisplayName("响应缺绑定事实（relation_id 空）→ UNAVAILABLE")
    void incompleteFactFailClosed() {
        when(feignClient.consume(any(ConsumeLoginTicketRequest.class))).thenReturn(response(200, """
                {"code":"000000","data":{"account_id":"user-001","vin":"LSVAA1234567890AB",
                 "session_id":"s","binding_operation_id":"op"}}
                """));

        assertEquals(LoginTicketFact.State.UNAVAILABLE, adapter.consume("t").getState());
    }

    @Test
    @DisplayName("空响应/空响应体/非法 JSON → UNAVAILABLE")
    void emptyOrInvalidFailClosed() {
        when(feignClient.consume(any(ConsumeLoginTicketRequest.class))).thenReturn(null);
        assertEquals(LoginTicketFact.State.UNAVAILABLE, adapter.consume("t").getState());

        when(feignClient.consume(any(ConsumeLoginTicketRequest.class))).thenReturn(response(200, null));
        assertEquals(LoginTicketFact.State.UNAVAILABLE, adapter.consume("t").getState());

        when(feignClient.consume(any(ConsumeLoginTicketRequest.class))).thenReturn(response(200, "not-json"));
        assertEquals(LoginTicketFact.State.UNAVAILABLE, adapter.consume("t").getState());
    }

    @Test
    @DisplayName("Feign 超时/5xx → UNAVAILABLE（不重试签发、不降级）")
    void feignFailureFailClosed() {
        Response errorResponse = response(503, "{\"code\":\"701002\"}");
        when(feignClient.consume(any(ConsumeLoginTicketRequest.class)))
                .thenThrow(FeignException.errorStatus("consume", errorResponse));

        assertEquals(LoginTicketFact.State.UNAVAILABLE, adapter.consume("t").getState());
    }
}
