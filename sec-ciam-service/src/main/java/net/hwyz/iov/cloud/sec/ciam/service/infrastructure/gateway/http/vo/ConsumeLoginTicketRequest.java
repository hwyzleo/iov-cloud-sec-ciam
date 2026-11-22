package net.hwyz.iov.cloud.sec.ciam.service.infrastructure.gateway.http.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * TSP 登录票据消费请求（SEC-CIAM-DSN-CR-006 D006-02，配套 IOV-TSP-DSN-CR-019 D019-03）。
 * <p>
 * {@code POST /api/service/activation/v1/login-ticket/consume} 请求体 {@code {ticket}}。
 * 票据原值只在本次调用出现，不落库、不进日志。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ConsumeLoginTicketRequest {

    /** 票据原值 */
    private String ticket;
}
