package net.hwyz.iov.cloud.sec.ciam.service.infrastructure.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 设备推送端点配置属性（SEC-CIAM-DSN-CR-008 D008-01/D008-05/D008-06）。
 * <p>
 * 配置契约：
 * <pre>
 * ciam:
 *   device-push:
 *     allowed-callers: ${CIAM_DEVICE_PUSH_CALLERS:edd-umr}
 *     mobile-client-type: MOBILE
 * </pre>
 * 仅受信服务（默认 EDD-UMR）可调用 {@code /api/service/device/v1/push-targets**}：
 * 调用方身份取框架 Feign 自动写入的 {@code X-Caller-Service}，对照 allowlist 校验，
 * 不取请求体自报。完整推送 token 只向获准调用方暴露。
 * <p>
 * 本 CR 不提供功能开关：回滚由“UMR 停止调用新契约 + 保留 V14 列与密文”完成（§13.8）。
 */
@Data
@Component
@ConfigurationProperties(prefix = "ciam.device-push")
public class CiamDevicePushProperties {

    /** 获准读取推送 token 与回写失效的受信调用方（X-Caller-Service allowlist） */
    private List<String> allowedCallers = new ArrayList<>(List.of("edd-umr"));

    /** 可推送的客户端类型（固定 MOBILE，不接受请求体自报） */
    private String mobileClientType = "MOBILE";

    /**
     * 返回去除空白后的调用方允许清单，避免空配置被当作合法调用方。
     */
    public List<String> effectiveAllowedCallers() {
        if (allowedCallers == null) {
            return List.of();
        }
        return allowedCallers.stream()
                .filter(caller -> caller != null && !caller.isBlank())
                .map(String::trim)
                .toList();
    }

    /** 可推送的客户端类型，空配置时回落到固定 MOBILE */
    public String effectiveMobileClientType() {
        return mobileClientType == null || mobileClientType.isBlank() ? "MOBILE" : mobileClientType.trim();
    }

    /**
     * 判断调用方是否获准访问推送端点服务接口。
     */
    public boolean isAllowedCaller(String caller) {
        return caller != null && !caller.isBlank()
                && effectiveAllowedCallers().contains(caller.trim());
    }
}
