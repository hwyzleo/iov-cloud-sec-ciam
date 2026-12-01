package net.hwyz.iov.cloud.sec.ciam.service.adapter.web.controller.mpt.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * MPT 设备只读 VO（SEC-CIAM-DSN-CR-009 D009-04）。
 * <p>
 * 与 APP 侧 {@code DeviceVo} 隔离：MPT 需要同时展示“最后登录”和“最近活跃”，
 * 而 APP {@code /devices} 契约保持既有字段不变，不因本 CR 增加可空字段。
 * 全部时间沿用既有 Instant + CR-001 JSON writer 契约，不改写模式或展示时区。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MptDeviceVo {

    private String deviceId;

    private String userId;

    private String clientId;

    private String clientType;

    private String deviceName;

    private String deviceModel;

    private String osName;

    private String osVersion;

    private String appVersion;

    private String language;

    private String timezone;

    private Integer deviceStatus;

    /** 最后登录时间（仅登录路径推进） */
    private Instant lastLoginTime;

    /** 最近活跃时间（登录/刷新/推送上报成功；历史 NULL 如实返回） */
    private Instant lastSeenTime;

    private Instant createTime;
}
