package net.hwyz.iov.cloud.sec.ciam.service.adapter.web.controller.mpt.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * MPT 设备推送状态只读视图（SEC-CIAM-DSN-CR-008 D008-09）。
 * <p>
 * 刻意不含完整 token：{@code pushTokenSuffix} 由服务端解密后受控计算，长度不足 4 位返回全掩码。
 * 不提供编辑、清除、测试推送或复制完整 token 的字段与能力。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MptDevicePushStatusVo {

    /** 设备业务唯一标识 */
    private String deviceId;

    /** 设备当前归属账号（SEC-CIAM-DSN-CR-009：设备维度查询时需要回答“该设备属于哪个账号”） */
    private String userId;

    /** 设备登记的 OAuth 客户端标识 */
    private String clientId;

    /** 客户端类型 */
    private String clientType;

    /** 设备操作系统 */
    private String deviceOs;

    /** 设备状态：1-正常，0-失效 */
    private Integer deviceStatus;

    /** 是否已配置推送端点 */
    private boolean pushConfigured;

    /** 推送 token 脱敏后缀（未配置为 null，长度不足 4 位为全掩码） */
    private String pushTokenSuffix;

    /** 推送通道 */
    private String channel;

    /** 推送应用标识 */
    private String appId;

    /** 最后推送端点上报时间（UTC） */
    private Instant pushUpdatedTime;

    /** 设备最后登录时间（UTC） */
    private Instant lastLoginTime;
}
