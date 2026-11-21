package net.hwyz.iov.cloud.sec.ciam.service.domain.enums;

import lombok.Getter;

import java.util.Arrays;

/**
 * 设备会话状态枚举（SEC-CIAM-DSN-CR-005 §10.3）。
 * <p>
 * 对应表 {@code ciam_device_session.session_status}（TINYINT）：
 * 1-有效，0-已撤销，2-已过期/被替换。
 */
@Getter
public enum DeviceSessionStatus implements CodeEnum {

    /** 有效 */
    ACTIVE(1, "有效"),
    /** 已撤销（受信服务撤销） */
    REVOKED(0, "已撤销"),
    /**
     * 已过期/被替换。
     * <p>
     * 续期换新时旧会话按“被替换”收敛到本状态（不删除、可审计），
     * 过期时间到达后同样收敛到本状态。
     */
    EXPIRED(2, "已过期");

    private final int code;
    private final String description;

    DeviceSessionStatus(int code, String description) {
        this.code = code;
        this.description = description;
    }

    public static DeviceSessionStatus fromCode(int code) {
        return Arrays.stream(values())
                .filter(e -> e.code == code)
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("未知的设备会话状态编码: " + code));
    }
}
