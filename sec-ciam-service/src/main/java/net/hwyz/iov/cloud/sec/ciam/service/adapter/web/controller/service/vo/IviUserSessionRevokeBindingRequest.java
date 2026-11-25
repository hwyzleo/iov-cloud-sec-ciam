package net.hwyz.iov.cloud.sec.ciam.service.adapter.web.controller.service.vo;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 绑定关系解除撤销请求（SEC-CIAM-DSN-CR-007 D007-01）。
 * <p>
 * 仅受信 TSP 服务身份可调用；字段均为 TSP 关系释放本地事务提交后的事实快照：
 * <ul>
 *   <li>{@code operationId}：TSP 撤销操作台账标识，作为幂等与审计去重依据；</li>
 *   <li>{@code occurredAt}：TSP 关系释放的绝对时刻，必须带 Z 或 offset（不接受无时区墙上时间）；</li>
 *   <li>{@code reason}：原因码，仅用于审计，不参与匹配。</li>
 * </ul>
 * 输入同时接受 camelCase 与 snake_case（显式别名），输出见响应 VO。
 * 字段合法性在应用层校验并统一返回 ApiResponse 信封（不使用 Bean Validation 的 HTTP 400）。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class IviUserSessionRevokeBindingRequest {

    /** 撤销操作标识（TSP 台账主键，幂等依据） */
    @JsonProperty("operationId")
    @JsonAlias("operation_id")
    private String operationId;

    /** 绑定关系标识（ciam_session.binding_relation_id） */
    @JsonProperty("relationId")
    @JsonAlias("relation_id")
    private String relationId;

    /** 账号业务唯一标识（ciam_session.user_id） */
    @JsonProperty("accountId")
    @JsonAlias("account_id")
    private String accountId;

    /** 车辆 VIN（通过会话已持久化的 refresh 令牌 vehicle_id 快照校验） */
    @JsonProperty("vin")
    private String vin;

    /** 关系释放绝对时刻（ISO-8601，必须带 Z 或 offset） */
    @JsonProperty("occurredAt")
    @JsonAlias("occurred_at")
    private String occurredAt;

    /** 原因码（可空，最大 64 字符，仅用于审计） */
    @JsonProperty("reason")
    private String reason;
}
