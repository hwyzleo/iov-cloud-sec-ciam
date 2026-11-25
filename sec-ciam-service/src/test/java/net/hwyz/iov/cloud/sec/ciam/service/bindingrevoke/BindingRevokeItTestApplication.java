package net.hwyz.iov.cloud.sec.ciam.service.bindingrevoke;

import com.alibaba.druid.pool.DruidDataSource;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.IviUserSessionRevokeAppService;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.IviUserSessionRevokeFailureAuditRecorder;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.AuditLogRepository;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.RefreshTokenRepository;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.SessionRepository;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.IviSessionDomainService;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.config.CiamIviUserSessionProperties;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.EnableTransactionManagement;

import javax.sql.DataSource;

/**
 * SEC-CIAM-DSN-CR-007 隔离集成测试最小装配（真实 MySQL）。
 * <p>
 * 不加载 Nacos 与 CIAM 全量业务组件；会话/令牌/审计仓储与事务为真实实现，
 * 不引入 Redis/Feign/Kafka。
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
@EnableConfigurationProperties(CiamIviUserSessionProperties.class)
@MapperScan("net.hwyz.iov.cloud.sec.ciam.service.infrastructure.persistence.mapper")
@ComponentScan(basePackages = {
        "net.hwyz.iov.cloud.sec.ciam.service.infrastructure.persistence.repository",
        "net.hwyz.iov.cloud.sec.ciam.service.infrastructure.persistence.converter"
})
public class BindingRevokeItTestApplication {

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
    public IviSessionDomainService iviSessionDomainService(SessionRepository sessionRepository,
                                                           RefreshTokenRepository refreshTokenRepository) {
        return new IviSessionDomainService(sessionRepository, refreshTokenRepository);
    }

    @Bean
    public IviUserSessionRevokeAppService iviUserSessionRevokeAppService(
            IviSessionDomainService iviSessionDomainService,
            AuditLogRepository auditLogRepository,
            CiamIviUserSessionProperties properties) {
        return new IviUserSessionRevokeAppService(iviSessionDomainService, auditLogRepository, properties);
    }

    @Bean
    public IviUserSessionRevokeFailureAuditRecorder iviUserSessionRevokeFailureAuditRecorder(
            AuditLogRepository auditLogRepository) {
        return new IviUserSessionRevokeFailureAuditRecorder(auditLogRepository);
    }
}
