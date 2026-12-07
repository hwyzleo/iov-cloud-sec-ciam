package net.hwyz.iov.cloud.sec.ciam.service.adapter.web.controller.mobile.vo;

import lombok.Data;

/**
 * AppKey 签发请求（SEC-CIAM-DSN-CR-010 §15.4）。
 * <p>
 * 只有设备指纹进入请求体：用户、客户端、终端类型与 device_id 一律取认证上下文
 * （{@code JwtAuthenticationFilter} 已校验 MOBILE 活跃会话与声明绑定），不接受请求体自报。
 */
@Data
public class MobileAppKeyIssueRequest {

    /** 设备指纹（必填，仅审计补充，不覆盖会话 device_id） */
    private String deviceFingerprint;
}
