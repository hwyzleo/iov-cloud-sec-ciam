package net.hwyz.iov.cloud.sec.ciam.service.domain.service;

import net.hwyz.iov.cloud.framework.common.exception.BusinessException;
import net.hwyz.iov.cloud.sec.ciam.service.common.exception.CiamErrorCode;
import net.hwyz.iov.cloud.sec.ciam.service.domain.enums.PushChannel;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 设备推送端点领域规则测试（SEC-CIAM-DSN-CR-008 D008-02/D008-03/D008-09）。
 */
class DevicePushDomainServiceTest {

    private final DevicePushDomainService domainService = new DevicePushDomainService();

    // ---- token 规范化与清除语义 ----

    @Test
    @DisplayName("pushToken 字段缺失必须拒绝，不能被当作清除")
    void missingTokenIsRejected() {
        BusinessException ex = assertThrows(BusinessException.class,
                () -> domainService.normalizePushToken(null));
        assertEquals(CiamErrorCode.INVALID_PARAM, ex.getErrorCode());
    }

    @Test
    @DisplayName("显式空白 token 视为清除")
    void blankTokenMeansClear() {
        assertEquals("", domainService.normalizePushToken(""));
        assertEquals("", domainService.normalizePushToken("   "));
        assertEquals("", domainService.normalizePushToken("\t\n"));
    }

    @Test
    @DisplayName("token 去首尾空白后保留原值")
    void tokenIsTrimmed() {
        assertEquals("token-abc", domainService.normalizePushToken("  token-abc  "));
    }

    @Test
    @DisplayName("token 超过 128 字节拒绝（按 UTF-8 字节，不按字符数）")
    void tokenOver128BytesIsRejected() {
        String ascii128 = "a".repeat(128);
        assertEquals(ascii128, domainService.normalizePushToken(ascii128));

        BusinessException asciiEx = assertThrows(BusinessException.class,
                () -> domainService.normalizePushToken("a".repeat(129)));
        assertEquals(CiamErrorCode.INVALID_PARAM, asciiEx.getErrorCode());

        // 64 个中文字符 = 192 字节，字符数未超但字节数超限，必须拒绝
        BusinessException cjkEx = assertThrows(BusinessException.class,
                () -> domainService.normalizePushToken("推".repeat(64)));
        assertEquals(CiamErrorCode.INVALID_PARAM, cjkEx.getErrorCode());
    }

    // ---- 通道枚举 ----

    @Test
    @DisplayName("八个通道编码全部合法，且大小写不敏感、去空白")
    void allChannelsSupported() {
        assertEquals(PushChannel.JPUSH, domainService.requireChannel("JPUSH"));
        assertEquals(PushChannel.APNS, domainService.requireChannel("apns"));
        assertEquals(PushChannel.FCM, domainService.requireChannel(" FCM "));
        for (PushChannel channel : PushChannel.values()) {
            assertEquals(channel, domainService.requireChannel(channel.getCode()));
        }
        assertEquals(8, PushChannel.values().length);
    }

    @Test
    @DisplayName("通道缺失或不在枚举内拒绝")
    void invalidChannelRejected() {
        assertEquals(CiamErrorCode.INVALID_PARAM,
                assertThrows(BusinessException.class, () -> domainService.requireChannel(null)).getErrorCode());
        assertEquals(CiamErrorCode.INVALID_PARAM,
                assertThrows(BusinessException.class, () -> domainService.requireChannel("  ")).getErrorCode());
        assertEquals(CiamErrorCode.INVALID_PARAM,
                assertThrows(BusinessException.class, () -> domainService.requireChannel("BAIDU")).getErrorCode());
    }

    // ---- appId 一致性 ----

    @Test
    @DisplayName("appId 必须与认证客户端及设备登记客户端一致")
    void appIdMustMatchClientAndDevice() {
        assertEquals("android-capp", domainService.requireAppId("android-capp", "android-capp", "android-capp"));
        // 设备登记 clientId 为空的历史数据：只校认证客户端
        assertEquals("android-capp", domainService.requireAppId("android-capp", "android-capp", null));

        assertEquals(CiamErrorCode.INVALID_PARAM,
                assertThrows(BusinessException.class,
                        () -> domainService.requireAppId(null, "android-capp", "android-capp")).getErrorCode());
        assertEquals(CiamErrorCode.FORBIDDEN,
                assertThrows(BusinessException.class,
                        () -> domainService.requireAppId("iphone-capp", "android-capp", "android-capp")).getErrorCode());
        assertEquals(CiamErrorCode.FORBIDDEN,
                assertThrows(BusinessException.class,
                        () -> domainService.requireAppId("android-capp", "android-capp", "iphone-capp")).getErrorCode());
        assertEquals(CiamErrorCode.FORBIDDEN,
                assertThrows(BusinessException.class,
                        () -> domainService.requireAppId("android-capp", null, "android-capp")).getErrorCode());
    }

    // ---- 密文与原因码 ----

    @Test
    @DisplayName("密文长度兜底：空拒绝、超列宽拒绝、等于列宽通过")
    void cipherLengthGuarded() {
        assertDoesNotThrow(() -> domainService.requireCipherFits("a".repeat(256)));
        assertEquals(CiamErrorCode.INVALID_PARAM,
                assertThrows(BusinessException.class,
                        () -> domainService.requireCipherFits("a".repeat(257))).getErrorCode());
        assertEquals(CiamErrorCode.INTERNAL_ERROR,
                assertThrows(BusinessException.class, () -> domainService.requireCipherFits("  ")).getErrorCode());
    }

    @Test
    @DisplayName("失效原因码长度受限，空值规范化为 null")
    void reasonLengthGuarded() {
        assertNull(domainService.validateReason(null));
        assertNull(domainService.validateReason("   "));
        assertEquals("CHANNEL_UNREGISTERED", domainService.validateReason(" CHANNEL_UNREGISTERED "));
        assertEquals(CiamErrorCode.INVALID_PARAM,
                assertThrows(BusinessException.class,
                        () -> domainService.validateReason("R".repeat(65))).getErrorCode());
    }

    // ---- 脱敏 ----

    @Test
    @DisplayName("短 token 使用全掩码，不返回原值")
    void shortTokenIsFullyMasked() {
        assertEquals("****", domainService.suffixOf("abc"));
        assertEquals("****", domainService.suffixOf("a"));
        assertNull(domainService.suffixOf(null));
        assertNull(domainService.suffixOf("  "));
    }

    @Test
    @DisplayName("长度达标 token 仅暴露后 4 位")
    void longTokenSuffixOnly() {
        assertEquals("abcd", domainService.suffixOf("abcd"));
        assertEquals("wxyz", domainService.suffixOf("0123456789wxyz"));
    }

    @Test
    @DisplayName("设备标识脱敏不出现完整值")
    void deviceIdMasked() {
        assertEquals("-", domainService.maskDeviceId(null));
        assertEquals("***", domainService.maskDeviceId("DEV123"));
        assertEquals("DEV***789", domainService.maskDeviceId("DEV-ABC-789"));
        assertFalse(domainService.maskDeviceId("DEV-ABC-789").contains("ABC"));
    }
}
