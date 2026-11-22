package net.hwyz.iov.cloud.sec.ciam.service.domain.gateway;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * TSP 一次性登录票据消费结论（SEC-CIAM-DSN-CR-006 D006-02，配套 IOV-TSP-DSN-CR-019）。
 * <p>
 * 显式区分“已成功消费”与四类失败，避免把失败当成成功或把不可用降级为放行：
 * <ul>
 *   <li>{@link State#CONSUMED}：票据已原子消费，返回四要素绑定事实；</li>
 *   <li>{@link State#INVALID}/{@link State#ALREADY_CONSUMED}/{@link State#EXPIRED}：TSP 明确拒绝；</li>
 *   <li>{@link State#UNAVAILABLE}：依赖不可用或契约违约（fail-closed，不重试签发、不本地降级）。</li>
 * </ul>
 * 不保存、不记录票据原值。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class LoginTicketFact {

    /**
     * 票据消费结论。
     */
    public enum State {
        /** 消费成功：返回绑定事实 */
        CONSUMED,
        /** 票据不可用（不存在/状态非 ISSUED/车辆不匹配/登录已完成），TSP 401115 */
        INVALID,
        /** 票据已被消费，TSP 401116 */
        ALREADY_CONSUMED,
        /** 票据已过期，TSP 401117 */
        EXPIRED,
        /** 依赖不可用或响应契约违约（超时/异常/字段缺失），fail-closed */
        UNAVAILABLE
    }

    private State state;
    /** 认领账号（票据事实，不写入日志） */
    private String accountId;
    /** 车架号（票据事实，不写入日志） */
    private String vin;
    /** 来源激活会话标识 */
    private String sessionId;
    /** 绑定操作标识 */
    private String bindingOperationId;
    /** 绑定关系标识（用于 access token 声明） */
    private String relationId;
    /** 票据到期时刻（UTC） */
    private Instant expiresAt;

    /**
     * 依赖不可用结论。
     */
    public static LoginTicketFact unavailable() {
        return LoginTicketFact.builder().state(State.UNAVAILABLE).build();
    }

    /**
     * 指定失败状态的结论（不携带任何绑定事实）。
     *
     * @param state 失败状态
     * @return 结论
     */
    public static LoginTicketFact rejected(State state) {
        return LoginTicketFact.builder().state(state).build();
    }
}
