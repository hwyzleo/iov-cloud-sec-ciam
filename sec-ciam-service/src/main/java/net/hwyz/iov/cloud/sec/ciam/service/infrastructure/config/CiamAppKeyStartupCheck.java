package net.hwyz.iov.cloud.sec.ciam.service.infrastructure.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.hwyz.iov.cloud.sec.ciam.service.domain.gateway.AppSecretKms;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.stereotype.Component;

/**
 * AppKey 启动就绪检查（SEC-CIAM-DSN-CR-010 §15.10）。
 * <p>
 * 启用（{@code ciam.app-key.enabled=true}）时 fail-fast 校验：
 * <ol>
 *   <li>Secret TTL 必须落在 7~30 天区间，越界拒绝启动（不静默修正）；</li>
 *   <li>OpenBao 地址/令牌/transit-key 必须齐备（由环境统一注入，不硬编码）；</li>
 *   <li>Secret 托管端口必须已装配（不允许多实现歧义）。</li>
 * </ol>
 * 关闭时不校验：四个能力统一 701342 fail-closed，已签发 AppKey 与密文保留。
 * 检查只记录布尔结论，<strong>绝不记录令牌、地址凭据或 Secret</strong>。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CiamAppKeyStartupCheck implements InitializingBean {

    private final CiamAppKeyProperties properties;
    private final AppSecretKms appSecretKms;

    @Override
    public void afterPropertiesSet() {
        if (!properties.isEnabled()) {
            log.info("[app-key] 功能开关关闭：签发/轮换/查询/吊销统一 fail-closed（701342），已签发密钥保留");
            return;
        }
        if (!properties.isSecretTtlWithinBounds()) {
            throw new IllegalStateException(
                    "ciam.app-key.secret-ttl 必须位于 7~30 天区间（当前=" + properties.getSecretTtl()
                            + "），越界拒绝启动");
        }
        if (!properties.isOpenBaoConfigured()) {
            throw new IllegalStateException(
                    "ciam.app-key.enabled=true 时 ciam.app-key.openbao.{address,token,transit-key} 必须齐备"
                            + "（由环境统一注入，代码不硬编码）");
        }
        if (appSecretKms == null) {
            throw new IllegalStateException("AppSecretKms 端口未装配，AppKey 能力不可用");
        }
        log.info("[app-key] 功能启用：secretTtl={}，托管实现={}",
                properties.getSecretTtl(), appSecretKms.getClass().getSimpleName());
    }
}
