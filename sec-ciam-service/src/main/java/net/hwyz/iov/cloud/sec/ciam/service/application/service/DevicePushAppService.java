package net.hwyz.iov.cloud.sec.ciam.service.application.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.hwyz.iov.cloud.framework.common.exception.BusinessException;
import net.hwyz.iov.cloud.framework.common.util.DateTimeUtil;
import net.hwyz.iov.cloud.sec.ciam.api.vo.PushTargetVo;
import net.hwyz.iov.cloud.sec.ciam.service.common.audit.AuditEvent;
import net.hwyz.iov.cloud.sec.ciam.service.common.audit.AuditEventType;
import net.hwyz.iov.cloud.sec.ciam.service.common.audit.AuditLogger;
import net.hwyz.iov.cloud.sec.ciam.service.common.exception.CiamErrorCode;
import net.hwyz.iov.cloud.sec.ciam.service.common.security.FieldEncryptor;
import net.hwyz.iov.cloud.sec.ciam.service.domain.enums.ClientType;
import net.hwyz.iov.cloud.sec.ciam.service.domain.enums.PushChannel;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.DevicePushEndpoint;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.DeviceRepository;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.DevicePushDomainService;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.DevicePushReportCommand;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 设备推送端点应用服务（SEC-CIAM-DSN-CR-008 D008-02～D008-09）。
 * <p>
 * 职责边界：
 * <ul>
 *   <li>CIAM 只保存与提供“推送端点事实”：存储、上报、查询、失效标记、生命周期清理；</li>
 *   <li>不调用任何推送通道、不引入厂商 SDK、不做消息编排与发送策略；</li>
 *   <li>token 以 {@link FieldEncryptor} AES-256-GCM 可逆加密落库（需供受信 UMR 取回原值），
 *       不使用哈希替代；日志、审计与 MPT 最多出现后 4 位。</li>
 * </ul>
 * 并发语义：上报按 deviceId 定向覆盖（随机 IV 使相同明文密文不同属预期）；
 * 失效回写使用“密文条件清除”，旧失效结论不会误删新上报的 token。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DevicePushAppService {

    private final DeviceRepository deviceRepository;
    private final FieldEncryptor fieldEncryptor;
    private final DevicePushDomainService pushDomainService;
    private final AuditLogger auditLogger;

    // ---- 上报与清除（US-CIAM-008-01）----

    /**
     * 上报或清除当前设备的推送端点（幂等，按 deviceId 覆盖）。
     *
     * @param command 上报命令（认证上下文 + 请求体）
     * @throws BusinessException 参数非法、越权、客户端不一致或设备不存在
     */
    @Transactional(rollbackFor = Exception.class)
    public void reportEndpoint(DevicePushReportCommand command) {
        requireMobileContext(command);

        String deviceId = requireDeviceId(command.getDeviceId());
        DevicePushEndpoint endpoint = deviceRepository.findPushEndpointByDeviceId(deviceId)
                .orElseThrow(() -> new BusinessException(CiamErrorCode.FORBIDDEN, "设备不存在或不属于当前用户"));
        if (endpoint.getUserId() == null || !endpoint.getUserId().equals(command.getUserId())) {
            // 不区分“设备不存在”和“不属于当前用户”，避免设备号枚举
            log.warn("[device-push] 上报被拒绝：设备归属不符 maskedDeviceId={}",
                    pushDomainService.maskDeviceId(deviceId));
            throw new BusinessException(CiamErrorCode.FORBIDDEN, "设备不存在或不属于当前用户");
        }
        if (endpoint.getClientType() == null
                || !ClientType.MOBILE.getCode().equals(endpoint.getClientType())) {
            // 推送端点只属于手机端设备事实，拒绝把 token 挂到车机/其它终端行上
            log.warn("[device-push] 上报被拒绝：设备非手机端 maskedDeviceId={} clientType={}",
                    pushDomainService.maskDeviceId(deviceId), endpoint.getClientType());
            throw new BusinessException(CiamErrorCode.FORBIDDEN, "仅手机端设备可上报推送端点");
        }

        PushChannel channel = pushDomainService.requireChannel(command.getChannel());
        String appId = pushDomainService.requireAppId(
                command.getAppId(), command.getAuthenticatedClientId(), endpoint.getClientId());
        String plainToken = pushDomainService.normalizePushToken(command.getPushToken());
        Instant now = DateTimeUtil.getNowInstant();

        if (plainToken.isEmpty()) {
            int affected = deviceRepository.clearPushEndpointOnReport(deviceId, now);
            if (affected == 0) {
                throw new BusinessException(CiamErrorCode.DEVICE_NOT_FOUND, "设备不存在或已失效");
            }
            touchLastSeen(deviceId, now);
            log.info("[device-push] 推送端点已清除 maskedDeviceId={} channel={} appId={} os={}",
                    pushDomainService.maskDeviceId(deviceId), channel.getCode(), appId, command.getOs());
            audit(AuditEventType.DEVICE_PUSH_ENDPOINT_CLEARED, command, endpoint.getClientType(),
                    "channel=" + channel.getCode() + ",appId=" + appId);
            return;
        }

        String cipher = encrypt(plainToken);
        int affected = deviceRepository.updatePushEndpoint(
                deviceId, cipher, channel.getCode(), appId, now);
        if (affected == 0) {
            throw new BusinessException(CiamErrorCode.DEVICE_NOT_FOUND, "设备不存在或已失效");
        }
        touchLastSeen(deviceId, now);
        log.info("[device-push] 推送端点已更新 maskedDeviceId={} channel={} appId={} tokenSuffix={} os={}",
                pushDomainService.maskDeviceId(deviceId), channel.getCode(), appId,
                pushDomainService.suffixOf(plainToken), command.getOs());
        audit(AuditEventType.DEVICE_PUSH_ENDPOINT_UPDATED, command, endpoint.getClientType(),
                "channel=" + channel.getCode() + ",appId=" + appId
                        + ",tokenSuffix=" + pushDomainService.suffixOf(plainToken));
    }

    // ---- UMR 查询与条件失效（US-CIAM-008-02）----

    /**
     * 查询账号全部有效手机端推送目标（供受信服务调用，返回解密后的明文 token）。
     *
     * @param userId 用户业务唯一标识
     * @return 推送目标列表，无匹配返回空列表
     * @throws BusinessException 参数非法或解密失败（解密失败不得伪装成空列表）
     */
    public List<PushTargetVo> findPushTargets(String userId) {
        if (userId == null || userId.isBlank()) {
            throw new BusinessException(CiamErrorCode.INVALID_PARAM, "userId 不能为空");
        }
        List<DevicePushEndpoint> endpoints = deviceRepository.findPushTargetsByUserId(userId.trim());
        List<PushTargetVo> targets = new ArrayList<>(endpoints.size());
        for (DevicePushEndpoint endpoint : endpoints) {
            targets.add(PushTargetVo.builder()
                    .deviceId(endpoint.getDeviceId())
                    .clientId(endpoint.getClientId())
                    .clientType(endpoint.getClientType())
                    .pushToken(decrypt(endpoint.getPushTokenCipher(), endpoint.getDeviceId()))
                    .channel(endpoint.getPushChannel())
                    .appId(endpoint.getPushAppId())
                    .lastLoginTime(endpoint.getLastLoginTime())
                    .build());
        }
        log.info("[device-push] 推送目标查询完成 userIdHash={} count={}",
                Integer.toHexString(String.valueOf(userId).hashCode()), targets.size());
        return targets;
    }

    /**
     * 通道失效回写：条件清除当前端点（幂等）。
     * <p>
     * 设备不存在、已清空或 token 不匹配均视为已满足终态，不修改数据且正常返回；
     * 只有“解密后的当前 token 与请求 token 一致”才清空 token/channel/appId，
     * 并保留最后上报时间。技术失败、解密失败与未授权调用必须显式失败。
     *
     * @param deviceId  设备业务唯一标识
     * @param pushToken 判定失效的明文 token
     * @param reason    通道原因码（长度受限）
     * @return true 表示本次实际清除了端点
     */
    public boolean invalidate(String deviceId, String pushToken, String reason) {
        String normalizedDeviceId = requireDeviceId(deviceId);
        if (pushToken == null || pushToken.isBlank()) {
            throw new BusinessException(CiamErrorCode.INVALID_PARAM, "pushToken 不能为空");
        }
        String normalizedReason = pushDomainService.validateReason(reason);
        String maskedDeviceId = pushDomainService.maskDeviceId(normalizedDeviceId);

        DevicePushEndpoint endpoint = deviceRepository.findPushEndpointByDeviceId(normalizedDeviceId)
                .orElse(null);
        if (endpoint == null || !endpoint.isPushConfigured()) {
            log.info("[device-push] 失效回写幂等命中：设备不存在或已清空 maskedDeviceId={} reason={}",
                    maskedDeviceId, normalizedReason);
            auditInvalidated(normalizedDeviceId, null, normalizedReason, "NOOP_NO_ENDPOINT");
            return false;
        }

        String currentToken = decrypt(endpoint.getPushTokenCipher(), normalizedDeviceId);
        if (!currentToken.equals(pushToken.trim())) {
            log.info("[device-push] 失效回写忽略旧 token maskedDeviceId={} reason={} tokenSuffix={}",
                    maskedDeviceId, normalizedReason, pushDomainService.suffixOf(pushToken));
            auditInvalidated(normalizedDeviceId, pushToken, normalizedReason, "NOOP_TOKEN_MISMATCH");
            return false;
        }

        int affected = deviceRepository.clearPushEndpointIfTokenMatches(
                normalizedDeviceId, endpoint.getPushTokenCipher());
        if (affected == 0) {
            // 读取后被新上报覆盖：条件更新失败即视为已满足终态，不误清新值
            log.info("[device-push] 失效回写因并发上报未生效 maskedDeviceId={} reason={}",
                    maskedDeviceId, normalizedReason);
            auditInvalidated(normalizedDeviceId, pushToken, normalizedReason, "NOOP_CONCURRENT_UPDATE");
            return false;
        }
        log.info("[device-push] 失效回写已清除端点 maskedDeviceId={} channel={} appId={} reason={} tokenSuffix={}",
                maskedDeviceId, endpoint.getPushChannel(), endpoint.getPushAppId(),
                normalizedReason, pushDomainService.suffixOf(pushToken));
        auditInvalidated(normalizedDeviceId, pushToken, normalizedReason, "CLEARED");
        return true;
    }

    // ---- MPT 只读状态（US-CIAM-008-04）----

    /**
     * 查询账号全部设备的推送状态（含未配置 token 的设备，按 userId 限定）。
     * <p>
     * 完整 token 不解密返回给运营后台，仅生成脱敏后缀；长度不足 4 位返回全掩码。
     *
     * @param userId 用户业务唯一标识
     * @return 设备推送状态视图列表
     */
    public List<DevicePushStatusView> listPushStatus(String userId) {
        if (userId == null || userId.isBlank()) {
            throw new BusinessException(CiamErrorCode.INVALID_PARAM, "userId 不能为空");
        }
        List<DevicePushEndpoint> endpoints = deviceRepository.findPushEndpointsByUserId(userId.trim());
        List<DevicePushStatusView> views = toStatusViews(endpoints);
        log.info("[device-push] MPT 推送状态查询完成 userIdHash={} count={}",
                Integer.toHexString(String.valueOf(userId).hashCode()), views.size());
        return views;
    }

    /**
     * 批量查询设备推送状态，供 MPT 设备列表一次性填充（避免逐行查询）。
     *
     * @param deviceIds 设备业务唯一标识集合
     * @return deviceId → 推送状态视图（未命中不包含该键）
     */
    public Map<String, DevicePushStatusView> listPushStatusByDeviceIds(Collection<String> deviceIds) {
        if (deviceIds == null || deviceIds.isEmpty()) {
            return Map.of();
        }
        List<String> ids = deviceIds.stream()
                .filter(id -> id != null && !id.isBlank())
                .map(String::trim)
                .distinct()
                .toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        Map<String, DevicePushStatusView> result = new LinkedHashMap<>();
        for (DevicePushStatusView view : toStatusViews(deviceRepository.findPushEndpointsByDeviceIds(ids))) {
            result.put(view.deviceId(), view);
        }
        return result;
    }

    /**
     * 推送端点事实 → MPT 只读视图（不含完整 token）。
     */
    private List<DevicePushStatusView> toStatusViews(List<DevicePushEndpoint> endpoints) {
        List<DevicePushStatusView> views = new ArrayList<>(endpoints.size());
        for (DevicePushEndpoint endpoint : endpoints) {
            String suffix = null;
            if (endpoint.isPushConfigured()) {
                suffix = pushDomainService.suffixOf(
                        decrypt(endpoint.getPushTokenCipher(), endpoint.getDeviceId()));
            }
            views.add(new DevicePushStatusView(
                    endpoint.getDeviceId(),
                    endpoint.getUserId(),
                    endpoint.getClientId(),
                    endpoint.getClientType(),
                    endpoint.getDeviceOs(),
                    endpoint.getDeviceStatus(),
                    endpoint.isPushConfigured(),
                    suffix,
                    endpoint.getPushChannel(),
                    endpoint.getPushAppId(),
                    endpoint.getPushUpdatedTime(),
                    endpoint.getLastLoginTime()));
        }
        return views;
    }

    // ---- 账号生命周期清理（US-CIAM-008-03）----

    /**
     * 清空账号全部设备的推送端点（注销/删除同事务调用，保留设备行与审计）。
     *
     * @param userId 用户业务唯一标识
     * @return 受影响设备行数
     */
    public int clearEndpointsForUser(String userId) {
        if (userId == null || userId.isBlank()) {
            return 0;
        }
        int affected = deviceRepository.clearPushEndpointsByUserId(userId.trim());
        log.info("[device-push] 账号生命周期清理推送端点 userIdHash={} affected={}",
                Integer.toHexString(userId.hashCode()), affected);
        return affected;
    }

    // ---- 内部方法 ----

    /**
     * 推送上报/主动清除成功路径推进设备最近活跃（SEC-CIAM-DSN-CR-009 D009-02）。
     * <p>
     * 与 push 字段同事务、同事件时刻；单调写入，影响 0 行为幂等（不与其他业务“未命中”混义）。
     * UMR 通道失效回写不调用本方法（保持 CR-008 只保留最后上报时间的语义）。
     *
     * @param deviceId  设备业务唯一标识
     * @param eventTime 本次上报事件时刻
     */
    private void touchLastSeen(String deviceId, Instant eventTime) {
        deviceRepository.touchLastSeenTime(deviceId, eventTime);
    }

    private void requireMobileContext(DevicePushReportCommand command) {
        if (command == null || command.getUserId() == null || command.getUserId().isBlank()) {
            throw new BusinessException(CiamErrorCode.UNAUTHORIZED, "缺少认证用户上下文");
        }
        if (command.getAuthenticatedClientType() == null
                || !ClientType.MOBILE.getCode().equals(command.getAuthenticatedClientType().trim())) {
            throw new BusinessException(CiamErrorCode.FORBIDDEN, "仅手机端可上报推送端点");
        }
    }

    private String requireDeviceId(String deviceId) {
        if (deviceId == null || deviceId.isBlank()) {
            throw new BusinessException(CiamErrorCode.INVALID_PARAM, "deviceId 字段必须存在");
        }
        return deviceId.trim();
    }

    private String encrypt(String plainToken) {
        String cipher;
        try {
            cipher = fieldEncryptor.encrypt(plainToken);
        } catch (RuntimeException e) {
            // 不拼接明文/密文/原始请求体，避免异常信息泄露
            log.error("[device-push] 推送 token 加密失败 err={}", e.getClass().getSimpleName());
            throw new BusinessException(CiamErrorCode.INTERNAL_ERROR, "推送 token 加密失败");
        }
        pushDomainService.requireCipherFits(cipher);
        return cipher;
    }

    private String decrypt(String cipher, String deviceId) {
        if (cipher == null || cipher.isBlank()) {
            throw new BusinessException(CiamErrorCode.INTERNAL_ERROR, "推送 token 密文缺失");
        }
        try {
            return fieldEncryptor.decrypt(cipher);
        } catch (RuntimeException e) {
            // 解密失败属数据/密钥异常，显式失败，不伪装成“无数据”
            log.error("[device-push] 推送 token 解密失败 maskedDeviceId={} err={}",
                    pushDomainService.maskDeviceId(deviceId), e.getClass().getSimpleName());
            throw new BusinessException(CiamErrorCode.INTERNAL_ERROR, "推送 token 解密失败");
        }
    }

    private void audit(AuditEventType type, DevicePushReportCommand command, String deviceClientType,
                       String snapshot) {
        auditLogger.log(AuditEvent.builder()
                .userId(command.getUserId())
                .sessionId(null)
                .deviceId(command.getDeviceId())
                .clientId(command.getAuthenticatedClientId())
                .clientType(deviceClientType == null ? command.getAuthenticatedClientType() : deviceClientType)
                .eventType(type.getCategory())
                .eventName(type.getDescription())
                .success(true)
                .requestSnapshot(snapshot)
                .eventTime(DateTimeUtil.getNowInstant())
                .build());
    }

    private void auditInvalidated(String deviceId, String pushToken, String reason, String result) {
        auditLogger.log(AuditEvent.builder()
                .deviceId(deviceId)
                .eventType(AuditEventType.DEVICE_PUSH_ENDPOINT_INVALIDATED.getCategory())
                .eventName(AuditEventType.DEVICE_PUSH_ENDPOINT_INVALIDATED.getDescription())
                .success(true)
                .requestSnapshot("result=" + result
                        + ",reason=" + (reason == null ? "-" : reason)
                        + ",tokenSuffix=" + (pushToken == null ? "-" : pushDomainService.suffixOf(pushToken)))
                .eventTime(DateTimeUtil.getNowInstant())
                .build());
    }

    /**
     * MPT 只读推送状态视图（不含完整 token）。
     * <p>
     * {@code userId} 为该行设备的当前归属账号（SEC-CIAM-DSN-CR-009）：账号维度查询时为请求账号，
     * 设备维度查询时用于回答“当前设备属于哪个账号”。
     */
    public record DevicePushStatusView(
            String deviceId,
            String userId,
            String clientId,
            String clientType,
            String deviceOs,
            Integer deviceStatus,
            boolean pushConfigured,
            String pushTokenSuffix,
            String channel,
            String appId,
            Instant pushUpdatedTime,
            Instant lastLoginTime
    ) {
    }
}
