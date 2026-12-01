package net.hwyz.iov.cloud.sec.ciam.service.adapter.web.controller.mobile.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 设备推送端点上报请求（SEC-CIAM-DSN-CR-008 D008-03）。
 * <p>
 * 字段存在性语义刻意与“显式清除”区分：
 * <ul>
 *   <li>{@code pushToken} 字段缺失（null）→ 拒绝，不能当作清除；</li>
 *   <li>{@code pushToken} 显式空白 → 清除 token/channel/appId 并更新上报时间；</li>
 *   <li>{@code channel}/{@code appId}/{@code deviceId} 字段必须存在（由应用层校验并返回统一信封）；</li>
 *   <li>{@code os} 可选，仅为客户端声明，不作为授权证明，也不覆盖设备登记的 {@code device_os}；</li>
 *   <li>不接受请求体 userId——用户身份只取认证上下文。</li>
 * </ul>
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class DevicePushReportRequest {

    /** 设备业务唯一标识 */
    private String deviceId;

    /** 推送 token；显式空白表示清除 */
    private String pushToken;

    /** 推送通道编码：JPUSH/APNS/FCM/HMS/XIAOMI/OPPO/VIVO/HONOR */
    private String channel;

    /** 推送应用标识，必须与认证客户端及设备登记客户端一致 */
    private String appId;

    /** 客户端声明的操作系统（可选，不覆盖 device_os） */
    private String os;
}
