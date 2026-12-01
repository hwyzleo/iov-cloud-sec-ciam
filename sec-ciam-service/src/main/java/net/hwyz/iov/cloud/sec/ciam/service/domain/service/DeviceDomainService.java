package net.hwyz.iov.cloud.sec.ciam.service.domain.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.hwyz.iov.cloud.framework.common.exception.BusinessException;
import net.hwyz.iov.cloud.framework.common.util.DateTimeUtil;
import net.hwyz.iov.cloud.sec.ciam.service.application.dto.DeviceInfoDto;
import net.hwyz.iov.cloud.sec.ciam.service.common.exception.CiamErrorCode;
import net.hwyz.iov.cloud.sec.ciam.service.domain.enums.DeviceStatus;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.Device;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.DeviceRepository;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Optional;

/**
 * 设备领域服务 — 负责设备的注册、更新、当前归属与最近活跃事实。
 * <p>
 * SEC-CIAM-DSN-CR-009 D009-02/D009-05/D009-06：
 * <ul>
 *   <li>登录成功同时写 {@code last_login_time} 与 {@code last_seen_time}（同一事件时刻）；</li>
 *   <li>已存在设备由另一账号登录时，把唯一设备行的当前归属转移为当前账号；</li>
 *   <li>归属判定基于持久化 {@code user_id}，不采信请求体或旧 Token 自报；</li>
 *   <li>以行锁串行化同一设备的归属决策，等待后重新读取当前 {@code user_id}；</li>
 *   <li>写入一律按 deviceId 定向执行，不用全列对象快照覆盖 CR-008 推送列。</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DeviceDomainService {

    private final DeviceRepository deviceRepository;

    /**
     * 记录或更新设备信息（含当前归属决策）。
     *
     * @param userId     用户业务唯一标识
     * @param deviceId   设备标识
     * @param deviceInfo 设备信息对象
     * @return 记录结果；设备信息缺失时返回 {@code null} 并跳过（与既有行为一致）
     */
    public DeviceRecordResult recordDevice(String userId, String deviceId, DeviceInfoDto deviceInfo) {
        if (deviceInfo == null || (deviceInfo.getDeviceId() == null && deviceInfo.getDeviceFingerprint() == null)) {
            log.warn("设备信息为空或缺少唯一标识，跳过记录：userId={}", userId);
            return null;
        }

        if (deviceId == null || deviceId.isBlank()) {
            // 如果没传 deviceId，根据指纹或其它信息生成
            deviceId = "DEV_" + Math.abs((deviceInfo.getDeviceFingerprint() != null ?
                    deviceInfo.getDeviceFingerprint() : deviceInfo.toString()).hashCode());
        }

        // 一个事件需要更新多个活跃字段时使用同一事件时刻
        Instant eventTime = DateTimeUtil.getNowInstant();
        String appVersion = deviceInfo.getAppVersion();
        String language = deviceInfo.getLanguage();

        Optional<Device> deviceOpt = deviceRepository.findByDeviceIdForUpdate(deviceId);
        if (deviceOpt.isPresent()) {
            return applyExistingDevice(userId, deviceId, deviceOpt.get(), eventTime, appVersion, language);
        }

        Device device = Device.builder()
                .deviceId(deviceId)
                .userId(userId)
                .clientType(deviceInfo.getClientType())
                .clientId(deviceInfo.getClientId())
                .deviceName(deviceInfo.getDeviceName())
                .deviceOs(deviceInfo.getDeviceOs())
                .appVersion(appVersion)
                .language(language)
                .deviceFingerprint(deviceInfo.getDeviceFingerprint())
                .deviceStatus(DeviceStatus.ACTIVE.getCode())
                .firstLoginTime(eventTime)
                .lastLoginTime(eventTime)
                .lastSeenTime(eventTime)
                .description("Created by recordDevice")
                .build();
        try {
            deviceRepository.insert(device);
            log.info("记录新设备：deviceId={}, userId={}", deviceId, userId);
            return new DeviceRecordResult(deviceId, false, null);
        } catch (DuplicateKeyException e) {
            // 并发首次登录（同一设备）：唯一约束冲突后回退，必须进入同一归属决策，
            // 不能在并发回退中只更新 lastLogin 而跳过归属转移（D009-06）
            log.info("设备已由并发请求创建，回退为归属决策：deviceId={}, userId={}", deviceId, userId);
            Device existing = deviceRepository.findByDeviceIdForUpdate(deviceId)
                    .orElseThrow(() -> new BusinessException(CiamErrorCode.INTERNAL_ERROR,
                            "设备并发创建后读取失败"));
            return applyExistingDevice(userId, deviceId, existing, eventTime, appVersion, language);
        }
    }

    /**
     * 已存在设备的登录事实与归属决策（调用方必须已持有该设备行锁）。
     */
    private DeviceRecordResult applyExistingDevice(String userId,
                                                   String deviceId,
                                                   Device device,
                                                   Instant eventTime,
                                                   String appVersion,
                                                   String language) {
        String formerUserId = device.getUserId();
        boolean ownershipChanged = formerUserId != null && !formerUserId.equals(userId);

        if (ownershipChanged) {
            int affected = deviceRepository.transferOwnershipAndRecordLogin(
                    deviceId, formerUserId, userId, eventTime, appVersion, language);
            if (affected != 1) {
                // 行锁下重读的归属与条件更新不一致属逻辑异常，整体回滚，不返回部分成功
                throw new BusinessException(CiamErrorCode.INTERNAL_ERROR, "设备归属转移未命中");
            }
            log.info("设备当前归属已转移：deviceId={}, formerUserIdHash={}, newUserIdHash={}",
                    deviceId, Integer.toHexString(formerUserId.hashCode()),
                    Integer.toHexString(String.valueOf(userId).hashCode()));
            return new DeviceRecordResult(deviceId, true, formerUserId);
        }

        int affected = deviceRepository.recordLoginFact(deviceId, eventTime, appVersion, language);
        if (affected == 0) {
            // 行锁内重读的合法设备必然可更新；影响 0 行视为并发/数据异常，避免静默跳过活跃事实
            throw new BusinessException(CiamErrorCode.INTERNAL_ERROR, "设备登录事实更新未命中");
        }
        log.info("更新设备登录信息：deviceId={}, userId={}", deviceId, userId);
        return new DeviceRecordResult(deviceId, false, null);
    }

    /**
     * 定向推进设备最近活跃时间（SEC-CIAM-DSN-CR-009 D009-02）。
     * <p>
     * 调用前必须已完成设备存在性/归属/客户端校验。影响 0 行可能是因为设备行已不存在，
     * 或已存在不早于本次事件的时刻（幂等）—— 后者不得误报为业务未命中。
     *
     * @param deviceId  设备业务唯一标识
     * @param eventTime 事件时刻（与同一事件其它活跃字段使用同一值）
     */
    public void touchLastSeenTime(String deviceId, Instant eventTime) {
        if (deviceId == null || deviceId.isBlank() || eventTime == null) {
            return;
        }
        int affected = deviceRepository.touchLastSeenTime(deviceId.trim(), eventTime);
        if (affected == 0) {
            log.debug("设备最近活跃时间未推进（幂等或设备不存在）：deviceId={}", deviceId);
        }
    }

    /**
     * 切换设备语言。
     *
     * @param userId   用户业务唯一标识
     * @param deviceId 设备标识
     * @param language 语言代码，如 zh-CN, en-US
     */
    public void changeLanguage(String userId, String deviceId, String language) {
        Optional<Device> deviceOpt = deviceRepository.findByDeviceId(deviceId);
        if (deviceOpt.isPresent()) {
            Device device = deviceOpt.get();
            device.setLanguage(language);
            deviceRepository.updateByDeviceId(device);
            log.info("切换设备语言：deviceId={}, userId={}, language={}", deviceId, userId, language);
        } else {
            log.warn("设备不存在，无法切换语言：deviceId={}, userId={}", deviceId, userId);
        }
    }
}
