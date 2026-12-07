package net.hwyz.iov.cloud.sec.ciam.service.domain.enums;

import lombok.Getter;

import java.util.Arrays;

/**
 * AppKey 状态枚举（SEC-CIAM-DSN-CR-010 §15.2/§15.6）。
 * <p>
 * 对应表 {@code ciam_app_key.status}（VARCHAR(16)）。单一活跃 Secret 为上游契约前提
 * （签名串不含密钥版本），因此同一 AppId 仅保留当前 Secret 版本，轮换原地替换并递增
 * {@code secret_version}；{@link #ROTATED} 仅保留历史语义，不作为独立行落库。
 */
@Getter
public enum AppKeyStatus implements LabelEnum {

    /** 活跃：唯一可用于签发/轮换/SGW 查询的状态 */
    ACTIVE("ACTIVE", "活跃"),
    /** 旧版本 Secret（单活跃契约下不落库为独立行） */
    ROTATED("ROTATED", "已轮换"),
    /** 运营/受信调用方吊销，不可逆 */
    REVOKED("REVOKED", "已吊销"),
    /** 到达 expires_at 后惰性判定置位 */
    EXPIRED("EXPIRED", "已过期");

    private final String code;
    private final String description;

    AppKeyStatus(String code, String description) {
        this.code = code;
        this.description = description;
    }

    public static AppKeyStatus fromCode(String code) {
        return Arrays.stream(values())
                .filter(e -> e.code.equals(code))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("未知的 AppKey 状态: " + code));
    }

    /** 是否为“可用于签发/轮换/查询”的活跃状态（不含到期判定） */
    public boolean isActive() {
        return this == ACTIVE;
    }
}
