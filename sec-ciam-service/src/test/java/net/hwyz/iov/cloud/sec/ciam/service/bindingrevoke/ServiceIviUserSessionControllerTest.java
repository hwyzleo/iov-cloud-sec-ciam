package net.hwyz.iov.cloud.sec.ciam.service.bindingrevoke;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import net.hwyz.iov.cloud.framework.common.constant.CustomHeaders;
import net.hwyz.iov.cloud.sec.ciam.service.adapter.web.controller.service.ServiceIviUserSessionController;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.IviUserSessionRevokeAppService;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.IviUserSessionRevokeFailureAuditRecorder;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.RevokeBindingCommand;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.config.CiamIviUserSessionProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 绑定关系解除撤销服务接口契约测试（SEC-CIAM-DSN-CR-007 AC007-01/02/06～09）。
 * <p>
 * 覆盖：受信调用方准入、参数与 occurredAt 时区校验、成功响应字段、技术失败不伪报成功。
 */
class ServiceIviUserSessionControllerTest {

    private static final String ENDPOINT = "/api/service/ivi-user-session/v1/revoke-binding";

    private IviUserSessionRevokeAppService revokeAppService;
    private IviUserSessionRevokeFailureAuditRecorder failureAuditRecorder;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        revokeAppService = mock(IviUserSessionRevokeAppService.class);
        failureAuditRecorder = mock(IviUserSessionRevokeFailureAuditRecorder.class);
        mockMvc = MockMvcBuilders.standaloneSetup(new ServiceIviUserSessionController(
                        revokeAppService, failureAuditRecorder, new CiamIviUserSessionProperties()))
                .setMessageConverters(new MappingJackson2HttpMessageConverter(
                        new ObjectMapper().setPropertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)))
                .build();
    }

    private static String body(String occurredAt) {
        return """
                {"operationId":"UBO-1","relationId":"REL-0001","accountId":"ACC-0001",
                 "vin":"LSVAA1234567890AB","occurredAt":"%s","reason":"CUSTOMER_VERIFIED_REQUEST"}
                """.formatted(occurredAt);
    }

    @Test
    @DisplayName("AC007-02：受信 TSP 调用 → SUCCEEDED + 撤销数量，occurredAt 按 Z 解析")
    void trustedTspRevokesAndReturnsCount() throws Exception {
        when(revokeAppService.revokeBinding(any())).thenReturn(1);

        mockMvc.perform(post(ENDPOINT)
                        .header(CustomHeaders.CALLER_SERVICE_NAME, "iov-tsp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("2026-11-25T02:00:00.000Z")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("000000"))
                .andExpect(jsonPath("$.data.operationId").value("UBO-1"))
                .andExpect(jsonPath("$.data.relationId").value("REL-0001"))
                .andExpect(jsonPath("$.data.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.data.revokedSessionCount").value(1))
                .andExpect(jsonPath("$.data.accessToken").doesNotExist())
                .andExpect(jsonPath("$.data.refreshToken").doesNotExist());

        ArgumentCaptor<RevokeBindingCommand> captor = ArgumentCaptor.forClass(RevokeBindingCommand.class);
        verify(revokeAppService).revokeBinding(captor.capture());
        RevokeBindingCommand command = captor.getValue();
        assertEquals("UBO-1", command.getOperationId());
        assertEquals("REL-0001", command.getRelationId());
        assertEquals("ACC-0001", command.getAccountId());
        assertEquals(Instant.parse("2026-11-25T02:00:00Z"), command.getOccurredAt());
        assertEquals("CUSTOMER_VERIFIED_REQUEST", command.getReason());
    }

    @Test
    @DisplayName("AC007-01：非 TSP（无调用方头/普通用户 token/设备 token/其它服务）一律 701303 且不执行撤销")
    void untrustedCallersRejected() throws Exception {
        mockMvc.perform(post(ENDPOINT).contentType(MediaType.APPLICATION_JSON)
                        .content(body("2026-11-25T02:00:00Z")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("701303"))
                .andExpect(jsonPath("$.data").doesNotExist());

        mockMvc.perform(post(ENDPOINT)
                        .header(CustomHeaders.CALLER_SERVICE_NAME, "ivi-capp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("2026-11-25T02:00:00Z")))
                .andExpect(jsonPath("$.code").value("701303"));

        mockMvc.perform(post(ENDPOINT)
                        .header(CustomHeaders.CALLER_SERVICE_NAME, "sec-other-service")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("2026-11-25T02:00:00Z")))
                .andExpect(jsonPath("$.code").value("701303"));

        verifyNoInteractions(revokeAppService);
    }

    @Test
    @DisplayName("AC007-01：字段缺失或超长 → 701001，且不执行撤销")
    void invalidFieldsRejected() throws Exception {
        mockMvc.perform(post(ENDPOINT).header(CustomHeaders.CALLER_SERVICE_NAME, "iov-tsp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"operationId":"UBO-1","relationId":"REL-0001","vin":"LSVAA1234567890AB",
                                 "occurredAt":"2026-11-25T02:00:00Z"}
                                """))
                .andExpect(jsonPath("$.code").value("701001"));

        mockMvc.perform(post(ENDPOINT).header(CustomHeaders.CALLER_SERVICE_NAME, "iov-tsp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"operationId":"UBO-1","relationId":"REL-0001","accountId":"ACC-0001",
                                 "vin":"LSVAA1234567890AB","occurredAt":"2026-11-25T02:00:00Z",
                                 "reason":"%s"}
                                """.formatted("R".repeat(65))))
                .andExpect(jsonPath("$.code").value("701001"));

        verifyNoInteractions(revokeAppService);
    }

    @Test
    @DisplayName("AC007-01：occurredAt 无 Z/offset（LocalDateTime 或非法格式）→ 701001")
    void occurredAtWithoutOffsetRejected() throws Exception {
        mockMvc.perform(post(ENDPOINT).header(CustomHeaders.CALLER_SERVICE_NAME, "iov-tsp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("2026-11-25T02:00:00")))
                .andExpect(jsonPath("$.code").value("701001"));

        mockMvc.perform(post(ENDPOINT).header(CustomHeaders.CALLER_SERVICE_NAME, "iov-tsp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("not-a-time")))
                .andExpect(jsonPath("$.code").value("701001"));

        verifyNoInteractions(revokeAppService);
    }

    @Test
    @DisplayName("AC007-01：occurredAt 带非零 offset 按绝对时刻换算")
    void occurredAtWithOffsetNormalized() throws Exception {
        when(revokeAppService.revokeBinding(any())).thenReturn(0);

        mockMvc.perform(post(ENDPOINT).header(CustomHeaders.CALLER_SERVICE_NAME, "iov-tsp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("2026-11-25T10:00:00+08:00")))
                .andExpect(jsonPath("$.data.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.data.revokedSessionCount").value(0));

        ArgumentCaptor<RevokeBindingCommand> captor = ArgumentCaptor.forClass(RevokeBindingCommand.class);
        verify(revokeAppService).revokeBinding(captor.capture());
        assertEquals(Instant.parse("2026-11-25T02:00:00Z"), captor.getValue().getOccurredAt());
    }

    @Test
    @DisplayName("AC007-01：snake_case 请求别名可解析（TSP 侧序列化兼容）")
    void snakeCaseAliasAccepted() throws Exception {
        when(revokeAppService.revokeBinding(any())).thenReturn(2);

        mockMvc.perform(post(ENDPOINT).header(CustomHeaders.CALLER_SERVICE_NAME, "iov-tsp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"operation_id":"UBO-2","relation_id":"REL-0002","account_id":"ACC-0002",
                                 "vin":"LSVAA1234567890AB","occurred_at":"2026-11-25T02:00:00Z"}
                                """))
                .andExpect(jsonPath("$.data.revokedSessionCount").value(2));
    }

    @Test
    @DisplayName("AC007-07/09：技术失败返回显式 701002，不伪报 SUCCEEDED，并写失败审计")
    void technicalFailureNotReportedAsSuccess() throws Exception {
        when(revokeAppService.revokeBinding(any()))
                .thenThrow(new IllegalStateException("db timeout for ACC-0001"));

        mockMvc.perform(post(ENDPOINT).header(CustomHeaders.CALLER_SERVICE_NAME, "iov-tsp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("2026-11-25T02:00:00Z")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("701002"))
                .andExpect(jsonPath("$.data").doesNotExist())
                .andExpect(jsonPath("$.message").value("绑定撤销未完成，可按原 operationId 重试"));

        verify(failureAuditRecorder).recordFailure(any(RevokeBindingCommand.class), eq("701002"));
    }

    @Test
    @DisplayName("AC007-06：零匹配返回 SUCCEEDED + 0")
    void zeroMatchIsSuccess() throws Exception {
        when(revokeAppService.revokeBinding(any())).thenReturn(0);

        mockMvc.perform(post(ENDPOINT).header(CustomHeaders.CALLER_SERVICE_NAME, "iov-tsp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("2026-11-25T02:00:00Z")))
                .andExpect(jsonPath("$.data.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.data.revokedSessionCount").value(0));

        verify(failureAuditRecorder, never()).recordFailure(any(), anyString());
    }
}
