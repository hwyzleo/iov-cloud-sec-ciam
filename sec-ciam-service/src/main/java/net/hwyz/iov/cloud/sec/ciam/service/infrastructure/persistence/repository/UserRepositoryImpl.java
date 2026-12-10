package net.hwyz.iov.cloud.sec.ciam.service.infrastructure.persistence.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.github.pagehelper.PageHelper;
import com.github.pagehelper.PageInfo;
import lombok.RequiredArgsConstructor;
import net.hwyz.iov.cloud.framework.common.bean.PageResult;
import net.hwyz.iov.cloud.sec.ciam.api.vo.UserSearchItem;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.User;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.UserSearchCriteria;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.UserRepository;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.persistence.converter.UserPoConverter;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.persistence.mapper.CiamUserMapper;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.persistence.po.UserPo;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.persistence.po.UserSearchItemPo;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
@RequiredArgsConstructor
public class UserRepositoryImpl implements UserRepository {

    private final CiamUserMapper mapper;
    private final UserPoConverter userPoConverter;

    @Override
    public Optional<User> findByUserId(String userId) {
        UserPo po = mapper.selectOne(
                new LambdaQueryWrapper<UserPo>()
                        .eq(UserPo::getUserId, userId)
                        .eq(UserPo::getRowValid, 1));
        return Optional.ofNullable(userPoConverter.toDomain(po));
    }

    @Override
    public List<User> findByUserIds(Collection<String> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            return List.of();
        }
        List<UserPo> pos = mapper.selectList(
                new LambdaQueryWrapper<UserPo>()
                        .in(UserPo::getUserId, userIds)
                        .eq(UserPo::getRowValid, 1));
        return pos.stream().map(userPoConverter::toDomain).toList();
    }

    @Override
    public List<User> search(UserSearchCriteria criteria) {
        List<UserPo> pos = mapper.searchUsers(
                criteria.getUserId(),
                criteria.getIdentityType(),
                criteria.getIdentityValue(),
                criteria.getNickname(),
                criteria.getRegisterSource(),
                criteria.getUserStatus(),
                criteria.getStartTime(),
                criteria.getEndTime());
        return pos.stream().map(userPoConverter::toDomain).toList();
    }

    @Override
    public List<User> findByUserStatus(int userStatus) {
        List<UserPo> pos = mapper.selectList(
                new LambdaQueryWrapper<UserPo>()
                        .eq(UserPo::getUserStatus, userStatus)
                        .eq(UserPo::getRowValid, 1));
        return pos.stream().map(userPoConverter::toDomain).toList();
    }

    /**
     * 按昵称模糊检索正常状态用户（SEC-CIAM-DSN-CR-013 §18.3）。
     * <p>物理分页由 PageHelper 织入：{@code startPage} 后紧邻的查询自动附加 {@code LIMIT}，
     * {@code total} 由分页插件 count 语句得到；即使无命中也会保留准确计数。
     * <p>{@code clearPage()} 必须在 finally 中执行，避免分页状态泄漏到同线程后续查询。
     */
    @Override
    public PageResult<UserSearchItem> searchByNickname(String keyword, int page, int size) {
        PageHelper.startPage(page, size);
        try {
            List<UserSearchItemPo> rows = mapper.searchByNickname(keyword);
            PageInfo<UserSearchItemPo> pageInfo = new PageInfo<>(rows);
            List<UserSearchItem> items = rows.stream()
                    .map(po -> UserSearchItem.builder()
                            .userId(po.getUserId())
                            .nickname(po.getNickname())
                            .avatarUrl(po.getAvatarUrl())
                            .build())
                    .toList();
            return new PageResult<>(items, pageInfo.getTotal(), page, size);
        } finally {
            PageHelper.clearPage();
        }
    }

    @Override
    public int insert(User entity) {
        return mapper.insert(userPoConverter.toPo(entity));
    }

    @Override
    public int updateByUserId(User entity) {
        UserPo po = userPoConverter.toPo(entity);
        return mapper.update(po,
                new LambdaUpdateWrapper<UserPo>()
                        .eq(UserPo::getUserId, po.getUserId()));
    }

    @Override
    public int physicalDeleteByUserId(String userId) {
        return mapper.delete(
                new LambdaQueryWrapper<UserPo>()
                        .eq(UserPo::getUserId, userId));
    }
}
