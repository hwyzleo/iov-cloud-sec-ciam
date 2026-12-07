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

    /** 插入资料记录 */
    int insert(UserProfile entity);

    /** 根据业务 ID 更新 */
    int updateByProfileId(UserProfile entity);

    /** 根据用户 ID 更新 */
    int updateByUserId(UserProfile entity);

    /** 物理删除用户资料记录（注销场景） */
    int physicalDeleteByUserId(String userId);
}
