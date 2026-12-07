package net.hwyz.iov.cloud.sec.ciam.service.application.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.hwyz.iov.cloud.framework.common.exception.BusinessException;
import net.hwyz.iov.cloud.framework.common.util.DateTimeUtil;
import net.hwyz.iov.cloud.sec.ciam.service.common.audit.AuditEvent;
import net.hwyz.iov.cloud.sec.ciam.service.common.audit.AuditEventType;
import net.hwyz.iov.cloud.sec.ciam.service.common.audit.AuditLogger;
import net.hwyz.iov.cloud.sec.ciam.service.common.exception.CiamErrorCode;
import net.hwyz.iov.cloud.sec.ciam.service.domain.enums.AppKeyStatus;
import net.hwyz.iov.cloud.sec.ciam.service.domain.gateway.AppSecretKms;
import net.hwyz.iov.cloud.sec.ciam.service.domain.gateway.AppSecretKmsException;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.AppKey;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.AppKeyRepository;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.AppKeyDomainService;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.config.CiamAppKeyProperties;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * AppKey 应用服务（SEC-CIAM-DSN-CR-010 §15.4/§15.6/§15.5）。
 * <p>
 * 职责边界：
 * <ul>
 *   <li>CIAM 是 AppId/Secret 唯一事实源；SGW 只读查询当前活跃 Secret，客户端 SDK 负责签名与存储；</li>
 *   <li>Secret 由 {@link AppSecretKms}（默认 OpenBao Transit）托管，落库仅密文；
 *       明文只在签发/轮换响应与受信查询的内存窗口内存在；</li>
 *   <li>KMS 不可用/解密失败一律 fail-closed（701342），不降级、不本地缓存明文、不回退本地加密；</li>
 *   <li>审计只含调用方、AppId、结果与耗时（及脱敏指纹摘要），不含 Secret 明文/密文。</li>
 * </ul>
 * 生命周期：签发（ACTIVE）→ 轮换（原地换密文、版本递增）→ 吊销（REVOKED，不可逆）→ 过期（EXPIRED，惰性判定）；
 * 单一活跃 Secret 为上游契约前提，{@code uk_active_app} 与条件更新共同保证并发下最多一个活跃密钥。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AppKeyAppService {

    private static final String MODIFY_BY = "app-key";

    private final AppKeyRepository appKeyRepository;
    private final AppSecretKms appSecretKms;
    private final CiamAppKeyProperties properties;
    private final AppKeyDomainService domainService;
    private final AuditLogger auditLogger;

    // ---- 签发（US-CIAM-010-01）----

    /**
     * 签发 AppKey（SDK 首次注册）。
     * <p>
     * 已存在 ACTIVE 且未到期的 AppKey 返回 701343（引导 SDK 走轮换，不重发 Secret）；
     * 已吊销返回 701339（不可恢复）；已过期则在原 AppId 下重新签发新 Secret（新版本、新到期）。
     *
     * @param userId            认证用户
     * @param clientId          认证客户端
     * @param clientType        认证终端类型（必须 MOBILE）
     * @param deviceId          认证会话设备
     * @param deviceFingerprint SDK 上报设备指纹（必填，仅审计补充）
     * @return 一次性明文 Secret 与业务结果
     */
    @Transactional(rollbackFor = Exception.class)
    public AppKeyIssued issue(String userId, String clientId, String clientType, String deviceId,
                              String deviceFingerprint) {
        requireEnabled();
        domainService.requireAuthenticatedContext(userId, clientId, deviceId);
        domainService.requireMobileClient(clientType, properties.effectiveMobileClientType());
        String fingerprint = domainService.requireFingerprint(
                deviceFingerprint, properties.getDeviceFingerprintMaxLength());

        Instant now = DateTimeUtil.getNowInstant();
        Optional<AppKey> existing = appKeyRepository.findByOwner(userId, clientId, deviceId);
        if (existing.isPresent()) {
            return reissueOrReject(existing.get(), userId, clientId, clientType, deviceId, fingerprint, now);
        }

        String appId = domainService.newAppId();
        String secret = domainService.newSecret();
        String cipher = encrypt(secret);
        Instant expiresAt = domainService.expiresAt(now, properties.getSecretTtl());

        AppKey row = AppKey.builder()
                .appId(appId)
                .userId(userId)
                .clientId(clientId)
                .deviceId(deviceId)
                .deviceFingerprint(fingerprint)
                .secretVersion(1)
                .appSecretCiphertext(cipher)
                .status(AppKeyStatus.ACTIVE.getCode())
                .issuedAt(now)
                .expiresAt(expiresAt)
                .createTime(now)
                .createBy(MODIFY_BY)
                .modifyTime(now)
                .modifyBy(MODIFY_BY)
                .rowVersion(1)
                .rowValid(1)
                .build();
        try {
            appKeyRepository.insert(row);
        } catch (DuplicateKeyException e) {
            // uk_active_app / uk_app_id 兜底：并发签发只允许一个成功，其余按“已存在”引导轮换
            log.warn("[app-key] 并发签发冲突，按已存在处理 userIdHash={}",
                    hashOf(userId));
            audit(AuditEventType.APP_KEY_ISSUE_REJECTED, userId, clientId, clientType, deviceId,
                    false, "appId=-,code=701343,reason=concurrent");
            throw new BusinessException(CiamErrorCode.APP_KEY_ALREADY_ACTIVE,
                    "AppKey 已存在，请使用轮换");
        }

        log.info("[app-key] 签发成功 appId={} userIdHash={} clientId={} secretVersion=1",
                appId, hashOf(userId), clientId);
        audit(AuditEventType.APP_KEY_ISSUED, userId, clientId, clientType, deviceId, true,
                "appId=" + appId + ",secretVersion=1,fingerprint="
                        + domainService.fingerprintDigest(fingerprint));
        return new AppKeyIssued(appId, secret, 1, expiresAt);
    }

    private AppKeyIssued reissueOrReject(AppKey existing, String userId, String clientId, String clientType,
                                         String deviceId, String fingerprint, Instant now) {
        String status = existing.getStatus();
        if (AppKeyStatus.REVOKED.getCode().equals(status)) {
            log.warn("[app-key] 签发被拒：AppKey 已吊销 appId={}", existing.getAppId());
            audit(AuditEventType.APP_KEY_ISSUE_REJECTED, userId, clientId, clientType, deviceId, false,
                    "appId=" + existing.getAppId() + ",code=701339");
            throw new BusinessException(CiamErrorCode.APP_KEY_REVOKED);
        }
        if (domainService.isUsable(existing, now)) {
            log.info("[app-key] 签发被拒：已存在活跃 AppKey appId={}", existing.getAppId());
            audit(AuditEventType.APP_KEY_ISSUE_REJECTED, userId, clientId, clientType, deviceId, false,
                    "appId=" + existing.getAppId() + ",code=701343");
            throw new BusinessException(CiamErrorCode.APP_KEY_ALREADY_ACTIVE,
                    "AppKey 已存在，请使用轮换");
        }

        // 已过期（含 ACTIVE 但到期）：原地重新签发新 Secret，AppId 稳定不变
        appKeyRepository.markExpired(existing.getAppId(), now);
        AppKey latest = appKeyRepository.findByAppId(existing.getAppId()).orElse(existing);
        int currentVersion = versionOf(latest);
        String secret = domainService.newSecret();
        String cipher = encrypt(secret);
        Instant expiresAt = domainService.expiresAt(now, properties.getSecretTtl());
        int affected = appKeyRepository.reissueExpired(latest.getAppId(), currentVersion, cipher,
                currentVersion + 1, expiresAt, fingerprint, now, MODIFY_BY);
        if (affected == 0) {
            // 并发重新签发已先成功：不覆盖他人结果，引导轮换
            log.warn("[app-key] 重新签发并发失败 appId={}", latest.getAppId());
            audit(AuditEventType.APP_KEY_ISSUE_REJECTED, userId, clientId, clientType, deviceId, false,
                    "appId=" + latest.getAppId() + ",code=701343,reason=concurrent");
            throw new BusinessException(CiamErrorCode.APP_KEY_ALREADY_ACTIVE,
                    "AppKey 已存在，请使用轮换");
        }
        log.info("[app-key] 过期密钥重新签发 appId={} secretVersion={}", latest.getAppId(),
                currentVersion + 1);
        audit(AuditEventType.APP_KEY_ISSUED, userId, clientId, clientType, deviceId, true,
                "appId=" + latest.getAppId() + ",secretVersion=" + (currentVersion + 1)
                        + ",fingerprint=" + domainService.fingerprintDigest(fingerprint));
        return new AppKeyIssued(latest.getAppId(), secret, currentVersion + 1, expiresAt);
    }

    // ---- 轮换（US-CIAM-010-02）----

    /**
     * 轮换 AppKey（SDK 静默轮换）。
     * <p>
     * 校验调用者为该 AppKey 所有者（用户 + 客户端 + 设备一致）；同事务原地替换密文并递增版本，
     * 旧 Secret 立即作废（单一活跃契约）。并发轮换只允许一个成功，其余按状态冲突拒绝。
     *
     * @param userId            认证用户
     * @param clientId          认证客户端
     * @param clientType        认证终端类型（必须 MOBILE）
     * @param deviceId          认证会话设备
     * @param appId             AppId
     * @param deviceFingerprint 可空；提供时校验并更新审计指纹
     * @return 一次性新明文 Secret
     */
    @Transactional(rollbackFor = Exception.class)
    public AppKeyIssued rotate(String userId, String clientId, String clientType, String deviceId,
                               String appId, String deviceFingerprint) {
        requireEnabled();
        domainService.requireAuthenticatedContext(userId, clientId, deviceId);
        domainService.requireMobileClient(clientType, properties.effectiveMobileClientType());
        if (appId == null || appId.isBlank()) {
            throw new BusinessException(CiamErrorCode.INVALID_PARAM, "appId 不能为空");
        }
        String normalizedAppId = appId.trim();
        String fingerprint = deviceFingerprint == null || deviceFingerprint.isBlank()
                ? null
                : domainService.requireFingerprint(deviceFingerprint,
                properties.getDeviceFingerprintMaxLength());

        Instant now = DateTimeUtil.getNowInstant();
        AppKey current = appKeyRepository.findByAppId(normalizedAppId)
                .orElseThrow(() -> new BusinessException(CiamErrorCode.APP_KEY_NOT_FOUND));
        if (!domainService.isOwner(current, userId, clientId, deviceId)) {
            rejectRotate(current.getAppId(), userId, clientId, clientType, deviceId,
                    CiamErrorCode.APP_KEY_ROTATION_FORBIDDEN, "non-owner");
        }
        requireRotatable(current, now, userId, clientId, clientType, deviceId);

        int currentVersion = versionOf(current);
        String secret = domainService.newSecret();
        String cipher = encrypt(secret);
        Instant expiresAt = domainService.expiresAt(now, properties.getSecretTtl());
        int affected = appKeyRepository.rotate(normalizedAppId, currentVersion, cipher,
                currentVersion + 1, expiresAt, fingerprint, now, MODIFY_BY);
        if (affected == 0) {
            AppKey latest = appKeyRepository.findByAppId(normalizedAppId).orElse(null);
            if (latest == null) {
                rejectRotate(normalizedAppId, userId, clientId, clientType, deviceId,
                        CiamErrorCode.APP_KEY_NOT_FOUND, "not-found");
            }
            requireRotatable(latest, now, userId, clientId, clientType, deviceId);
            // 状态允许但版本已被并发轮换：仅一个成功者，其他调用方按状态冲突拒绝
            rejectRotate(normalizedAppId, userId, clientId, clientType, deviceId,
                    CiamErrorCode.APP_KEY_ROTATION_FORBIDDEN, "concurrent");
        }

        log.info("[app-key] 轮换成功 appId={} secretVersion={}", normalizedAppId, currentVersion + 1);
        audit(AuditEventType.APP_KEY_ROTATED, userId, clientId, clientType, deviceId, true,
                "appId=" + normalizedAppId + ",secretVersion=" + (currentVersion + 1)
                        + (fingerprint == null ? "" : ",fingerprint="
                        + domainService.fingerprintDigest(fingerprint)));
        return new AppKeyIssued(normalizedAppId, secret, currentVersion + 1, expiresAt);
    }

    private void requireRotatable(AppKey key, Instant now, String userId, String clientId,
                                  String clientType, String deviceId) {
        if (AppKeyStatus.REVOKED.getCode().equals(key.getStatus())) {
            rejectRotate(key.getAppId(), userId, clientId, clientType, deviceId,
                    CiamErrorCode.APP_KEY_REVOKED, "revoked");
        }
        if (AppKeyStatus.EXPIRED.getCode().equals(key.getStatus()) || domainService.isExpired(key, now)) {
            appKeyRepository.markExpired(key.getAppId(), now);
            rejectRotate(key.getAppId(), userId, clientId, clientType, deviceId,
                    CiamErrorCode.APP_KEY_EXPIRED, "expired");
        }
        if (!AppKeyStatus.ACTIVE.getCode().equals(key.getStatus())) {
            rejectRotate(key.getAppId(), userId, clientId, clientType, deviceId,
                    CiamErrorCode.APP_KEY_ROTATION_FORBIDDEN, "status=" + key.getStatus());
        }
    }

    private void rejectRotate(String appId, String userId, String clientId,
                              String clientType, String deviceId, CiamErrorCode code, String reason) {
        log.warn("[app-key] 轮换被拒 appId={} reason={}", appId, reason);
        audit(AuditEventType.APP_KEY_ROTATE_REJECTED, userId, clientId, clientType, deviceId, false,
                "appId=" + appId + ",code=" + code.getCode() + ",reason=" + reason);
        throw new BusinessException(code);
    }

    // ---- 查询（供 SGW 验签，US-CIAM-010-04）----

    /**
     * 按 AppId 查询当前活跃 Secret（受信服务）。
     * <p>
     * 不存在 701337、已过期 701338（惰性置 EXPIRED）、已吊销 701339；KMS 解密失败 701342（fail-closed）。
     * 每次查询均写脱敏审计（调用方、AppId、结果、耗时，无明文/密文）。
     *
     * @param appId      AppId
     * @param callerName 受信调用方（已由接入层按 allowlist 校验）
     * @return 当前活跃 Secret 明文与缓存判定字段
     */
    @Transactional(rollbackFor = Exception.class)
    public AppKeySecretView querySecret(String appId, String callerName) {
        requireEnabled();
        if (appId == null || appId.isBlank()) {
            throw new BusinessException(CiamErrorCode.INVALID_PARAM, "appId 不能为空");
        }
        String normalizedAppId = appId.trim();
        Instant startedAt = DateTimeUtil.getNowInstant();
        AppKey key = appKeyRepository.findByAppId(normalizedAppId).orElse(null);
        if (key == null) {
            auditQuery(normalizedAppId, callerName, startedAt, false, "code=701337");
            throw new BusinessException(CiamErrorCode.APP_KEY_NOT_FOUND);
        }
        String status = key.getStatus();
        if (AppKeyStatus.REVOKED.getCode().equals(status)) {
            auditQuery(normalizedAppId, callerName, startedAt, false, "code=701339");
            throw new BusinessException(CiamErrorCode.APP_KEY_REVOKED);
        }
        if (AppKeyStatus.EXPIRED.getCode().equals(status) || domainService.isExpired(key, startedAt)) {
            appKeyRepository.markExpired(normalizedAppId, startedAt);
            auditQuery(normalizedAppId, callerName, startedAt, false, "code=701338");
            throw new BusinessException(CiamErrorCode.APP_KEY_EXPIRED);
        }
        if (!AppKeyStatus.ACTIVE.getCode().equals(status)) {
            auditQuery(normalizedAppId, callerName, startedAt, false, "code=701337,status=" + status);
            throw new BusinessException(CiamErrorCode.APP_KEY_NOT_FOUND);
        }

        String secret;
        try {
            secret = decrypt(key.getAppSecretCiphertext(), normalizedAppId);
        } catch (BusinessException e) {
            auditQuery(normalizedAppId, callerName, startedAt, false, "code=" + e.getErrorCode().getCode());
            throw e;
        }
        auditQuery(normalizedAppId, callerName, startedAt, true, "secretVersion="
                + key.getSecretVersion());
        return new AppKeySecretView(normalizedAppId, secret, AppKeyStatus.ACTIVE.getCode(),
                key.getSecretVersion(), key.getExpiresAt(), updatedAtOf(key));
    }

    // ---- 吊销（US-CIAM-010-03 / US-CIAM-010-06）----

    /**
     * 吊销 AppKey（受信调用方或 MPT 受权限调用）。
     * <p>
     * 幂等：已吊销与不存在均按“终态已满足”返回 REVOKED，不恢复已吊销 Secret、
     * 不影响其他 AppId/用户/会话。每次吊销写脱敏审计（操作者、AppId、原因、结果）。
     *
     * @param appId    AppId
     * @param reason   吊销原因码（可空，长度受限）
     * @param operator 操作者标识（受信调用方服务名或 MPT 操作者）
     * @return 幂等终态
     */
    @Transactional(rollbackFor = Exception.class)
    public AppKeyRevokeResult revoke(String appId, String reason, String operator) {
        requireEnabled();
        if (appId == null || appId.isBlank()) {
            throw new BusinessException(CiamErrorCode.INVALID_PARAM, "appId 不能为空");
        }
        String normalizedAppId = appId.trim();
        String normalizedReason = domainService.normalizeRevokeReason(
                reason, properties.getRevokeReasonMaxLength());
        Instant now = DateTimeUtil.getNowInstant();

        Optional<AppKey> existing = appKeyRepository.findByAppId(normalizedAppId);
        if (existing.isEmpty()) {
            // 幂等：不存在也返回同一终态，不伪造记录、不泄露更多信息
            log.info("[app-key] 吊销幂等（AppId 不存在）appId={} operator={}", normalizedAppId, operator);
            auditRevoke(normalizedAppId, operator, normalizedReason, "NOT_FOUND", now);
            return new AppKeyRevokeResult(normalizedAppId, AppKeyStatus.REVOKED.getCode());
        }
        int affected = appKeyRepository.revoke(normalizedAppId, now, normalizedReason, operator);
        if (affected == 0) {
            AppKey latest = appKeyRepository.findByAppId(normalizedAppId).orElse(existing.get());
            if (!AppKeyStatus.REVOKED.getCode().equals(latest.getStatus())) {
                // 状态既非 ACTIVE/EXPIRED 也非 REVOKED（如异常数据）：显式失败，不伪报成功
                log.warn("[app-key] 吊销未生效 appId={} status={}", normalizedAppId, latest.getStatus());
                auditRevoke(normalizedAppId, operator, normalizedReason, "REJECTED", now);
                throw new BusinessException(CiamErrorCode.INTERNAL_ERROR, "AppKey 状态异常，吊销未生效");
            }
            log.info("[app-key] 吊销幂等（已吊销）appId={} operator={}", normalizedAppId, operator);
            auditRevoke(normalizedAppId, operator, normalizedReason, "ALREADY_REVOKED", now);
            return new AppKeyRevokeResult(normalizedAppId, AppKeyStatus.REVOKED.getCode());
        }

        log.info("[app-key] 吊销成功 appId={} operator={} reason={}", normalizedAppId, operator,
                normalizedReason);
        auditRevoke(normalizedAppId, operator, normalizedReason, "REVOKED", now);
        return new AppKeyRevokeResult(normalizedAppId, AppKeyStatus.REVOKED.getCode());
    }

    // ---- 管理后台查询（US-CIAM-010-06）----

    /**
     * MPT 只读检索（脱敏，不含 Secret 明文/密文）。
     * <p>
     * 支持按 userId 或 AppId 精确检索；返回值只含业务非凭据字段与标识摘要。
     * 展示态 `status` 对“ACTIVE 但已到期”按 EXPIRED 呈现（只读，不写库）。
     *
     * @param userId 属主用户（可空）
     * @param appId  AppId（可空）
     * @return 脱敏列表
     */
    public List<AppKeySummaryView> listForAdmin(String userId, String appId) {
        Instant now = DateTimeUtil.getNowInstant();
        return appKeyRepository.search(userId, appId).stream()
                .map(key -> toSummary(key, now))
                .toList();
    }

    private AppKeySummaryView toSummary(AppKey key, Instant now) {
        String status = key.getStatus();
        if (AppKeyStatus.ACTIVE.getCode().equals(status) && domainService.isExpired(key, now)) {
            status = AppKeyStatus.EXPIRED.getCode();
        }
        return new AppKeySummaryView(
                key.getAppId(),
                domainService.maskIdentifier(key.getUserId()),
                key.getClientId(),
                domainService.maskIdentifier(key.getDeviceId()),
                domainService.fingerprintDigest(key.getDeviceFingerprint()),
                key.getSecretVersion(),
                status,
                key.getIssuedAt(),
                key.getExpiresAt(),
                key.getRevokedAt(),
                key.getRevokeReason(),
                updatedAtOf(key));
    }

    // ---- 内部方法 ----

    private void requireEnabled() {
        if (!properties.isEnabled()) {
            throw new BusinessException(CiamErrorCode.APP_KEY_KMS_UNAVAILABLE,
                    "AppKey 能力未启用或密钥托管不可用");
        }
    }

    private String encrypt(String secret) {
        try {
            String cipher = appSecretKms.encrypt(domainService.secretBytes(secret));
            if (cipher == null || cipher.isBlank()) {
                throw new AppSecretKmsException("托管返回空密文");
            }
            if (cipher.length() > 512) {
                // 与列宽一致：超长必须显式失败，禁止截断
                throw new AppSecretKmsException("密文超出列宽");
            }
            return cipher;
        } catch (AppSecretKmsException e) {
            log.error("[app-key] Secret 加密失败（fail-closed）err={}", e.getMessage());
            throw new BusinessException(CiamErrorCode.APP_KEY_KMS_UNAVAILABLE);
        } catch (RuntimeException e) {
            // 不拼接明文/密文/原始请求体，避免异常信息泄露
            log.error("[app-key] Secret 加密异常（fail-closed）err={}", e.getClass().getSimpleName());
            throw new BusinessException(CiamErrorCode.APP_KEY_KMS_UNAVAILABLE);
        }
    }

    private String decrypt(String ciphertext, String appId) {
        if (ciphertext == null || ciphertext.isBlank()) {
            log.error("[app-key] 密文缺失 appId={}", appId);
            throw new BusinessException(CiamErrorCode.APP_KEY_KMS_UNAVAILABLE);
        }
        try {
            byte[] plain = appSecretKms.decrypt(ciphertext);
            if (plain == null || plain.length == 0) {
                throw new AppSecretKmsException("解密结果为空");
            }
            return new String(plain, StandardCharsets.UTF_8);
        } catch (AppSecretKmsException e) {
            log.error("[app-key] Secret 解密失败（fail-closed）appId={} err={}", appId, e.getMessage());
            throw new BusinessException(CiamErrorCode.APP_KEY_KMS_UNAVAILABLE);
        } catch (RuntimeException e) {
            log.error("[app-key] Secret 解密异常（fail-closed）appId={} err={}", appId,
                    e.getClass().getSimpleName());
            throw new BusinessException(CiamErrorCode.APP_KEY_KMS_UNAVAILABLE);
        }
    }

    private static int versionOf(AppKey key) {
        return key.getSecretVersion() == null ? 1 : key.getSecretVersion();
    }

    private static Instant updatedAtOf(AppKey key) {
        return key.getModifyTime() != null ? key.getModifyTime() : key.getIssuedAt();
    }

    private static String hashOf(String userId) {
        return userId == null ? "-" : Integer.toHexString(userId.hashCode());
    }

    private void audit(AuditEventType type, String userId, String clientId, String clientType,
                       String deviceId, boolean success, String snapshot) {
        auditLogger.log(AuditEvent.builder()
                .userId(userId)
                .deviceId(deviceId)
                .clientId(clientId)
                .clientType(clientType)
                .eventType(type.getCategory())
                .eventName(type.getDescription())
                .success(success)
                .requestSnapshot(snapshot)
                .eventTime(DateTimeUtil.getNowInstant())
                .build());
    }

    private void auditQuery(String appId, String callerName, Instant startedAt, boolean success,
                            String result) {
        long costMs = DateTimeUtil.getNowInstant().toEpochMilli() - startedAt.toEpochMilli();
        auditLogger.log(AuditEvent.builder()
                .eventType(AuditEventType.APP_KEY_SECRET_QUERIED.getCategory())
                .eventName(AuditEventType.APP_KEY_SECRET_QUERIED.getDescription())
                .success(success)
                .requestSnapshot("appId=" + appId + ",caller=" + callerName + ",result=" + result
                        + ",costMs=" + costMs)
                .eventTime(DateTimeUtil.getNowInstant())
                .build());
    }

    private void auditRevoke(String appId, String operator, String reason, String result, Instant now) {
        auditLogger.log(AuditEvent.builder()
                .eventType(AuditEventType.APP_KEY_REVOKED.getCategory())
                .eventName(AuditEventType.APP_KEY_REVOKED.getDescription())
                .success(true)
                .requestSnapshot("appId=" + appId + ",operator=" + operator
                        + ",reason=" + reason + ",result=" + result)
                .eventTime(now)
                .build());
    }

    // ---- 视图 ----

    /** 签发/轮换结果：{@code appSecret} 为一次性明文，禁止落库/落日志。 */
    public record AppKeyIssued(String appId, String appSecret, Integer secretVersion, Instant expiresAt) {
    }

    /** SGW 查询结果：{@code secret} 为托管解密后的当前明文，禁止落库/落日志。 */
    public record AppKeySecretView(String appId, String secret, String status, Integer secretVersion,
                                   Instant expiresAt, Instant updatedAt) {
    }

    /** 吊销结果（幂等终态）。 */
    public record AppKeyRevokeResult(String appId, String status) {
    }

    /** MPT 只读视图（已脱敏，不含任何 Secret 材料）。 */
    public record AppKeySummaryView(String appId, String userId, String clientId, String deviceId,
                                    String deviceFingerprintDigest, Integer secretVersion,
                                    String status, Instant issuedAt, Instant expiresAt,
                                    Instant revokedAt, String revokeReason, Instant updatedAt) {
    }
}
