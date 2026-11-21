package net.hwyz.iov.cloud.sec.ciam.service.infrastructure.persistence.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import lombok.RequiredArgsConstructor;
import net.hwyz.iov.cloud.sec.ciam.service.domain.enums.DeviceSessionStatus;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.DeviceSession;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.DeviceSessionRepository;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.persistence.converter.DeviceSessionPoConverter;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.persistence.mapper.CiamDeviceSessionMapper;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.persistence.po.DeviceSessionPo;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * IVI 设备会话仓储实现（SEC-CIAM-DSN-CR-005）。
 * <p>
 * 所有状态收敛均为条件更新（{@code session_status=1} 参与 WHERE），
 * 不做“先查后改”的非原子判断；影响行数由调用方用于并发冲突识别。
 */
@Repository
@RequiredArgsConstructor
public class DeviceSessionRepositoryImpl implements DeviceSessionRepository {

    private final CiamDeviceSessionMapper mapper;
    private final DeviceSessionPoConverter converter;

    @Override
    public Optional<DeviceSession> findBySessionId(String sessionId) {
        return Optional.ofNullable(mapper.selectOne(new LambdaQueryWrapper<DeviceSessionPo>()
                        .eq(DeviceSessionPo::getSessionId, sessionId)
                        .eq(DeviceSessionPo::getRowValid, 1)))
                .map(converter::toDomain);
    }

    @Override
    public List<DeviceSession> findByDeviceIdAndStatus(String deviceId, int sessionStatus) {
        return mapper.selectList(new LambdaQueryWrapper<DeviceSessionPo>()
                        .eq(DeviceSessionPo::getDeviceId, deviceId)
                        .eq(DeviceSessionPo::getSessionStatus, sessionStatus)
                        .eq(DeviceSessionPo::getRowValid, 1)
                        .orderByDesc(DeviceSessionPo::getIssuedAt))
                .stream().map(converter::toDomain).toList();
    }

    @Override
    public int supersedeActiveByDeviceId(String deviceId, Instant now, String reason) {
        return mapper.update(null, new LambdaUpdateWrapper<DeviceSessionPo>()
                .eq(DeviceSessionPo::getDeviceId, deviceId)
                .eq(DeviceSessionPo::getSessionStatus, DeviceSessionStatus.ACTIVE.getCode())
                .eq(DeviceSessionPo::getRowValid, 1)
                .set(DeviceSessionPo::getSessionStatus, DeviceSessionStatus.EXPIRED.getCode())
                .set(DeviceSessionPo::getRevokedAt, now)
                .set(DeviceSessionPo::getRevokeReason, reason)
                .set(DeviceSessionPo::getModifyTime, now)
                .setSql("row_version = row_version + 1"));
    }

    @Override
    public int revokeActiveBySessionId(String sessionId, Instant now, String reason) {
        return mapper.update(null, new LambdaUpdateWrapper<DeviceSessionPo>()
                .eq(DeviceSessionPo::getSessionId, sessionId)
                .eq(DeviceSessionPo::getSessionStatus, DeviceSessionStatus.ACTIVE.getCode())
                .eq(DeviceSessionPo::getRowValid, 1)
                .set(DeviceSessionPo::getSessionStatus, DeviceSessionStatus.REVOKED.getCode())
                .set(DeviceSessionPo::getRevokedAt, now)
                .set(DeviceSessionPo::getRevokeReason, reason)
                .set(DeviceSessionPo::getModifyTime, now)
                .setSql("row_version = row_version + 1"));
    }

    @Override
    public int revokeActiveByDeviceId(String deviceId, Instant now, String reason) {
        return mapper.update(null, new LambdaUpdateWrapper<DeviceSessionPo>()
                .eq(DeviceSessionPo::getDeviceId, deviceId)
                .eq(DeviceSessionPo::getSessionStatus, DeviceSessionStatus.ACTIVE.getCode())
                .eq(DeviceSessionPo::getRowValid, 1)
                .set(DeviceSessionPo::getSessionStatus, DeviceSessionStatus.REVOKED.getCode())
                .set(DeviceSessionPo::getRevokedAt, now)
                .set(DeviceSessionPo::getRevokeReason, reason)
                .set(DeviceSessionPo::getModifyTime, now)
                .setSql("row_version = row_version + 1"));
    }

    @Override
    public int insert(DeviceSession session) {
        return mapper.insert(converter.toPo(session));
    }

    @Override
    public int countActiveByDeviceId(String deviceId, Instant now) {
        Long count = mapper.selectCount(new LambdaQueryWrapper<DeviceSessionPo>()
                .eq(DeviceSessionPo::getDeviceId, deviceId)
                .eq(DeviceSessionPo::getSessionStatus, DeviceSessionStatus.ACTIVE.getCode())
                .eq(DeviceSessionPo::getRowValid, 1)
                .gt(DeviceSessionPo::getExpireTime, now));
        return count == null ? 0 : count.intValue();
    }
}
