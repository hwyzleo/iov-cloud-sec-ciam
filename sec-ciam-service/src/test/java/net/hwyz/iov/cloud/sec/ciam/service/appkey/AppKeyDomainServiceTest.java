package net.hwyz.iov.cloud.sec.ciam.service.appkey;

import net.hwyz.iov.cloud.framework.common.exception.BusinessException;
import net.hwyz.iov.cloud.sec.ciam.service.common.exception.CiamErrorCode;
import net.hwyz.iov.cloud.sec.ciam.service.domain.model.AppKey;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.AppKeyDomainService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * AppKey 领域规则单元测试（SEC-CIAM-DSN-CR-010 §15.2/§15.4）。
 * <p>
 * 覆盖 AppId/Secret 格式与随机性、指纹与原因校验、终端类型与认证上下文约束、
 * 生命周期判定、脱敏摘要与 TTL 计算。
 */
class AppKeyDomainServiceTest {

    private final AppKeyDomainService service = new AppKeyDomainService();

    @Test
    @DisplayName("AppId 为 app_ + 32 位小写十六进制随机，1000 次生成无碰撞")
    void appIdFormat() {
        Set<String> generated = new HashSet<>();
        for (int i = 0; i < 1000; i++) {
            String appId = service.newAppId();
            assertTrue(appId.matches("^app_[0-9a-f]{32}$"), "AppId 格式不符: " + appId);
            assertTrue(generated.add(appId), "AppId 出现碰撞: " + appId);
        }
    }

    @Test
    @DisplayName("Secret 为 43 字符 Base64URL 无填充，高熵且互不相同")
    void secretFormat() {
        Set<String> generated = new HashSet<>();
        for (int i = 0; i < 200; i++) {
            String secret = service.newSecret();
            assertEquals(43, secret.length(), "32 字节 Base64URL 无填充应为 43 字符");
            assertTrue(secret.matches("^[A-Za-z0-9_-]{43}$"), "Secret 含非 Base64URL 字符: " + secret);
            assertFalse(secret.contains("="), "Secret 不应包含填充符");
            assertTrue(generated.add(secret), "Secret 出现重复");
        }
    }

    @Test
    @DisplayName("secretBytes 按 UTF-8 编码，长度 43 字节")
    void secretBytes() {
        byte[] bytes = service.secretBytes(service.newSecret());
        assertEquals(43, bytes.length);
    }

    @Test
    @DisplayName("指纹缺失/过短/超长/非法字符一律 701001")
    void fingerprintValidation() {
        assertCode(CiamErrorCode.INVALID_PARAM, () -> service.requireFingerprint(null, 128));
        assertCode(CiamErrorCode.INVALID_PARAM, () -> service.requireFingerprint("   ", 128));
        assertCode(CiamErrorCode.INVALID_PARAM, () -> service.requireFingerprint("short", 128));
        assertCode(CiamErrorCode.INVALID_PARAM,
                () -> service.requireFingerprint("a".repeat(129), 128));
        assertCode(CiamErrorCode.INVALID_PARAM,
                () -> service.requireFingerprint("fp with space 1234", 128));

        String normalized = service.requireFingerprint("  abcd1234efgh5678  ", 128);
        assertEquals("abcd1234efgh5678", normalized);
    }

    @Test
    @DisplayName("吊销原因可空回落 UNSPECIFIED，超长/非法字符拒绝")
    void revokeReason() {
        assertEquals("UNSPECIFIED", service.normalizeRevokeReason(null, 64));
        assertEquals("UNSPECIFIED", service.normalizeRevokeReason(" ", 64));
        assertEquals("LEAK_SUSPECTED", service.normalizeRevokeReason(" LEAK_SUSPECTED ", 64));
        assertCode(CiamErrorCode.INVALID_PARAM,
                () -> service.normalizeRevokeReason("R".repeat(65), 64));
        assertCode(CiamErrorCode.INVALID_PARAM,
                () -> service.normalizeRevokeReason("含中文原因", 64));
    }

    @Test
    @DisplayName("仅 MOBILE 终端可签发/轮换，大小写不敏感但拒绝其它类型")
    void mobileClientRequired() {
        service.requireMobileClient("MOBILE", "MOBILE");
        service.requireMobileClient("mobile", "MOBILE");
        assertCode(CiamErrorCode.FORBIDDEN, () -> service.requireMobileClient("IVI", "MOBILE"));
        assertCode(CiamErrorCode.FORBIDDEN, () -> service.requireMobileClient(null, "MOBILE"));
    }

    @Test
    @DisplayName("认证上下文缺失（用户/客户端/设备）返回 701302")
    void contextRequired() {
        assertCode(CiamErrorCode.UNAUTHORIZED, () -> service.requireAuthenticatedContext(null, "c", "d"));
        assertCode(CiamErrorCode.UNAUTHORIZED, () -> service.requireAuthenticatedContext("u", " ", "d"));
        assertCode(CiamErrorCode.UNAUTHORIZED, () -> service.requireAuthenticatedContext("u", "c", null));
        service.requireAuthenticatedContext("u", "c", "d");
    }

    @Test
    @DisplayName("活跃判定要求 ACTIVE 且未到期（now == expiresAt 视为过期）")
    void usableAndExpiry() {
        Instant now = Instant.parse("2026-12-07T00:00:00Z");
        AppKey active = AppKey.builder().status("ACTIVE").expiresAt(now.plusSeconds(1)).build();
        assertTrue(service.isUsable(active, now));
        assertFalse(service.isExpired(active, now));

        AppKey expiring = AppKey.builder().status("ACTIVE").expiresAt(now).build();
        assertFalse(service.isUsable(expiring, now), "now == expiresAt 必须判定为已到期");
        assertTrue(service.isExpired(expiring, now));

        AppKey revoked = AppKey.builder().status("REVOKED").expiresAt(now.plusSeconds(60)).build();
        assertFalse(service.isUsable(revoked, now));
    }

    @Test
    @DisplayName("所有者判定要求用户+客户端+设备三者一致")
    void owner() {
        AppKey key = AppKey.builder().userId("U-1").clientId("android-capp").deviceId("DEV-1").build();
        assertTrue(service.isOwner(key, "U-1", "android-capp", "DEV-1"));
        assertFalse(service.isOwner(key, "U-2", "android-capp", "DEV-1"));
        assertFalse(service.isOwner(key, "U-1", "iphone-capp", "DEV-1"));
        assertFalse(service.isOwner(key, "U-1", "android-capp", "DEV-2"));
        assertFalse(service.isOwner(null, "U-1", "android-capp", "DEV-1"));
    }

    @Test
    @DisplayName("TTL 计算为 now + ttl")
    void expiresAt() {
        Instant now = Instant.parse("2026-12-07T00:00:00Z");
        assertEquals(Instant.parse("2026-12-14T00:00:00Z"),
                service.expiresAt(now, Duration.ofDays(7)));
    }

    @Test
    @DisplayName("标识摘要保留首尾 4 位，短标识全掩码；指纹摘要不含完整指纹")
    void masking() {
        String masked = service.maskIdentifier("USER-123456789");
        assertEquals("USER****6789", masked);
        assertEquals("****", service.maskIdentifier("short"));
        assertEquals("-", service.maskIdentifier(null));

        String fp = "abcdef0123456789abcdef";
        String digest = service.fingerprintDigest(fp);
        assertTrue(digest.contains("len=22"), digest);
        assertFalse(digest.contains(fp), "指纹摘要不得包含完整指纹");
        assertTrue(digest.contains("ab****ef"), digest);
        assertEquals("len=5", service.fingerprintDigest("abcde"));
    }

    private static void assertCode(CiamErrorCode expected, org.junit.jupiter.api.function.Executable action) {
        BusinessException ex = assertThrows(BusinessException.class, action);
        assertEquals(expected.getCode(), ex.getErrorCode().getCode());
    }
}
