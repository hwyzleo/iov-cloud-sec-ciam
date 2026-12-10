package net.hwyz.iov.cloud.sec.ciam.service.domain.repository;

import net.hwyz.iov.cloud.sec.ciam.service.domain.model.UserProfile;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * 用户资料扩展表仓储接口。
 */
public interface UserProfileRepository {

    /** 根据用户 ID 查询有效资料 */
    Optional<UserProfile> findByUserId(String userId);

    /**
     * 根据用户 ID 集合批量查询有效资料（SEC-CIAM-DSN-CR-011 §16.5）。
     *
     * @param userIds 已去重的用户业务唯一标识集合
     * @return 命中的资料列表，无命中返回空列表
     */
    List<UserProfile> findByUserIds(Collection<String> userIds);

    /** 根据业务 ID 查询 */
    Optional<UserProfile> findByProfileId(String profileId);

    /**
     * 根据昵称查询有效资料（SEC-CIAM-DSN-CR-012 §17.5）。
     * <p>
     * 命中唯一索引 {@code uk_nickname_valid (nickname, row_valid)}，忽略 {@code row_valid=0} 的历史行。
     *
     * @param nickname 已规范化的昵称（调用方保证非空白）
     * @return 命中的有效资料，无命中返回空
     */
    Optional<UserProfile> findByNickname(String nickname);

    /** 插入资料记录 */
    int insert(UserProfile entity);

    /** 根据业务 ID 更新 */
    int updateByProfileId(UserProfile entity);

    /** 根据用户 ID 更新 */
    int updateByUserId(UserProfile entity);

    /** 根据用户 ID 更新昵称（允许写入 NULL 以清空昵称，SEC-CIAM-DSN-CR-012 §17.4） */
    int updateNicknameByUserId(String userId, String nickname);

    /** 物理删除用户资料记录（注销场景） */
    int physicalDeleteByUserId(String userId);
}
