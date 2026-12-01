package net.hwyz.iov.cloud.sec.ciam.service.infrastructure.persistence.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import lombok.RequiredArgsConstructor;
import net.hwyz.iov.cloud.sec.ciam.service.application.assembler.DeviceAssembler;
import net.hwyz.iov.cloud.sec.ciam.service.domain.enums.ClientType;
import net.hwyz.iov.cloud.sec.ciam.service.domain.enums.DeviceStatus;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.Device;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.DevicePushEndpoint;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.DeviceSearchCriteria;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.DeviceRepository;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.persistence.mapper.CiamDeviceMapper;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.persistence.po.DevicePo;
import net.hwyz.iov.cloud.framework.web.util.PageUtil;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
@RequiredArgsConstructor
public class DeviceRepositoryImpl implements DeviceRepository {

    private final CiamDeviceMapper mapper;
    private final DeviceAssembler deviceMapper = DeviceAssembler.INSTANCE;

    @Override
    public Optional<Device> findByDeviceId(String deviceId) {
        DevicePo entity = mapper.selectOne(
                new LambdaQueryWrapper<DevicePo>()
                        .eq(DevicePo::getDeviceId, deviceId)
                        .eq(DevicePo::getRowValid, 1));
        return Optional.ofNullable(deviceMapper.toDomain(entity));
    }

    @Override
    public List<Device> findByUserIdAndStatus(String userId, int deviceStatus) {
        List<DevicePo> entities = mapper.selectList(
                new LambdaQueryWrapper<DevicePo>()
                        .eq(DevicePo::getUserId, userId)
                        .eq(DevicePo::getDeviceStatus, deviceStatus)
                        .eq(DevicePo::getRowValid, 1));
        return PageUtil.convert(entities, deviceMapper::toDomain);
    }

    @Override
    public List<Device> findByUserId(String userId) {
        List<DevicePo> entities = mapper.selectList(
                new LambdaQueryWrapper<DevicePo>()
                        .eq(DevicePo::getUserId, userId)
                        .eq(DevicePo::getRowValid, 1));
        return PageUtil.convert(entities, deviceMapper::toDomain);
    }

    @Override
    public List<Device> search(DeviceSearchCriteria criteria) {
        LambdaQueryWrapper<DevicePo> wrapper = new LambdaQueryWrapper<DevicePo>()
                .eq(DevicePo::getRowValid, 1)
                .eq(criteria.getDeviceId() != null, DevicePo::getDeviceId, criteria.getDeviceId())
                .eq(criteria.getUserId() != null, DevicePo::getUserId, criteria.getUserId())
                .eq(criteria.getClientType() != null, DevicePo::getClientType, criteria.getClientType())
                .eq(criteria.getClientId() != null, DevicePo::getClientId, criteria.getClientId())
                .like(criteria.getDeviceName() != null, DevicePo::getDeviceName, criteria.getDeviceName())
                .like(criteria.getDeviceOs() != null, DevicePo::getDeviceOs, criteria.getDeviceOs())
                .eq(criteria.getDeviceStatus() != null, DevicePo::getDeviceStatus, criteria.getDeviceStatus())
                .eq(criteria.getTrustedFlag() != null, DevicePo::getTrustedFlag, Boolean.TRUE.equals(criteria.getTrustedFlag()) ? 1 : 0)
                .eq(criteria.getLanguage() != null, DevicePo::getLanguage, criteria.getLanguage())
                .ge(criteria.getStartTime() != null, DevicePo::getCreateTime, criteria.getStartTime() != null ? criteria.getStartTime().toInstant() : null)
                .le(criteria.getEndTime() != null, DevicePo::getCreateTime, criteria.getEndTime() != null ? criteria.getEndTime().toInstant() : null);

        List<DevicePo> entities = mapper.selectList(wrapper);
        return PageUtil.convert(entities, deviceMapper::toDomain);
    }

    @Override
    public Optional<Device> findByDeviceFingerprint(String deviceFingerprint) {
        DevicePo entity = mapper.selectOne(
                new LambdaQueryWrapper<DevicePo>()
                        .eq(DevicePo::getDeviceFingerprint, deviceFingerprint)
                        .eq(DevicePo::getRowValid, 1));
        return Optional.ofNullable(deviceMapper.toDomain(entity));
    }

    @Override
    public int insert(Device device) {
        DevicePo entity = deviceMapper.toDo(device);
        return mapper.insert(entity);
    }

    @Override
    public int updateByDeviceId(Device device) {
        DevicePo entity = deviceMapper.toDo(device);
        return mapper.update(entity,
                new LambdaUpdateWrapper<DevicePo>()
                        .eq(DevicePo::getDeviceId, entity.getDeviceId()));
    }

    // ---- 设备最近活跃与当前归属（SEC-CIAM-DSN-CR-009）----

    @Override
    public Optional<Device> findByDeviceIdForUpdate(String deviceId) {
        DevicePo entity = mapper.selectOne(new LambdaQueryWrapper<DevicePo>()
                .eq(DevicePo::getDeviceId, deviceId)
                .eq(DevicePo::getRowValid, 1)
                .last("FOR UPDATE"));
        return Optional.ofNullable(deviceMapper.toDomain(entity));
    }

    @Override
    public int recordLoginFact(String deviceId, Instant eventTime, String appVersion, String language) {
        return mapper.recordLoginFact(deviceId, eventTime, appVersion, language);
    }

    @Override
    public int transferOwnershipAndRecordLogin(String deviceId, String expectedUserId, String newUserId,
                                               Instant eventTime, String appVersion, String language) {
        return mapper.transferOwnershipAndRecordLogin(deviceId, expectedUserId, newUserId,
                eventTime, appVersion, language);
    }

    @Override
    public int touchLastSeenTime(String deviceId, Instant eventTime) {
        return mapper.touchLastSeenIfLater(deviceId, eventTime);
    }

    // ---- 设备推送端点（SEC-CIAM-DSN-CR-008 D008-02）----

    @Override
    public Optional<DevicePushEndpoint> findPushEndpointByDeviceId(String deviceId) {
        DevicePo entity = mapper.selectOne(new LambdaQueryWrapper<DevicePo>()
                .select(DevicePo::getDeviceId, DevicePo::getUserId, DevicePo::getClientId,
                        DevicePo::getClientType, DevicePo::getDeviceOs, DevicePo::getDeviceStatus,
                        DevicePo::getPushToken, DevicePo::getPushChannel, DevicePo::getPushAppId,
                        DevicePo::getPushUpdatedTime, DevicePo::getLastLoginTime)
                .eq(DevicePo::getDeviceId, deviceId)
                .eq(DevicePo::getRowValid, 1));
        return Optional.ofNullable(toPushEndpoint(entity));
    }

    @Override
    public List<DevicePushEndpoint> findPushTargetsByUserId(String userId) {
        List<DevicePo> entities = mapper.selectList(new LambdaQueryWrapper<DevicePo>()
                .select(DevicePo::getDeviceId, DevicePo::getUserId, DevicePo::getClientId,
                        DevicePo::getClientType, DevicePo::getDeviceOs, DevicePo::getDeviceStatus,
                        DevicePo::getPushToken, DevicePo::getPushChannel, DevicePo::getPushAppId,
                        DevicePo::getPushUpdatedTime, DevicePo::getLastLoginTime)
                .eq(DevicePo::getUserId, userId)
                .eq(DevicePo::getClientType, ClientType.MOBILE.getCode())
                .eq(DevicePo::getDeviceStatus, DeviceStatus.ACTIVE.getCode())
                .eq(DevicePo::getRowValid, 1)
                .isNotNull(DevicePo::getPushToken));
        return entities.stream()
                .map(this::toPushEndpoint)
                .filter(endpoint -> endpoint != null && endpoint.isPushConfigured())
                .toList();
    }

    @Override
    public List<DevicePushEndpoint> findPushEndpointsByUserId(String userId) {
        List<DevicePo> entities = mapper.selectList(new LambdaQueryWrapper<DevicePo>()
                .select(DevicePo::getDeviceId, DevicePo::getUserId, DevicePo::getClientId,
                        DevicePo::getClientType, DevicePo::getDeviceOs, DevicePo::getDeviceStatus,
                        DevicePo::getPushToken, DevicePo::getPushChannel, DevicePo::getPushAppId,
                        DevicePo::getPushUpdatedTime, DevicePo::getLastLoginTime)
                .eq(DevicePo::getUserId, userId)
                .eq(DevicePo::getRowValid, 1));
        return entities.stream()
                .map(this::toPushEndpoint)
                .filter(endpoint -> endpoint != null)
                .toList();
    }

    @Override
    public List<DevicePushEndpoint> findPushEndpointsByDeviceIds(java.util.Collection<String> deviceIds) {
        if (deviceIds == null || deviceIds.isEmpty()) {
            return List.of();
        }
        List<DevicePo> entities = mapper.selectList(new LambdaQueryWrapper<DevicePo>()
                .select(DevicePo::getDeviceId, DevicePo::getUserId, DevicePo::getClientId,
                        DevicePo::getClientType, DevicePo::getDeviceOs, DevicePo::getDeviceStatus,
                        DevicePo::getPushToken, DevicePo::getPushChannel, DevicePo::getPushAppId,
                        DevicePo::getPushUpdatedTime, DevicePo::getLastLoginTime)
                .in(DevicePo::getDeviceId, deviceIds)
                .eq(DevicePo::getRowValid, 1));
        return entities.stream()
                .map(this::toPushEndpoint)
                .filter(endpoint -> endpoint != null)
                .toList();
    }

    @Override
    public int updatePushEndpoint(String deviceId, String pushTokenCipher, String pushChannel,
                                 String pushAppId, Instant pushUpdatedTime) {
        return mapper.update(null, new LambdaUpdateWrapper<DevicePo>()
                .eq(DevicePo::getDeviceId, deviceId)
                .eq(DevicePo::getRowValid, 1)
                .set(DevicePo::getPushToken, pushTokenCipher)
                .set(DevicePo::getPushChannel, pushChannel)
                .set(DevicePo::getPushAppId, pushAppId)
                .set(DevicePo::getPushUpdatedTime, pushUpdatedTime));
    }

    @Override
    public int clearPushEndpointOnReport(String deviceId, Instant pushUpdatedTime) {
        return mapper.update(null, new LambdaUpdateWrapper<DevicePo>()
                .eq(DevicePo::getDeviceId, deviceId)
                .eq(DevicePo::getRowValid, 1)
                .set(DevicePo::getPushToken, null)
                .set(DevicePo::getPushChannel, null)
                .set(DevicePo::getPushAppId, null)
                .set(DevicePo::getPushUpdatedTime, pushUpdatedTime));
    }

    @Override
    public int clearPushEndpointIfTokenMatches(String deviceId, String expectedPushTokenCipher) {
        return mapper.update(null, new LambdaUpdateWrapper<DevicePo>()
                .eq(DevicePo::getDeviceId, deviceId)
                .eq(DevicePo::getRowValid, 1)
                .eq(DevicePo::getPushToken, expectedPushTokenCipher)
                .set(DevicePo::getPushToken, null)
                .set(DevicePo::getPushChannel, null)
                .set(DevicePo::getPushAppId, null));
    }

    @Override
    public int clearPushEndpointsByUserId(String userId) {
        return mapper.update(null, new LambdaUpdateWrapper<DevicePo>()
                .eq(DevicePo::getUserId, userId)
                .eq(DevicePo::getRowValid, 1)
                .set(DevicePo::getPushToken, null)
                .set(DevicePo::getPushChannel, null)
                .set(DevicePo::getPushAppId, null)
                .set(DevicePo::getPushUpdatedTime, null));
    }

    private DevicePushEndpoint toPushEndpoint(DevicePo entity) {
        if (entity == null) {
            return null;
        }
        return DevicePushEndpoint.builder()
                .deviceId(entity.getDeviceId())
                .userId(entity.getUserId())
                .clientId(entity.getClientId())
                .clientType(entity.getClientType())
                .deviceOs(entity.getDeviceOs())
                .deviceStatus(entity.getDeviceStatus())
                .pushTokenCipher(entity.getPushToken())
                .pushChannel(entity.getPushChannel())
                .pushAppId(entity.getPushAppId())
                .pushUpdatedTime(entity.getPushUpdatedTime())
                .lastLoginTime(entity.getLastLoginTime())
                .build();
    }
}
