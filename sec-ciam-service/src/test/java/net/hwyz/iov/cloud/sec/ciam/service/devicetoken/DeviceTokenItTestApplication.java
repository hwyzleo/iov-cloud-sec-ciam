package net.hwyz.iov.cloud.sec.ciam.service.devicetoken;

import com.alibaba.druid.pool.DruidDataSource;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.OAuthAppService;
import net.hwyz.iov.cloud.sec.ciam.service.common.audit.AuditLogger;
import net.hwyz.iov.cloud.sec.ciam.service.common.security.PasswordEncoder;
import net.hwyz.iov.cloud.sec.ciam.service.domain.gateway.DeviceProofVerification;
import net.hwyz.iov.cloud.sec.ciam.service.domain.gateway.DeviceProofVerifier;
import net.hwyz.iov.cloud.sec.ciam.service.domain.gateway.DeviceTokenRateLimiter;
import net.hwyz.iov.cloud.sec.ciam.service.domain.gateway.LoginTicketConsumer;
import net.hwyz.iov.cloud.sec.ciam.service.domain.gateway.VehicleBindingFact;
import net.hwyz.iov.cloud.sec.ciam.service.domain.gateway.VehicleBindingResolver;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.DeviceAuthorizationService;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.DeviceSessionDomainService;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.IviSessionDomainService;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.JwtTokenService;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.OAuthAuthorizationService;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.OAuthClientDomainService;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.OidcService;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.RefreshTokenDomainService;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.SessionDomainService;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.UserDomainService;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.cache.RedisDeviceTokenRateLimiter;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.config.CiamBindingTicketProperties;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.config.CiamDeviceTokenProperties;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;

import javax.sql.DataSource;
import java.time.Instant;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * SEC-CIAM-DSN-CR-005 隔离集成测试最小装配（真实 MySQL + 真实 Redis）。
 * <p>
 * 不加载 Nacos 与 CIAM 全量业务组件；VIAM 证明校验与 VMD 绑定查询使用可控桩，
 * JWT 签发使用 Mock（密钥基础设施属 CR-003 范围，另行覆盖）。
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
public class DeviceTokenItTestApplication {

    /** 桩返回的设备主体 */
    static final String PRINCIPAL = "principal-it-001";
    /** 桩返回的设备序列号 */
    static final String DEVICE_SN = "IT-IVI-SN-000001";
    /** 桩返回的 VIN */
    static final String VIN = "LSVAA1234567890AB";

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
    public LettuceConnectionFactory redisConnectionFactory(
            @Value("${ciam.it.redis.host}") String host,
            @Value("${ciam.it.redis.port}") int port,
            @Value("${ciam.it.redis.password:}") String password,
            @Value("${ciam.it.redis.database:13}") int database) {
        RedisStandaloneConfiguration config = new RedisStandaloneConfiguration(host, port);
        if (password != null && !password.isBlank()) {
            config.setPassword(password);
        }
        config.setDatabase(database);
        return new LettuceConnectionFactory(config);
    }

    @Bean
    public StringRedisTemplate stringRedisTemplate(LettuceConnectionFactory factory) {
        return new StringRedisTemplate(factory);
    }

    @Bean
    public AuditLogger auditLogger() {
        return event -> {
        };
    }

    @Bean
    public CiamDeviceTokenProperties ciamDeviceTokenProperties() {
        CiamDeviceTokenProperties properties = new CiamDeviceTokenProperties();
        properties.setEnabled(true);
        properties.setAllowedClientIds(new java.util.ArrayList<>(java.util.List.of("ivi-capp")));
        properties.setDeviceScopes(new java.util.ArrayList<>(
                java.util.List.of("vehicle.activation", "vehicle.privacy.report")));
        properties.getRateLimit().setPerDevicePerMinute(50);
        return properties;
    }

    @Bean
    public DeviceTokenRateLimiter deviceTokenRateLimiter(StringRedisTemplate redisTemplate,
                                                         CiamDeviceTokenProperties properties) {
        return new RedisDeviceTokenRateLimiter(redisTemplate, properties);
    }

    /**
     * VIAM 证明校验桩：受控返回有效结论（真实 VIAM 联调另列，未执行）。
     */
    @Bean
    public DeviceProofVerifier deviceProofVerifier() {
        return (deviceId, proofType, proof, nonce) -> DeviceProofVerification.builder()
                .valid(true)
                .devicePrincipal(PRINCIPAL)
                // 模拟 VIAM 已登记事实：deviceSn 与请求线索一致（用于隔离各用例设备）
                .deviceSn(deviceId == null || deviceId.isBlank() ? DEVICE_SN : deviceId)
                .deviceStatus("ACTIVE")
                .reasonCode("PROOF_VALID")
                .verifiedAt(Instant.now())
                .build();
    }

    /**
     * VMD 绑定查询桩：受控返回 BOUND + VIN（真实 VMD 联调另列，未执行）。
     */
    @Bean
    public VehicleBindingResolver vehicleBindingResolver() {
        return (deviceId, deviceCategory) -> VehicleBindingFact.builder()
                .state(VehicleBindingFact.State.BOUND)
                .vin(VIN)
                .factRef("vehiclePartBinding:" + VIN + ":1")
                .updatedAt(Instant.now())
                .build();
    }

    @Bean
    public PasswordEncoder ciamPasswordEncoder() {
        return new PasswordEncoder(4);
    }

    @Bean
    public DeviceSessionDomainService deviceSessionDomainService(
            net.hwyz.iov.cloud.sec.ciam.service.domain.repository.DeviceSessionRepository repository) {
        return new DeviceSessionDomainService(repository);
    }

    @Bean
    public JwtTokenService jwtTokenService() {
        JwtTokenService service = mock(JwtTokenService.class);
        when(service.generateAccessToken(any())).thenReturn("jwt-it-device-token");
        return service;
    }

    @Bean
    public SessionDomainService sessionDomainService(
            net.hwyz.iov.cloud.sec.ciam.service.domain.repository.SessionRepository sessionRepository,
            net.hwyz.iov.cloud.sec.ciam.service.domain.repository.RefreshTokenRepository refreshTokenRepository,
            net.hwyz.iov.cloud.sec.ciam.service.domain.repository.DeviceRepository deviceRepository) {
        return new SessionDomainService(sessionRepository, refreshTokenRepository, deviceRepository);
    }

    @Bean
    public OAuthAppService oAuthAppService(
            OAuthClientDomainService oAuthClientDomainService,
            DeviceSessionDomainService deviceSessionDomainService,
            SessionDomainService sessionDomainService,
            DeviceProofVerifier deviceProofVerifier,
            VehicleBindingResolver vehicleBindingResolver,
            DeviceTokenRateLimiter deviceTokenRateLimiter,
            CiamDeviceTokenProperties deviceTokenProperties,
            JwtTokenService jwtTokenService,
            AuditLogger auditLogger) {
        return new OAuthAppService(
                mock(OAuthAuthorizationService.class),
                mock(DeviceAuthorizationService.class),
                mock(RefreshTokenDomainService.class),
                jwtTokenService,
                mock(OidcService.class),
                oAuthClientDomainService,
                deviceSessionDomainService,
                sessionDomainService,
                deviceProofVerifier,
                vehicleBindingResolver,
                deviceTokenRateLimiter,
                mock(net.hwyz.iov.cloud.sec.ciam.service.domain.gateway.LoginTicketConsumer.class),
                mock(net.hwyz.iov.cloud.sec.ciam.service.domain.service.IviSessionDomainService.class),
                mock(net.hwyz.iov.cloud.sec.ciam.service.domain.service.UserDomainService.class),
                deviceTokenProperties,
                new net.hwyz.iov.cloud.sec.ciam.service.infrastructure.config.CiamBindingTicketProperties(),
                auditLogger);
    }

    @Bean
    public OAuthClientDomainService oAuthClientDomainService(
            net.hwyz.iov.cloud.sec.ciam.service.domain.repository.OAuthClientRepository clientRepository,
            PasswordEncoder passwordEncoder) {
        return new OAuthClientDomainService(clientRepository, passwordEncoder);
    }
}
