package net.hwyz.iov.cloud.sec.ciam.service.domain.service;

import net.hwyz.iov.cloud.framework.common.exception.BusinessException;
import net.hwyz.iov.cloud.sec.ciam.service.common.exception.CiamErrorCode;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 设备令牌 scope 策略（SEC-CIAM-DSN-CR-005 §10.2/§10.5，D005-08）。
 * <p>
 * 设备令牌与用户令牌隔离采用双重约束：
 * <ol>
 *   <li>sub 前缀 {@code device:}（由签发链路固定）；</li>
 *   <li>scope 目录：只允许 {@code ciam.device-token.device-scopes} 声明的车端 scope，
 *       账号级 scope 一律拒绝（701331），防止设备令牌调用账号级接口。</li>
 * </ol>
 * 请求未声明 scope 时取“客户端已登记 scope ∩ 设备 scope 目录”的交集，
 * 不隐式放大授权；交集为空则拒绝。
 */
public final class DeviceScopePolicy {

    private DeviceScopePolicy() {
    }

    /**
     * 解析并校验设备令牌 scope。
     *
     * @param requestedScopes 请求声明的 scope 列表（可空）
     * @param clientScopes    客户端已登记 scope 列表
     * @param deviceScopes    设备令牌允许的 scope 目录
     * @return 规范化后的 scope（单个空格分隔，非空）
     * @throws BusinessException DEVICE_SCOPE_FORBIDDEN（含账号级 scope 或交集为空）、
     *                           SCOPE_EXCEEDED（超出客户端允许范围）
     */
    public static String resolve(List<String> requestedScopes,
                                 List<String> clientScopes,
                                 List<String> deviceScopes) {
        Set<String> clientEntries = new LinkedHashSet<>(clientScopes == null ? List.of() : clientScopes);
        Set<String> deviceEntries = new LinkedHashSet<>(deviceScopes == null ? List.of() : deviceScopes);

        List<String> effective = new ArrayList<>();
        if (requestedScopes == null || requestedScopes.isEmpty()) {
            for (String scope : clientEntries) {
                if (deviceEntries.contains(scope) && !effective.contains(scope)) {
                    effective.add(scope);
                }
            }
        } else {
            for (String scope : requestedScopes) {
                if (!deviceEntries.contains(scope)) {
                    throw new BusinessException(CiamErrorCode.DEVICE_SCOPE_FORBIDDEN,
                            "设备令牌不得申请该授权范围: " + scope);
                }
                if (!clientEntries.contains(scope)) {
                    throw new BusinessException(CiamErrorCode.SCOPE_EXCEEDED,
                            "包含不支持的 scope: " + scope);
                }
                if (!effective.contains(scope)) {
                    effective.add(scope);
                }
            }
        }

        if (effective.isEmpty()) {
            throw new BusinessException(CiamErrorCode.DEVICE_SCOPE_FORBIDDEN,
                    "设备令牌授权范围为空");
        }
        return String.join(" ", effective);
    }
}
