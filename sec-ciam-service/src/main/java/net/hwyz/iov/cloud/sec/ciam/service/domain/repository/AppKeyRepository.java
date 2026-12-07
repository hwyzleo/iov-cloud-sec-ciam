package net.hwyz.iov.cloud.sec.ciam.service.domain.repository;

import net.hwyz.iov.cloud.sec.ciam.service.domain.model.AppKey;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * AppKey 仓储（SEC-CIAM-DSN-CR-010 §15.2）。
 * <p>
 * 所有状态收敛均为条件更新（目标状态参与 WHERE），不做“先查后改”的非原子判断；
 * 影响行数由调用方用于并发冲突识别。仓储层不接触 Secret 明文。
 */
public interface AppKeyRepository {

    /**
     * 按 AppId 查询当前有效行（不判断状态与到期）。
     *
     * @param appId AppId
     * @return AppKey（存在时）
     */
    Optional<AppKey> findByAppId(String appId);

    /**
     * 按“一用户一客户端一设备”查询当前有效行（唯一键维度）。
     *
     * @param userId   属主用户
     * @param clientId 客户端
     * @param deviceId 设备
     * @return AppKey（存在时）
     */
    Optional<AppKey> findByOwner(String userId, String clientId, String deviceId);

    /**
     * 新增 AppKey（唯一键冲突由上层按“已存在”处理）。
     *
     * @param appKey AppKey
     * @return 受影响行数
     */
    int insert(AppKey appKey);

    /**
     * 轮换：以 secret_version 为乐观条件原地替换密文并重算到期。
     * <p>
     * 仅当当前为 ACTIVE、未过期且 secret_version 与调用方读取值一致时生效，保证并发轮换只成功一个。
     *
     * @param appId              AppId
     * @param expectedVersion    期望的当前 secret_version
     * @param newCiphertext      新密文（OpenBao Transit）
     * @param newSecretVersion   新版本号
     * @param newExpiresAt       新到期时刻（UTC）
     * @param deviceFingerprint  本次上报设备指纹（可空，空则保留原值）
     * @param now                事件时刻（UTC）
     * @param modifyBy           修改者（可空）
     * @return 受影响行数（1 成功；0 表示并发/状态/归属不满足）
     */
    int rotate(String appId, int expectedVersion, String newCiphertext, int newSecretVersion,
               Instant newExpiresAt, String deviceFingerprint, Instant now, String modifyBy);

    /**
     * 已过期行重新签发（原地重置 ACTIVE，不改变 AppId）。
     *
     * @param appId             AppId
     * @param expectedVersion   期望的当前 secret_version
     * @param newCiphertext     新密文
     * @param newSecretVersion  新版本号
     * @param newExpiresAt      新到期时刻（UTC）
     * @param deviceFingerprint 本次上报设备指纹
     * @param now               事件时刻（UTC）
     * @param modifyBy          修改者（可空）
     * @return 受影响行数
     */
    int reissueExpired(String appId, int expectedVersion, String newCiphertext, int newSecretVersion,
                       Instant newExpiresAt, String deviceFingerprint, Instant now, String modifyBy);

    /**
     * 幂等吊销：仅将 ACTIVE/EXPIRED 置 REVOKED；已吊销返回 0 且不修改。
     *
     * @param appId    AppId
     * @param now      吊销时刻（UTC）
     * @param reason   吊销原因码（长度受限）
     * @param modifyBy 修改者（可空）
     * @return 受影响行数
     */
    int revoke(String appId, Instant now, String reason, String modifyBy);

    /**
     * 惰性过期：仅将“ACTIVE 且已到期”的行置 EXPIRED。
     *
     * @param appId AppId
     * @param now   判定时刻（UTC）
     * @return 受影响行数
     */
    int markExpired(String appId, Instant now);

    /**
     * 管理后台检索（脱敏字段由应用层组装，仓储只返回事实）。
     *
     * @param userId 属主用户（可空）
     * @param appId  AppId（可空）
     * @return 匹配列表（按签发时间倒序）
     */
    List<AppKey> search(String userId, String appId);
}
