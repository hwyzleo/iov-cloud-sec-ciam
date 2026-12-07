package net.hwyz.iov.cloud.sec.ciam.service.adapter.web.controller.mobile.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * AppKey 签发/轮换响应（SEC-CIAM-DSN-CR-010 §15.4）。
 * <p>
 * {@code appSecret} 为一次性明文：仅在本次响应中下发，后续任何接口均不重发；
 * 客户端（SDK）负责安全存储与无感轮换，服务端不提供 Secret 回读能力。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MobileAppKeyVo {

    /** AppId（稳定不变，轮换不换 AppId） */
    private String appId;

    /** Secret 一次性明文（禁止落日志/审计/指标） */
    private String appSecret;

    /** Secret 版本（轮换递增） */
    private Integer secretVersion;

    /** Secret 到期时刻（UTC） */
    private Instant expiresAt;
}
