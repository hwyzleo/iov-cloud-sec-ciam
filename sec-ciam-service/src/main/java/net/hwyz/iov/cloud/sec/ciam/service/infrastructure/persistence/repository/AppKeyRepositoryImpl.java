package net.hwyz.iov.cloud.sec.ciam.service.infrastructure.persistence.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.AppKey;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.AppKeyRepository;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.persistence.converter.AppKeyPoConverter;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.persistence.mapper.CiamAppKeyMapper;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.persistence.po.AppKeyPo;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * AppKey 仓储实现（SEC-CIAM-DSN-CR-010 §15.2）。
 * <p>
 * 轮换/吊销/惰性过期一律条件更新，不做“先查后改”的非原子判断；影响行数交由上层解释。
 */
@Repository
@RequiredArgsConstructor
public class AppKeyRepositoryImpl implements AppKeyRepository {

    private final CiamAppKeyMapper mapper;
    private final AppKeyPoConverter converter;

    @Override
    public Optional<AppKey> findByAppId(String appId) {
        if (appId == null || appId.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(mapper.selectOne(new LambdaQueryWrapper<AppKeyPo>()
                        .eq(AppKeyPo::getAppId, appId)
                        .eq(AppKeyPo::getRowValid, 1)))
                .map(converter::toDomain);
    }

    @Override
    public Optional<AppKey> findByOwner(String userId, String clientId, String deviceId) {
        if (userId == null || clientId == null || deviceId == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(mapper.selectOne(new LambdaQueryWrapper<AppKeyPo>()
                        .eq(AppKeyPo::getUserId, userId)
                        .eq(AppKeyPo::getClientId, clientId)
                        .eq(AppKeyPo::getDeviceId, deviceId)
                        .eq(AppKeyPo::getRowValid, 1)))
                .map(converter::toDomain);
    }

    @Override
    public int insert(AppKey appKey) {
        return mapper.insert(converter.toPo(appKey));
    }

    @Override
    public int rotate(String appId, int expectedVersion, String newCiphertext, int newSecretVersion,
                      Instant newExpiresAt, String deviceFingerprint, Instant now, String modifyBy) {
        return mapper.rotate(appId, expectedVersion, newCiphertext, newSecretVersion,
                newExpiresAt, deviceFingerprint, now, modifyBy);
    }

    @Override
    public int reissueExpired(String appId, int expectedVersion, String newCiphertext, int newSecretVersion,
                              Instant newExpiresAt, String deviceFingerprint, Instant now, String modifyBy) {
        return mapper.reissueExpired(appId, expectedVersion, newCiphertext, newSecretVersion,
                newExpiresAt, deviceFingerprint, now, modifyBy);
    }

    @Override
    public int revoke(String appId, Instant now, String reason, String modifyBy) {
        return mapper.revoke(appId, now, reason, modifyBy);
    }

    /**
     * 惰性过期使用独立事务：查询/轮换路径在判定过期后会以业务异常结束，
     * 若与业务事务同生共死则 EXPIRED 状态会被回滚掉，导致“每次查询都重新判定”且状态永不落库。
     * 独立事务只提交状态收敛，不影响外层业务结果与 Secret 材料。
     */
    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public int markExpired(String appId, Instant now) {
        return mapper.markExpired(appId, now);
    }

    @Override
    public List<AppKey> search(String userId, String appId) {
        LambdaQueryWrapper<AppKeyPo> wrapper = new LambdaQueryWrapper<AppKeyPo>()
                .eq(AppKeyPo::getRowValid, 1);
        if (userId != null && !userId.isBlank()) {
            wrapper.eq(AppKeyPo::getUserId, userId.trim());
        }
        if (appId != null && !appId.isBlank()) {
            wrapper.eq(AppKeyPo::getAppId, appId.trim());
        }
        wrapper.orderByDesc(AppKeyPo::getIssuedAt);
        return mapper.selectList(wrapper).stream().map(converter::toDomain).toList();
    }
}
