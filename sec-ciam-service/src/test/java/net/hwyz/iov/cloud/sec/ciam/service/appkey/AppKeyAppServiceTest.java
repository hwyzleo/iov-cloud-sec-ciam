package net.hwyz.iov.cloud.sec.ciam.service.appkey;

import net.hwyz.iov.cloud.framework.common.exception.BusinessException;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.AppKeyAppService;
import net.hwyz.iov.cloud.sec.ciam.service.common.audit.AuditEvent;
import net.hwyz.iov.cloud.sec.ciam.service.common.exception.CiamErrorCode;
import net.hwyz.iov.cloud.sec.ciam.service.domain.gateway.AppSecretKms;
import net.hwyz.iov.cloud.sec.ciam.service.domain.gateway.AppSecretKmsException;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.AppKey;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.AppKeyRepository;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.AppKeyDomainService;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.config.CiamAppKeyProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * AppKey 应用服务单元测试（SEC-CIAM-DSN-CR-010 AC010-01～10）。
 * <p>
 * 覆盖签发/重复签发/过期重签、轮换事务与并发、吊销幂等、查询状态与 fail-closed、
 * 功能开关、脱敏与“审计不含 Secret”断言。仓储与托管端口以 Mock/内存 Fake 隔离，
 * 真实 MySQL 闭环见 {@code AppKeyLifecycleIT}。
 */
class AppKeyAppServiceTest {

    private static final String USER = "U-CR010-001";
    private static final String CLIENT = "android-capp";
    private static final String TYPE = "MOBILE";
    private static final String DEVICE = "DEV-CR010-001";
    private static final String FINGERPRINT = "fp1234567890abcdef";

    private AppKeyRepository repository;
    private FakeKms kms;
    private CiamAppKeyProperties properties;
    private AppKeyDomainService domainService;
    private List<AuditEvent> audits;
    private AppKeyAppService service;

    @BeforeEach
    void setUp() {
        repository = mock(AppKeyRepository.class);
        kms = new FakeKms();
        properties = new CiamAppKeyProperties();
        properties.setEnabled(true);
        properties.setSecretTtl(Duration.ofDays(7));
        domainService = new AppKeyDomainService();
        audits = new ArrayList<>();
        service = new AppKeyAppService(repository, kms, properties, domainService, audits::add);
    }

    // ---- 签发 ----

    @Test
    @DisplayName("AC010-01 首次签发：落库仅密文，响应一次性返回明文 Secret，TTL=7 天")
    void issueSuccess() {
        when(repository.findByOwner(USER, CLIENT, DEVICE)).thenReturn(Optional.empty());
        when(repository.insert(any())).thenReturn(1);

        AppKeyAppService.AppKeyIssued issued = service.issue(USER, CLIENT, TYPE, DEVICE, FINGERPRINT);

        assertTrue(issued.appId().matches("^app_[0-9a-f]{32}$"));
        assertEquals(43, issued.appSecret().length());
        assertEquals(1, issued.secretVersion());
        Instant expectedExpiry = issued.expiresAt();
        assertTrue(expectedExpiry.isAfter(Instant.now().plus(Duration.ofDays(6).plusHours(23))),
                "到期时刻应约为 now+7d: " + expectedExpiry);

        var captor = org.mockito.ArgumentCaptor.forClass(AppKey.class);
        verify(repository).insert(captor.capture());
        AppKey saved = captor.getValue();
        assertEquals("ACTIVE", saved.getStatus());
        assertTrue(saved.getAppSecretCiphertext().startsWith("vault:v1:"));
        assertNotEquals(issued.appSecret(), saved.getAppSecretCiphertext(), "库内不得保存明文");
        assertEquals(FINGERPRINT, saved.getDeviceFingerprint());
        assertEquals(USER, saved.getUserId());
        assertEquals(DEVICE, saved.getDeviceId());

        assertEquals(1, audits.size());
        assertEquals("APP_KEY", audits.get(0).getEventType());
        assertTrue(audits.get(0).isSuccess());
        assertNoSecretInAudits(issued.appSecret());
    }

    @Test
    @DisplayName("AC010-03 已存在活跃 AppKey：返回 701343 引导轮换，且不再调用托管、不重发 Secret")
    void issueRejectsDuplicateActive() {
        when(repository.findByOwner(USER, CLIENT, DEVICE))
                .thenReturn(Optional.of(activeKey("app_00000000000000000000000000000001", 1,
                        Instant.now().plus(Duration.ofDays(3)))));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.issue(USER, CLIENT, TYPE, DEVICE, FINGERPRINT));
        assertEquals(CiamErrorCode.APP_KEY_ALREADY_ACTIVE.getCode(), ex.getErrorCode().getCode());
        verify(repository, never()).insert(any());
        assertTrue(kms.encryptCalls == 0, "重复签发不得再次加密或重发 Secret");
        assertEquals("APP_KEY", audits.get(0).getEventType());
        assertFalse(audits.get(0).isSuccess());
    }

    @Test
    @DisplayName("AC010-01 已吊销 AppKey：签发按 701339 拒绝（不可恢复）")
    void issueRejectsRevoked() {
        when(repository.findByOwner(USER, CLIENT, DEVICE))
                .thenReturn(Optional.of(key("app_revoked0000000000000000000001", 2, "REVOKED",
                        Instant.now().plus(Duration.ofDays(3)))));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.issue(USER, CLIENT, TYPE, DEVICE, FINGERPRINT));
        assertEquals(CiamErrorCode.APP_KEY_REVOKED.getCode(), ex.getErrorCode().getCode());
        verify(repository, never()).insert(any());
        verify(repository, never()).reissueExpired(anyString(), anyInt(), anyString(), anyInt(),
                any(), anyString(), any(), anyString());
    }

    @Test
    @DisplayName("AC010-05 已过期 AppKey：原 AppId 下重新签发新 Secret 与递增版本")
    void issueReissuesExpired() {
        AppKey expired = key("app_expired0000000000000000000001", 3, "EXPIRED",
                Instant.now().minus(Duration.ofDays(1)));
        when(repository.findByOwner(USER, CLIENT, DEVICE)).thenReturn(Optional.of(expired));
        when(repository.findByAppId(expired.getAppId())).thenReturn(Optional.of(expired));
        when(repository.reissueExpired(eq(expired.getAppId()), eq(3), anyString(), eq(4),
                any(), eq(FINGERPRINT), any(), anyString())).thenReturn(1);

        AppKeyAppService.AppKeyIssued issued = service.issue(USER, CLIENT, TYPE, DEVICE, FINGERPRINT);

        assertEquals(expired.getAppId(), issued.appId(), "AppId 稳定不变");
        assertEquals(4, issued.secretVersion());
        verify(repository).markExpired(eq(expired.getAppId()), any());
        assertNoSecretInAudits(issued.appSecret());
    }

    @Test
    @DisplayName("AC010-03 并发签发命中唯一键：按已存在处理（701343），不返回第二个 Secret")
    void issueConcurrentUniqueConflict() {
        when(repository.findByOwner(USER, CLIENT, DEVICE)).thenReturn(Optional.empty());
        when(repository.insert(any())).thenThrow(new DuplicateKeyException("uk_active_app"));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.issue(USER, CLIENT, TYPE, DEVICE, FINGERPRINT));
        assertEquals(CiamErrorCode.APP_KEY_ALREADY_ACTIVE.getCode(), ex.getErrorCode().getCode());
        assertFalse(audits.get(0).isSuccess());
    }

    @Test
    @DisplayName("AC010-02 托管不可用：签发 fail-closed（701342），零写入、零 Secret 返回")
    void issueKmsUnavailable() {
        when(repository.findByOwner(USER, CLIENT, DEVICE)).thenReturn(Optional.empty());
        kms.failEncrypt = true;

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.issue(USER, CLIENT, TYPE, DEVICE, FINGERPRINT));
        assertEquals(CiamErrorCode.APP_KEY_KMS_UNAVAILABLE.getCode(), ex.getErrorCode().getCode());
        verify(repository, never()).insert(any());
    }

    @Test
    @DisplayName("AC010-02 非 MOBILE / 缺认证上下文 / 指纹非法：701303、701302、701001")
    void issueRejectsInvalidContext() {
        assertEquals(CiamErrorCode.FORBIDDEN.getCode(),
                assertThrows(BusinessException.class,
                        () -> service.issue(USER, CLIENT, "IVI", DEVICE, FINGERPRINT))
                        .getErrorCode().getCode());
        assertEquals(CiamErrorCode.UNAUTHORIZED.getCode(),
                assertThrows(BusinessException.class,
                        () -> service.issue(USER, CLIENT, TYPE, " ", FINGERPRINT))
                        .getErrorCode().getCode());
        assertEquals(CiamErrorCode.INVALID_PARAM.getCode(),
                assertThrows(BusinessException.class,
                        () -> service.issue(USER, CLIENT, TYPE, DEVICE, ""))
                        .getErrorCode().getCode());
        verifyNoInteractions(repository);
        assertTrue(kms.encryptCalls == 0);
    }

    // ---- 轮换 ----

    @Test
    @DisplayName("AC010-04 所有者轮换：同事务条件更新成功，版本递增，旧 Secret 立即作废（仅存新密文）")
    void rotateSuccess() {
        AppKey active = activeKey("app_00000000000000000000000000000002", 1,
                Instant.now().plus(Duration.ofDays(2)));
        when(repository.findByAppId(active.getAppId())).thenReturn(Optional.of(active));
        when(repository.rotate(eq(active.getAppId()), eq(1), anyString(), eq(2), any(), any(),
                any(), anyString())).thenReturn(1);

        AppKeyAppService.AppKeyIssued issued = service.rotate(USER, CLIENT, TYPE, DEVICE,
                active.getAppId(), null);

        assertEquals(2, issued.secretVersion());
        assertTrue(kms.lastCiphertext.startsWith("vault:v1:"));
        assertEquals(1, audits.size());
        assertEquals("APP_KEY", audits.get(0).getEventType());
        assertNoSecretInAudits(issued.appSecret());
    }

    @Test
    @DisplayName("AC010-04 非所有者 / 不存在 / 已吊销 / 已过期轮换分别拒绝")
    void rotateRejections() {
        AppKey other = activeKey("app_00000000000000000000000000000003", 1,
                Instant.now().plus(Duration.ofDays(2)));
        other.setUserId("U-OTHER");
        when(repository.findByAppId(other.getAppId())).thenReturn(Optional.of(other));
        assertEquals(CiamErrorCode.APP_KEY_ROTATION_FORBIDDEN.getCode(),
                assertThrows(BusinessException.class, () -> service.rotate(USER, CLIENT, TYPE, DEVICE,
                        other.getAppId(), null)).getErrorCode().getCode());

        when(repository.findByAppId("app_missing")).thenReturn(Optional.empty());
        assertEquals(CiamErrorCode.APP_KEY_NOT_FOUND.getCode(),
                assertThrows(BusinessException.class, () -> service.rotate(USER, CLIENT, TYPE, DEVICE,
                        "app_missing", null)).getErrorCode().getCode());

        AppKey revoked = key("app_00000000000000000000000000000004", 1, "REVOKED",
                Instant.now().plus(Duration.ofDays(2)));
        when(repository.findByAppId(revoked.getAppId())).thenReturn(Optional.of(revoked));
        assertEquals(CiamErrorCode.APP_KEY_REVOKED.getCode(),
                assertThrows(BusinessException.class, () -> service.rotate(USER, CLIENT, TYPE, DEVICE,
                        revoked.getAppId(), null)).getErrorCode().getCode());

        AppKey expired = key("app_00000000000000000000000000000005", 1, "ACTIVE",
                Instant.now().minus(Duration.ofDays(1)));
        when(repository.findByAppId(expired.getAppId())).thenReturn(Optional.of(expired));
        assertEquals(CiamErrorCode.APP_KEY_EXPIRED.getCode(),
                assertThrows(BusinessException.class, () -> service.rotate(USER, CLIENT, TYPE, DEVICE,
                        expired.getAppId(), null)).getErrorCode().getCode());
        verify(repository).markExpired(eq(expired.getAppId()), any());
    }

    @Test
    @DisplayName("AC010-10 并发轮换：条件更新影响 0 行即拒绝（701340），不覆盖他人新 Secret")
    void rotateConcurrentLoses() {
        AppKey active = activeKey("app_00000000000000000000000000000006", 1,
                Instant.now().plus(Duration.ofDays(2)));
        AppKey newer = activeKey(active.getAppId(), 2, Instant.now().plus(Duration.ofDays(7)));
        when(repository.findByAppId(active.getAppId()))
                .thenReturn(Optional.of(active))
                .thenReturn(Optional.of(newer));
        when(repository.rotate(eq(active.getAppId()), eq(1), anyString(), anyInt(), any(), any(),
                any(), anyString())).thenReturn(0);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.rotate(USER, CLIENT, TYPE, DEVICE, active.getAppId(), null));
        assertEquals(CiamErrorCode.APP_KEY_ROTATION_FORBIDDEN.getCode(), ex.getErrorCode().getCode());
        verify(repository, never()).rotate(eq(active.getAppId()), eq(2), anyString(), anyInt(),
                any(), any(), any(), anyString());
    }

    // ---- 查询 ----

    @Test
    @DisplayName("AC010-07 查询当前活跃 Secret：返回解密明文与版本/到期/更新时间")
    void querySuccess() {
        String secret = domainService.newSecret();
        AppKey active = activeKey("app_00000000000000000000000000000007", 4,
                Instant.now().plus(Duration.ofDays(1)));
        active.setAppSecretCiphertext(kms.encrypt(secret.getBytes(StandardCharsets.UTF_8)));
        when(repository.findByAppId(active.getAppId())).thenReturn(Optional.of(active));

        AppKeyAppService.AppKeySecretView view = service.querySecret(active.getAppId(), "edd-sgw");

        assertEquals(secret, view.secret());
        assertEquals("ACTIVE", view.status());
        assertEquals(4, view.secretVersion());
        assertEquals(active.getExpiresAt(), view.expiresAt());
        assertNotNull(view.updatedAt());
        assertEquals(1, audits.size());
        assertEquals("APP_KEY", audits.get(0).getEventType());
        assertNoSecretInAudits(secret);
    }

    @Test
    @DisplayName("AC010-07 不存在/已吊销/已过期分别 701337/701339/701338，且每次查询均写审计")
    void queryRejections() {
        when(repository.findByAppId("app_missing")).thenReturn(Optional.empty());
        assertEquals(CiamErrorCode.APP_KEY_NOT_FOUND.getCode(),
                assertThrows(BusinessException.class,
                        () -> service.querySecret("app_missing", "edd-sgw")).getErrorCode().getCode());

        AppKey revoked = key("app_00000000000000000000000000000008", 1, "REVOKED",
                Instant.now().plus(Duration.ofDays(1)));
        when(repository.findByAppId(revoked.getAppId())).thenReturn(Optional.of(revoked));
        assertEquals(CiamErrorCode.APP_KEY_REVOKED.getCode(),
                assertThrows(BusinessException.class,
                        () -> service.querySecret(revoked.getAppId(), "edd-sgw")).getErrorCode().getCode());

        AppKey expired = key("app_00000000000000000000000000000009", 1, "ACTIVE",
                Instant.now().minus(Duration.ofDays(1)));
        when(repository.findByAppId(expired.getAppId())).thenReturn(Optional.of(expired));
        assertEquals(CiamErrorCode.APP_KEY_EXPIRED.getCode(),
                assertThrows(BusinessException.class,
                        () -> service.querySecret(expired.getAppId(), "edd-sgw")).getErrorCode().getCode());
        verify(repository).markExpired(eq(expired.getAppId()), any());

        assertEquals(3, audits.size(), "每次查询（含失败）都必须审计");
        audits.forEach(event -> {
            assertNotNull(event.getRequestSnapshot());
            assertTrue(event.getRequestSnapshot().contains("caller=edd-sgw"));
            assertTrue(event.getRequestSnapshot().contains("costMs="));
        });
    }

    @Test
    @DisplayName("AC010-09 查询解密失败 fail-closed（701342），审计失败但无明文/密文")
    void queryKmsFailure() {
        AppKey active = activeKey("app_0000000000000000000000000000000a", 1,
                Instant.now().plus(Duration.ofDays(1)));
        when(repository.findByAppId(active.getAppId())).thenReturn(Optional.of(active));
        kms.failDecrypt = true;

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.querySecret(active.getAppId(), "edd-sgw"));
        assertEquals(CiamErrorCode.APP_KEY_KMS_UNAVAILABLE.getCode(), ex.getErrorCode().getCode());
        assertFalse(audits.get(0).isSuccess());
        assertFalse(audits.get(0).getRequestSnapshot().contains(active.getAppSecretCiphertext()));
    }

    // ---- 吊销 ----

    @Test
    @DisplayName("AC010-06 吊销活跃 AppKey 成功；重复吊销与不存在均幂等返回 REVOKED")
    void revokeIdempotent() {
        AppKey active = activeKey("app_0000000000000000000000000000000b", 1,
                Instant.now().plus(Duration.ofDays(1)));
        when(repository.findByAppId(active.getAppId())).thenReturn(Optional.of(active));
        when(repository.revoke(eq(active.getAppId()), any(), eq("LEAK_SUSPECTED"), eq("edd-mpt")))
                .thenReturn(1);
        assertEquals("REVOKED",
                service.revoke(active.getAppId(), "LEAK_SUSPECTED", "edd-mpt").status());

        // 已吊销：条件更新 0 行，重读仍 REVOKED → 幂等成功
        AppKey revoked = key(active.getAppId(), 1, "REVOKED", Instant.now().plus(Duration.ofDays(1)));
        when(repository.findByAppId(active.getAppId())).thenReturn(Optional.of(revoked));
        when(repository.revoke(eq(active.getAppId()), any(), anyString(), anyString())).thenReturn(0);
        assertEquals("REVOKED", service.revoke(active.getAppId(), "x", "edd-mpt").status());

        // 不存在：幂等成功，不伪造记录
        when(repository.findByAppId("app_missing")).thenReturn(Optional.empty());
        assertEquals("REVOKED", service.revoke("app_missing", null, "edd-mpt").status());
        verify(repository, never()).insert(any());
        assertEquals(3, audits.size());
    }

    @Test
    @DisplayName("吊销原因非法（超长/非原因码字符）返回 701001，不写库")
    void revokeRejectsInvalidReason() {
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.revoke("app_x", "R".repeat(65), "edd-mpt"));
        assertEquals(CiamErrorCode.INVALID_PARAM.getCode(), ex.getErrorCode().getCode());
        verify(repository, never()).revoke(anyString(), any(), anyString(), anyString());
    }

    // ---- 管理后台 ----

    @Test
    @DisplayName("AC010-13 MPT 列表脱敏：不含 Secret，属主/设备为摘要，过期活跃态按 EXPIRED 呈现")
    void listForAdminMasks() {
        AppKey activeExpired = key("app_0000000000000000000000000000000c", 2, "ACTIVE",
                Instant.now().minus(Duration.ofSeconds(1)));
        activeExpired.setUserId("USER-1234567890");
        activeExpired.setDeviceId("DEVICE-1234567890");
        activeExpired.setDeviceFingerprint("abcdef0123456789");
        activeExpired.setAppSecretCiphertext(kms.encrypt("secret".getBytes(StandardCharsets.UTF_8)));
        when(repository.search("USER-1234567890", null)).thenReturn(List.of(activeExpired));

        List<AppKeyAppService.AppKeySummaryView> views = service.listForAdmin("USER-1234567890", null);

        assertEquals(1, views.size());
        AppKeyAppService.AppKeySummaryView view = views.get(0);
        assertEquals("USER****7890", view.userId());
        assertEquals("DEVI****7890", view.deviceId());
        assertEquals("EXPIRED", view.status());
        assertFalse(view.deviceFingerprintDigest().contains("abcdef0123456789"));
        List<String> components = java.util.Arrays.stream(
                        AppKeyAppService.AppKeySummaryView.class.getRecordComponents())
                .map(java.lang.reflect.RecordComponent::getName)
                .filter(name -> name.equalsIgnoreCase("secret")
                        || name.equalsIgnoreCase("appSecret")
                        || name.toLowerCase().contains("ciphertext"))
                .toList();
        assertTrue(components.isEmpty(), "MPT 视图不得包含任何 Secret 组件: " + components);
    }

    // ---- 功能开关 ----

    @Test
    @DisplayName("回滚开关：enabled=false 时四个能力统一 701342，不触达仓储与托管")
    void disabledFailsClosed() {
        properties.setEnabled(false);

        assertEquals(CiamErrorCode.APP_KEY_KMS_UNAVAILABLE.getCode(),
                assertThrows(BusinessException.class,
                        () -> service.issue(USER, CLIENT, TYPE, DEVICE, FINGERPRINT))
                        .getErrorCode().getCode());
        assertEquals(CiamErrorCode.APP_KEY_KMS_UNAVAILABLE.getCode(),
                assertThrows(BusinessException.class,
                        () -> service.rotate(USER, CLIENT, TYPE, DEVICE, "app_x", null))
                        .getErrorCode().getCode());
        assertEquals(CiamErrorCode.APP_KEY_KMS_UNAVAILABLE.getCode(),
                assertThrows(BusinessException.class,
                        () -> service.querySecret("app_x", "edd-sgw")).getErrorCode().getCode());
        assertEquals(CiamErrorCode.APP_KEY_KMS_UNAVAILABLE.getCode(),
                assertThrows(BusinessException.class,
                        () -> service.revoke("app_x", "x", "edd-mpt")).getErrorCode().getCode());

        verifyNoInteractions(repository);
        assertEquals(0, kms.encryptCalls);
    }

    // ---- helpers ----

    private AppKey activeKey(String appId, int version, Instant expiresAt) {
        AppKey key = key(appId, version, "ACTIVE", expiresAt);
        key.setAppSecretCiphertext("vault:v1:placeholder");
        return key;
    }

    private AppKey key(String appId, int version, String status, Instant expiresAt) {
        return AppKey.builder()
                .appId(appId)
                .userId(USER)
                .clientId(CLIENT)
                .deviceId(DEVICE)
                .deviceFingerprint(FINGERPRINT)
                .secretVersion(version)
                .status(status)
                .issuedAt(Instant.now().minus(Duration.ofDays(8)))
                .expiresAt(expiresAt)
                .modifyTime(Instant.now().minus(Duration.ofDays(1)))
                .build();
    }

    private void assertNoSecretInAudits(String secret) {
        audits.forEach(event -> {
            String snapshot = event.getRequestSnapshot() == null ? "" : event.getRequestSnapshot();
            assertFalse(snapshot.contains(secret), "审计快照不得包含 Secret 明文");
            assertFalse(snapshot.contains("vault:v1:"), "审计快照不得包含密文");
        });
    }

    /** 内存托管替身：仅用 Base64 模拟“落库只存密文”，并支持故障注入。 */
    private static final class FakeKms implements AppSecretKms {

        private boolean failEncrypt;
        private boolean failDecrypt;
        private int encryptCalls;
        private String lastCiphertext;

        @Override
        public String encrypt(byte[] plaintext) {
            encryptCalls++;
            if (failEncrypt) {
                throw new AppSecretKmsException("injected encrypt failure");
            }
            lastCiphertext = "vault:v1:" + Base64.getEncoder().encodeToString(plaintext);
            return lastCiphertext;
        }

        @Override
        public byte[] decrypt(String ciphertext) {
            if (failDecrypt) {
                throw new AppSecretKmsException("injected decrypt failure");
            }
            if (ciphertext == null || !ciphertext.startsWith("vault:v1:")) {
                throw new AppSecretKmsException("unsupported ciphertext");
            }
            return Base64.getDecoder().decode(ciphertext.substring("vault:v1:".length()));
        }
    }
}
