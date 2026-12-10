package net.hwyz.iov.cloud.sec.ciam.service.common.exception;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 错误码契约测试（SEC-CIAM-DSN-CR-012 §17.9 TC012-12）。
 *
 * <p>锁定 701344 NICKNAME_DUPLICATED 的登记与语义，并防止错误码重复占用。
 */
class CiamErrorCodeContractTest {

    @Test
    @DisplayName("TC012-12 701344 已登记且语义为「昵称已被使用」")
    void nicknameDuplicatedRegistered() {
        CiamErrorCode code = CiamErrorCode.NICKNAME_DUPLICATED;

        assertEquals("701344", code.getCode());
        assertEquals("昵称已被使用", code.getMessage());
    }

    @Test
    @DisplayName("TC012-12 错误码全局唯一（新增码不得复用已占用编号）")
    void errorCodesAreUnique() {
        Map<String, Long> counts = Arrays.stream(CiamErrorCode.values())
                .map(CiamErrorCode::getCode)
                .collect(Collectors.groupingBy(Function.identity(), Collectors.counting()));

        counts.forEach((code, count) ->
                assertEquals(1L, count, "错误码重复占用: " + code));
    }
}
