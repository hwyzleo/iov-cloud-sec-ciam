package net.hwyz.iov.cloud.sec.ciam.service.infrastructure.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.persistence.po.AppKeyPo;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;

/**
 * AppKey 表 Mapper（SEC-CIAM-DSN-CR-010 §15.2/§15.6）。
 * <p>
 * 除 MyBatis-Plus 基础能力外，轮换/吊销/惰性过期均为显式条件更新 SQL：
 * 目标状态与 secret_version 参与 WHERE，保证“任意时刻最多一个活跃 Secret”与并发单成功。
 */
@Mapper
public interface CiamAppKeyMapper extends BaseMapper<AppKeyPo> {

    /**
     * 轮换当前活跃 Secret（原地替换 + 版本递增）。
     * <p>
     * 条件固定为 {@code ACTIVE + row_valid=1 + secret_version=expectedVersion + expires_at>now}，
     * 影响 0 行表示并发轮换已先成功或状态/到期不允许，调用方不得重试覆盖他人结果。
     */
    @Update("UPDATE ciam_app_key SET "
            + "app_secret_ciphertext = #{newCiphertext}, "
            + "secret_version = #{newSecretVersion}, "
            + "expires_at = #{newExpiresAt}, "
            + "device_fingerprint = COALESCE(#{deviceFingerprint}, device_fingerprint), "
            + "modify_time = #{now}, "
            + "modify_by = #{modifyBy}, "
            + "row_version = row_version + 1 "
            + "WHERE app_id = #{appId} AND status = 'ACTIVE' AND row_valid = 1 "
            + "AND secret_version = #{expectedVersion} AND expires_at > #{now}")
    int rotate(@Param("appId") String appId,
               @Param("expectedVersion") int expectedVersion,
               @Param("newCiphertext") String newCiphertext,
               @Param("newSecretVersion") int newSecretVersion,
               @Param("newExpiresAt") Instant newExpiresAt,
               @Param("deviceFingerprint") String deviceFingerprint,
               @Param("now") Instant now,
               @Param("modifyBy") String modifyBy);

    /**
     * 已过期行的重新签发（原地重置为 ACTIVE，换新 Secret 并递增版本）。
     * <p>
     * 仅允许 {@code status='EXPIRED'} 且版本与调用方读取值一致的行；已吊销行不可恢复，
     * 由调用方在进入本方法前拒绝（FR-CIAM-010-10/11）。
     */
    @Update("UPDATE ciam_app_key SET "
            + "app_secret_ciphertext = #{newCiphertext}, "
            + "secret_version = #{newSecretVersion}, "
            + "status = 'ACTIVE', "
            + "expires_at = #{newExpiresAt}, "
            + "device_fingerprint = #{deviceFingerprint}, "
            + "modify_time = #{now}, "
            + "modify_by = #{modifyBy}, "
            + "row_version = row_version + 1 "
            + "WHERE app_id = #{appId} AND status = 'EXPIRED' AND row_valid = 1 "
            + "AND secret_version = #{expectedVersion}")
    int reissueExpired(@Param("appId") String appId,
                       @Param("expectedVersion") int expectedVersion,
                       @Param("newCiphertext") String newCiphertext,
                       @Param("newSecretVersion") int newSecretVersion,
                       @Param("newExpiresAt") Instant newExpiresAt,
                       @Param("deviceFingerprint") String deviceFingerprint,
                       @Param("now") Instant now,
                       @Param("modifyBy") String modifyBy);

    /**
     * 吊销（幂等）：仅 ACTIVE/EXPIRED 可进入 REVOKED，已吊销不重复修改。
     */
    @Update("UPDATE ciam_app_key SET "
            + "status = 'REVOKED', "
            + "revoked_at = #{now}, "
            + "revoke_reason = #{reason}, "
            + "modify_time = #{now}, "
            + "modify_by = #{modifyBy}, "
            + "row_version = row_version + 1 "
            + "WHERE app_id = #{appId} AND status IN ('ACTIVE','EXPIRED') AND row_valid = 1")
    int revoke(@Param("appId") String appId,
               @Param("now") Instant now,
               @Param("reason") String reason,
               @Param("modifyBy") String modifyBy);

    /**
     * 惰性过期：仅把“ACTIVE 且已到期”的行置 EXPIRED（不改动吊销语义）。
     */
    @Update("UPDATE ciam_app_key SET "
            + "status = 'EXPIRED', "
            + "modify_time = #{now}, "
            + "row_version = row_version + 1 "
            + "WHERE app_id = #{appId} AND status = 'ACTIVE' AND row_valid = 1 "
            + "AND expires_at <= #{now}")
    int markExpired(@Param("appId") String appId, @Param("now") Instant now);
}
