package net.hwyz.iov.cloud.sec.ciam.service.adapter.web.controller.service.vo;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 绑定关系解除撤销响应（SEC-CIAM-DSN-CR-007 D007-01/D007-04）。
 * <p>
 * {@code status=SUCCEEDED} 表示“目标撤销态已满足”：
 * <ul>
 *   <li>{@code revokedSessionCount} 为本次实际迁移（ACTIVE→INVALID）的会话数；</li>
 *   <li>同一 operationId 重试、或已无匹配活动会话时为 {@code 0}，仍是成功终态；</li>
 *   <li>技术失败不会返回该成功信封（由 ApiResponse 错误码表达）。</li>
 * </ul>
 * 响应不包含账号明文、令牌原值或依赖 TSP 关系的反向查询结论。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class IviUserSessionRevokeBindingResponse {

    @JsonProperty("operationId")
    private String operationId;

    @JsonProperty("relationId")
    private String relationId;

    @JsonProperty("status")
    private String status;

    @JsonProperty("revokedSessionCount")
    private int revokedSessionCount;

    /** 目标撤销终态已满足 */
    public static final String STATUS_SUCCEEDED = "SUCCEEDED";

    public static IviUserSessionRevokeBindingResponse succeeded(String operationId, String relationId,
                                                               int revokedSessionCount) {
        return IviUserSessionRevokeBindingResponse.builder()
                .operationId(operationId)
                .relationId(relationId)
                .status(STATUS_SUCCEEDED)
                .revokedSessionCount(revokedSessionCount)
                .build();
    }
}
