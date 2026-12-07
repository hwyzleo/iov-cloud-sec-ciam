package net.hwyz.iov.cloud.sec.ciam.service.appkey;

import com.alibaba.druid.pool.DruidDataSource;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.AppKeyAppService;
import net.hwyz.iov.cloud.sec.ciam.service.common.audit.AuditEvent;
import net.hwyz.iov.cloud.sec.ciam.service.common.audit.AuditLogger;
import net.hwyz.iov.cloud.sec.ciam.service.domain.gateway.AppSecretKms;
import net.hwyz.iov.cloud.sec.ciam.service.domain.gateway.AppSecretKmsException;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.AppKeyDomainService;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.config.CiamAppKeyProperties;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.EnableTransactionManagement;

import javax.sql.DataSource;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * SEC-CIAM-DSN-CR-010 隔离集成测试最小装配（真实 MySQL + Fake 托管端口）。
 * <p>
 * 不加载 Nacos 与 CIAM 全量业务组件；AppKey 仓储与事务为真实实现；
 * Secret 托管以内存 Fake 替代（OpenBao 真实联调不在本 IT 范围，保持阻断）；
 * 审计使用内存记录器，便于断言“审计不含 Secret 明文/密文”。
 */
@Configuration
@EnableAutoConfiguration(excludeName = {
        "org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration",
        "org.springframework.boot.autoconfigure.data.redis.RedisReactiveAutoConfiguration",
        "org.springframework.boot.autoconfigure.data.redis.RedisRepositoriesAutoConfiguration",
        "org.springframework.boot.autoconfigure.flyway.FlywayAutoConfiguration",
        "net.hwyz.iov.cloud.framework.security.config.WebMvcConfig",
        "net.hwyz.iov.cloud.framework.security.service.TokenService",
        "net.hwyz.iov.cloud.framework.security.aspect.PreAuthorizeAspect",
        "net.hwyz.iov.cloud.framework.security.aspect.InnerAuthAspect",
        "net.hwyz.iov.cloud.framework.security.handler.GlobalExceptionHandler",
        "net.hwyz.iov.cloud.framework.security.crypto.config.CryptoAutoConfiguration",
        "net.hwyz.iov.cloud.framework.security.crypto.revocation.config.PkiRevocationAutoConfiguration",
        "net.hwyz.iov.cloud.framework.audit.service.AsyncLogService",
        "net.hwyz.iov.cloud.framework.audit.aspect.LogAspect",
        "net.hwyz.iov.cloud.framework.kafka.autoconfigure.KafkaAutoConfiguration",
        "net.hwyz.iov.cloud.framework.kafka.autoconfigure.KafkaAdminOperationsAutoConfiguration",
        "net.hwyz.iov.cloud.framework.kafka.autoconfigure.KafkaTopicProvisioningAutoConfiguration",
        "net.hwyz.iov.cloud.framework.datascope.aspect.DataScopeAspect",
        "net.hwyz.iov.cloud.framework.redis.config.RedisConfig",
        "net.hwyz.iov.cloud.framework.redis.config.LoadBalancerCacheConfig",
        "net.hwyz.iov.cloud.framework.redis.service.RedisService",
        "com.github.pagehelper.autoconfigure.PageHelperAutoConfiguration",
        "net.hwyz.iov.cloud.framework.mysql.time.MysqlTimeAutoConfiguration"
})
@EnableTransactionManagement
@MapperScan("net.hwyz.iov.cloud.sec.ciam.service.infrastructure.persistence.mapper")
@ComponentScan(basePackages = {
        "net.hwyz.iov.cloud.sec.ciam.service.infrastructure.persistence.repository",
        "net.hwyz.iov.cloud.sec.ciam.service.infrastructure.persistence.converter"
})
public class AppKeyItTestApplication {

    /** 记录到内存的审计器（断言脱敏用） */
    static final List<AuditEvent> AUDIT_EVENTS = new CopyOnWriteArrayList<>();

    @Bean
    public DataSource dataSource(@Value("${spring.datasource.url}") String url,
                                 @Value("${spring.datasource.username:root}") String user,
                                 @Value("${spring.datasource.password:}") String password) {
        DruidDataSource dataSource = new DruidDataSource();
        dataSource.setUrl(url);
        dataSource.setUsername(user);
        dataSource.setPassword(password);
        dataSource.setInitialSize(0);
        dataSource.setMaxWait(5000L);
        dataSource.setConnectionErrorRetryAttempts(0);
        dataSource.setBreakAfterAcquireFailure(true);
        return dataSource;
    }

    @Bean
    public JdbcTemplate jdbcTemplate(DataSource dataSource) {
        return new JdbcTemplate(dataSource);
    }

    @Bean
    public CiamAppKeyProperties ciamAppKeyProperties() {
        CiamAppKeyProperties properties = new CiamAppKeyProperties();
        properties.setEnabled(true);
        properties.setSecretTtl(Duration.ofDays(7));
        return properties;
    }

    @Bean
    public AppSecretKms appSecretKms() {
        return new AppSecretKms() {
            @Override
            public String encrypt(byte[] plaintext) {
                return "vault:v1:" + Base64.getEncoder().encodeToString(plaintext);
            }

            @Override
            public byte[] decrypt(String ciphertext) {
                if (ciphertext == null || !ciphertext.startsWith("vault:v1:")) {
                    throw new AppSecretKmsException("unsupported ciphertext");
                }
                return Base64.getDecoder().decode(ciphertext.substring("vault:v1:".length()));
            }
        };
    }

    @Bean
    public AuditLogger auditLogger() {
        return event -> {
            if (event != null) {
                AUDIT_EVENTS.add(event);
            }
        };
    }

    @Bean
    public AppKeyDomainService appKeyDomainService() {
        return new AppKeyDomainService();
    }

    @Bean
    public AppKeyAppService appKeyAppService(
            net.hwyz.iov.cloud.sec.ciam.service.domain.repository.AppKeyRepository appKeyRepository,
            AppSecretKms appSecretKms,
            CiamAppKeyProperties properties,
            AppKeyDomainService domainService,
            AuditLogger auditLogger) {
        return new AppKeyAppService(appKeyRepository, appSecretKms, properties, domainService, auditLogger);
    }
}
