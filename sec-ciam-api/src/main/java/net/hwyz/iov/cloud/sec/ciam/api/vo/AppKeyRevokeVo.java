package net.hwyz.iov.cloud.sec.ciam.api.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * AppKey 吊销结果（SEC-CIAM-DSN-CR-010 §15.4）。
 * <p>
 * 幂等终态：{@code status=REVOKED} 表示该 AppId 已不可用于签发/轮换/SGW 查询；
 * 已吊销或不存在均返回同一终态，不恢复已吊销 Secret、不影响其他 AppId。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AppKeyRevokeVo {

    /** AppId */
    private String appId;

    /** 吊销后状态：固定 REVOKED */
    private String status;
}
