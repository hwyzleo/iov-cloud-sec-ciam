package net.hwyz.iov.cloud.sec.ciam.service.adapter.web.controller.ivi.vo;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * IVI 车机令牌请求（SEC-CIAM-DSN-CR-005 §10.5 / SEC-CIAM-DSN-CR-006 D006-01）。
 * <p>
 * 同一端点按 {@code grant_type} 分发：
 * <ul>
 *   <li>{@code urn:openiov:params:oauth:grant-type:device-identity}：使用 proof 相关字段；</li>
 *   <li>{@code urn:openiov:params:oauth:grant-type:binding-ticket}：使用 ticket，
 *       并以 {@code Authorization: Bearer <IVI 设备令牌>} 认证。</li>
 * </ul>
 * 两种 grant 均不接受 {@code client_secret}，也不接受请求体自报
 * {@code client_type}/{@code vehicle_id}/{@code user_id}（服务端事实优先）。
 * <p>
 * 必填项按 grant 在应用层分别校验（同一端点共用一套请求体，避免为单一 grant 放宽既有校验）。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class IviTokenRequest {

    /** 授权类型：device-identity / binding-ticket */
    @NotBlank
    private String grantType;

    /** OAuth 客户端标识（如 ivi-capp） */
    @NotBlank
    private String clientId;

    /** 设备标识线索（device-identity：MTLS_CERT 可空，KEY_SIGNATURE 必填） */
    private String deviceId;

    /** 证明类型：MTLS_CERT / KEY_SIGNATURE（device-identity） */
    private String proofType;

    /** 证明体（标准 Base64，device-identity） */
    private String proof;

    /** 单次随机串（device-identity） */
    private String nonce;

    /** 申请的授权范围（device-identity 可空；binding-ticket 忽略） */
    private String scope;

    /** TSP 一次性登录票据（binding-ticket 必填） */
    private String ticket;

    /**
     * 请求体自报的终端类型：始终忽略，client_type 取服务端配置（固定 IVI）。
     */
    @JsonIgnore
    private String clientType;

    /**
     * 请求体自报的车架号：始终忽略，vehicle_id 取设备令牌/VMD 事实。
     */
    @JsonIgnore
    private String vehicleId;

    /**
     * 请求体自报的用户标识：始终忽略，账号取票据事实。
     */
    @JsonIgnore
    private String userId;
}
