package net.hwyz.iov.cloud.sec.ciam.service.domain.enums;

import lombok.Getter;

import java.util.Arrays;
import java.util.Optional;

/**
 * 推送通道枚举（SEC-CIAM-DSN-CR-008 D008-02/D008-03）。
 * <p>
 * 对应 {@code ciam_device.push_channel}（VARCHAR(32)）。每设备仅保存一个主通道与一个 token。
 * <p>
 * 重要：枚举可用不代表 EDD-UMR 已支持全部通道——CIAM 只负责端点的存储、上报、查询、
 * 失效标记与生命周期清理，不引入任何厂商推送 SDK，实际发送能力由 UMR 决定。
 */
@Getter
public enum PushChannel implements LabelEnum {

    JPUSH("极光"),
    APNS("Apple Push Notification Service"),
    FCM("Firebase Cloud Messaging"),
    HMS("Huawei Mobile Services"),
    XIAOMI("小米推送"),
    OPPO("OPPO 推送"),
    VIVO("vivo 推送"),
    HONOR("荣耀推送");

    private final String description;

    PushChannel(String description) {
        this.description = description;
    }

    @Override
    public String getCode() {
        return name();
    }

    @Override
    public String getDescription() {
        return description;
    }

    /**
     * 按编码解析通道，未知编码返回空（由调用方按参数错误拒绝，不抛异常到 HTTP 500）。
     */
    public static Optional<PushChannel> fromCode(String code) {
        if (code == null) {
            return Optional.empty();
        }
        return Arrays.stream(values())
                .filter(e -> e.name().equals(code))
                .findFirst();
    }

    /**
     * 是否为受支持的通道编码。
     */
    public static boolean isSupported(String code) {
        return fromCode(code).isPresent();
    }
}
