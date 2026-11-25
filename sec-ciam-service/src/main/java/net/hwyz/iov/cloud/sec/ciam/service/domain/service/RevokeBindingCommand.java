package net.hwyz.iov.cloud.sec.ciam.service.domain.service;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * 绑定关系解除撤销命令（SEC-CIAM-DSN-CR-007 D007-01/D007-02）。
 * <p>
 * 字段均来自 TSP 受信服务调用，属于 TSP 关系释放的既成事实；CIAM 只据此管理自身会话与令牌，
 * 不回写、不反向查询 TSP 关系状态（D007-04）。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RevokeBindingCommand {

    /** 撤销操作标识（TSP 台账主键，幂等与审计去重依据） */
    private String operationId;

    /** 绑定关系标识（ciam_session.binding_relation_id） */
    private String relationId;

    /** 账号业务唯一标识（ciam_session.user_id） */
    private String accountId;

    /** 车辆 VIN（按会话已持久化的 refresh vehicle_id 快照校验） */
    private String vin;

    /** TSP 关系释放绝对时刻（带 Z/offset） */
    private Instant occurredAt;

    /** 原因码（可空） */
    private String reason;
}
