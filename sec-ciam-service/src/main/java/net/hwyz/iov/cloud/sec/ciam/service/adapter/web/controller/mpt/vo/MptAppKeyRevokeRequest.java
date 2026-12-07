package net.hwyz.iov.cloud.sec.ciam.service.adapter.web.controller.mpt.vo;

import lombok.Data;

/**
 * 管理后台 AppKey 吊销请求（SEC-CIAM-DSN-CR-010 §15.5）。
 * <p>
 * 原因码长度受限（服务端校验），不参与任何 Secret 材料。
 */
@Data
public class MptAppKeyRevokeRequest {

    /** 吊销原因码（可空，空按 UNSPECIFIED 处理） */
    private String reason;
}
