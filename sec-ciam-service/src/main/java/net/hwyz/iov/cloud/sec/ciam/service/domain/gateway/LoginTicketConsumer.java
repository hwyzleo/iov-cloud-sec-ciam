package net.hwyz.iov.cloud.sec.ciam.service.domain.gateway;

/**
 * TSP 一次性登录票据消费端口（SEC-CIAM-DSN-CR-006 D006-02）。
 * <p>
 * CIAM 不自造绑定事实：票据的单次消费由 IOV-TSP 保证（IOV-TSP-DSN-CR-019 D019-03），
 * 本端口只做契约映射与失败语义转换。任何依赖异常必须映射为
 * {@link LoginTicketFact.State#UNAVAILABLE}（fail-closed），不得降级放行。
 */
public interface LoginTicketConsumer {

    /**
     * 消费一次性登录票据。
     *
     * @param ticket 票据原值（仅用于本次调用，不落库、不进日志）
     * @return 消费结论（不含票据原值）
     */
    LoginTicketFact consume(String ticket);
}
