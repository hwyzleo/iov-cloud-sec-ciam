package net.hwyz.iov.cloud.sec.ciam.service.deviceactivity;

import com.alibaba.druid.pool.DruidDataSource;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.DevicePushAppService;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.DeviceQueryAppService;
import net.hwyz.iov.cloud.sec.ciam.service.common.audit.AuditEvent;
import net.hwyz.iov.cloud.sec.ciam.service.common.audit.AuditLogger;
import net.hwyz.iov.cloud.sec.ciam.service.common.security.FieldEncryptor;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.DeviceRepository;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.DeviceDomainService;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.DevicePushDomainService;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.RefreshTokenDomainService;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.SessionDomainService;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * SEC-CIAM-DSN-CR-009 隔离集成测试最小装配（真实 MySQL）。
 * <p>
 * 不加载 Nacos 与 CIAM 全量业务组件；设备/会话/令牌仓储、转换器与事务为真实实现。
 * 不引入 Redis/Feign/Kafka；审计使用内存记录器。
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
public class DeviceActivityItTestApplication {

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
    public TransactionTemplate transactionTemplate(org.springframework.transaction.PlatformTransactionManager txManager) {
        return new TransactionTemplate(txManager);
    }

    @Bean
    public FieldEncryptor fieldEncryptor() {
        return new FieldEncryptor(Base64.getEncoder().encodeToString(
                "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8)));
    }

    @Bean
    public DevicePushDomainService devicePushDomainService() {
        return new DevicePushDomainService();
    }

    @Bean
    public DeviceDomainService deviceDomainService(DeviceRepository deviceRepository) {
        return new DeviceDomainService(deviceRepository);
    }

    @Bean
    public SessionDomainService sessionDomainService(
            net.hwyz.iov.cloud.sec.ciam.service.domain.repository.SessionRepository sessionRepository,
            net.hwyz.iov.cloud.sec.ciam.service.domain.repository.RefreshTokenRepository refreshTokenRepository,
            DeviceRepository deviceRepository) {
        return new SessionDomainService(sessionRepository, refreshTokenRepository, deviceRepository);
    }

    @Bean
    public RefreshTokenDomainService refreshTokenDomainService(
            net.hwyz.iov.cloud.sec.ciam.service.domain.repository.RefreshTokenRepository refreshTokenRepository) {
        return new RefreshTokenDomainService(refreshTokenRepository);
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
    public DevicePushAppService devicePushAppService(DeviceRepository deviceRepository,
                                                     FieldEncryptor fieldEncryptor,
                                                     DevicePushDomainService devicePushDomainService,
                                                     AuditLogger auditLogger) {
        return new DevicePushAppService(deviceRepository, fieldEncryptor, devicePushDomainService, auditLogger);
    }

    @Bean
    public DeviceQueryAppService deviceQueryAppService(DeviceRepository deviceRepository) {
        return new DeviceQueryAppService(deviceRepository);
    }

    /** 便于断言时间推进的当前时刻 */
    static Instant now() {
        return net.hwyz.iov.cloud.framework.common.util.DateTimeUtil.getNowInstant();
    }
}
