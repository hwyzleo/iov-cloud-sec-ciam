package net.hwyz.iov.cloud.sec.ciam.service.domain.service;

import net.hwyz.iov.cloud.framework.common.exception.BusinessException;
import net.hwyz.iov.cloud.sec.ciam.service.common.exception.CiamErrorCode;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 车机用户令牌 scope 策略（SEC-CIAM-DSN-CR-006 D006-03）。
 * <p>
 * 双重约束，不隐式放大授权：
 * <ol>
 *   <li>{@code ciam.binding-ticket.user-scopes} 声明的车机最小 scope 目录；</li>
 *   <li>客户端（{@code ciam_oauth_client.scopes}）已登记的 scope（V13 为 ivi-capp 登记
 *       {@code ivi.user.session}）。</li>
 * </ol>
 * 取两者交集；交集为空即拒绝签发，不下发账号级敏感 scope。
 */
public final class IviUserScopePolicy {

    private IviUserScopePolicy() {
    }

    /**
     * 解析车机用户令牌 scope。
     *
     * @param clientScopes     客户端已登记 scope 列表
     * @param configuredScopes 配置的车机用户 scope 目录
     * @return 规范化后的 scope（单个空格分隔，非空）
     * @throws BusinessException SCOPE_EXCEEDED 交集为空（含客户端未登记车机用户 scope）
     */
    public static String resolve(List<String> clientScopes, List<String> configuredScopes) {
        Set<String> clientEntries = new LinkedHashSet<>(clientScopes == null ? List.of() : clientScopes);
        Set<String> configuredEntries =
                new LinkedHashSet<>(configuredScopes == null ? List.of() : configuredScopes);

        List<String> effective = new ArrayList<>();
        for (String scope : configuredEntries) {
            if (clientEntries.contains(scope) && !effective.contains(scope)) {
                effective.add(scope);
            }
        }

        if (effective.isEmpty()) {
            throw new BusinessException(CiamErrorCode.SCOPE_EXCEEDED,
                    "客户端未登记车机用户令牌授权范围");
        }
        return String.join(" ", effective);
    }
}
