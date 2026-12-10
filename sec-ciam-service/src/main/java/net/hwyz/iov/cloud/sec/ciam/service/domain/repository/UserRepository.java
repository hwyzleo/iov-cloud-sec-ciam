package net.hwyz.iov.cloud.sec.ciam.service.domain.repository;

import net.hwyz.iov.cloud.framework.common.bean.PageResult;
import net.hwyz.iov.cloud.sec.ciam.api.vo.UserSearchItem;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.User;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.UserSearchCriteria;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * 用户主表仓储接口。
 */
public interface UserRepository {

    /** 根据业务 ID 查询用户 */
    Optional<User> findByUserId(String userId);

    /**
     * 根据业务 ID 集合批量查询用户（SEC-CIAM-DSN-CR-011 §16.5）。
     * <p>单次 {@code IN} 查询；空集合短路返回空列表，不生成 {@code IN ()}；不过滤 {@code user_status}。
     *
     * @param userIds 已去重的用户业务唯一标识集合
     * @return 命中的用户列表，无命中返回空列表
     */
    List<User> findByUserIds(Collection<String> userIds);

    /**
     * 检索用户列表（支持多表条件过滤）
     */
    List<User> search(UserSearchCriteria criteria);

    /**
     * 按昵称模糊检索正常状态用户（SEC-CIAM-DSN-CR-013 §18.3）。
     * <p>昵称 {@code LIKE '%keyword%'}、仅返回 {@code user_status=ACTIVE(1)}、按 {@code u.id DESC} 稳定排序；
     * 必须为数据库物理分页（PageHelper 织入 {@code LIMIT}），禁止全量拉取后内存分页。
     *
     * @param keyword 已规范化的昵称关键词（调用方保证 trim 后长度 1～64）
     * @param page    页码，从 1 开始
     * @param size    页大小
     * @return 分页结果；无命中时 {@code total=0} 且 {@code items} 为空列表（非 null）
     */
    PageResult<UserSearchItem> searchByNickname(String keyword, int page, int size);

    /** 根据用户状态查询列表 */
    List<User> findByUserStatus(int userStatus);

    /** 插入用户记录 */
    int insert(User entity);

    /** 根据业务 ID 更新用户记录 */
    int updateByUserId(User entity);

    /** 物理删除用户主档记录（注销场景） */
    int physicalDeleteByUserId(String userId);
}
