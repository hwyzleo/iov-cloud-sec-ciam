package net.hwyz.iov.cloud.sec.ciam.service.infrastructure.repository;

import net.hwyz.iov.cloud.sec.ciam.service.domain.model.UserProfile;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.persistence.converter.UserProfilePoConverter;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.persistence.mapper.CiamUserProfileMapper;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.persistence.po.UserProfilePo;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.persistence.repository.UserProfileRepositoryImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * 昵称查询仓储单元测试（SEC-CIAM-DSN-CR-012 §17.9 TC012-07）。
 *
 * <p>{@code row_valid=0} 的历史行不被命中由真实 MySQL 集成测试覆盖（TC012-13/15）；
 * 本测试锁定查询委派、转换与空白昵称短路（不查库）。
 */
class UserProfileRepositoryImplTest {

    private CiamUserProfileMapper mapper;
    private UserProfileRepositoryImpl repository;

    @BeforeEach
    void setUp() {
        mapper = mock(CiamUserProfileMapper.class);
        repository = new UserProfileRepositoryImpl(mapper, UserProfilePoConverter.INSTANCE);
    }

    @Test
    @DisplayName("TC012-07 findByNickname 命中有效行并转换领域对象")
    void findByNicknameMapsHit() {
        UserProfilePo po = new UserProfilePo();
        po.setProfileId("p-1");
        po.setUserId("U-1");
        po.setNickname("张三");
        po.setAvatarUrl("https://cdn.example.com/a.png");
        po.setGender(1);
        when(mapper.selectOne(any())).thenReturn(po);

        Optional<UserProfile> found = repository.findByNickname("张三");

        assertTrue(found.isPresent());
        assertEquals("U-1", found.get().getUserId());
        assertEquals("张三", found.get().getNickname());
        assertEquals("https://cdn.example.com/a.png", found.get().getAvatarUrl());
    }

    @Test
    @DisplayName("TC012-07 findByNickname 未命中返回空")
    void findByNicknameReturnsEmptyWhenAbsent() {
        when(mapper.selectOne(any())).thenReturn(null);

        assertTrue(repository.findByNickname("无此人").isEmpty());
    }

    @Test
    @DisplayName("TC012-07 空白昵称短路，不查库（NULL 不参与唯一性）")
    void findByNicknameSkipsBlank() {
        assertTrue(repository.findByNickname(null).isEmpty());
        assertTrue(repository.findByNickname("").isEmpty());
        assertTrue(repository.findByNickname("   ").isEmpty());

        verify(mapper, never()).selectOne(any());
    }
}
