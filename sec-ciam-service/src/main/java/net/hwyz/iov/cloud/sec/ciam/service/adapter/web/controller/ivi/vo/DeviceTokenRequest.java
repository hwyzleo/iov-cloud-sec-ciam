package net.hwyz.iov.cloud.sec.ciam.service.adapter.web.controller.ivi.vo;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * IVI 设备身份令牌请求（SEC-CIAM-DSN-CR-005 §10.5）。
 * <p>
 * 不接受 {@code client_secret}，也不接受请求体自报 {@code client_type}/{@code vehicle_id}/{@code user_id}：
 * 上述字段即使出现在请求体中也被忽略（服务端事实优先，FR-005-4）。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class DeviceTokenRequest {

    /** 授权类型：urn:openiov:params:oauth:grant-type:device-identity */
    @NotBlank
    private String grantType;

    /** OAuth 客户端标识（如 ivi-capp） */
    @NotBlank
    private String clientId;

    /** 设备标识线索（MTLS_CERT 可空；KEY_SIGNATURE 必填） */
    private String deviceId;

    /** 证明类型：MTLS_CERT / KEY_SIGNATURE */
    @NotBlank
    private String proofType;

    /** 证明体（标准 Base64：叶子证书 DER 或签名） */
    @NotBlank
    private String proof;

    /** 单次随机串（UTF-8，16～128 字符，VIAM 一次性消费） */
    @NotBlank
    private String nonce;

    /** 申请的授权范围（可空：取客户端 scope ∩ 设备 scope 目录） */
    private String scope;

    /**
     * 请求体自报的终端类型：始终忽略，client_type 取服务端配置（固定 IVI）。
     */
    @JsonIgnore
    private String clientType;

    /**
     * 请求体自报的车架号：始终忽略，vehicle_id 取 VMD 绑定事实。
     */
    @JsonIgnore
    private String vehicleId;

    /**
     * 请求体自报的用户标识：始终忽略，设备令牌无用户上下文。
     */
    @JsonIgnore
    private String userId;
}
