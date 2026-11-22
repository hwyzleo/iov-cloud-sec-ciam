package net.hwyz.iov.cloud.sec.ciam.service.bindingticket;

import com.alibaba.druid.pool.DruidDataSource;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.OAuthAppService;
import net.hwyz.iov.cloud.sec.ciam.service.common.audit.AuditLogger;
import net.hwyz.iov.cloud.sec.ciam.service.common.security.PasswordEncoder;
import net.hwyz.iov.cloud.sec.ciam.service.domain.gateway.DeviceProofVerifier;
import net.hwyz.iov.cloud.sec.ciam.service.domain.gateway.DeviceTokenRateLimiter;
import net.hwyz.iov.cloud.sec.ciam.service.domain.gateway.LoginTicketConsumer;
import net.hwyz.iov.cloud.sec.ciam.service.domain.gateway.LoginTicketFact;
import net.hwyz.iov.cloud.sec.ciam.service.domain.gateway.VehicleBindingResolver;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.DeviceRepository;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.DeviceSessionRepository;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.OAuthClientRepository;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.RefreshTokenRepository;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.SessionRepository;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.UserRepository;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.AccessTokenContext;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.DeviceAuthorizationService;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.DeviceSessionDomainService;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.IviSessionDomainService;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.JwtTokenService;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.OAuthAuthorizationService;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.OAuthClientDomainService;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.OidcService;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.RefreshTokenDomainService;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.SessionDomainService;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.TokenClaims;
import net.hwyz.iov.cloud.sec.ciam.service.domain.service.UserDomainService;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.config.CiamBindingTicketProperties;
import net.hwyz.iov.cloud.sec.ciam.service.infrastructure.config.CiamDeviceTokenProperties;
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
import java.time.Instant;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * SEC-CIAM-DSN-CR-006 隔离集成测试最小装配（真实 MySQL）。
 * <p>
 * 不加载 Nacos 与 CIAM 全量业务组件；TSP 票据消费、设备证明/绑定查询、限流与 JWT 签发使用可控桩
 * （真实 TSP 联调另列，TSP 侧 CR-019 未实现前一律 fail-closed）。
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
@EnableConfigurationProperties({CiamBindingTicketProperties.class, CiamDeviceTokenProperties.class})
@MapperScan("net.hwyz.iov.cloud.sec.ciam.service.infrastructure.persistence.mapper")
@ComponentScan(basePackages = {
        "net.hwyz.iov.cloud.sec.ciam.service.infrastructure.persistence.repository",
        "net.hwyz.iov.cloud.sec.ciam.service.infrastructure.persistence.converter"
})
public class BindingTicketItTestApplication {

    /** 用例桩：TSP 票据消费结论 */
    static volatile LoginTicketFact nextTicketFact;

    /** 用例桩：设备令牌声明（由用例按需设置） */
    static volatile TokenClaims nextDeviceClaims;

    /** 仓库存取的实际设备令牌原值 */
    static final String DEVICE_TOKEN = "jwt-it-device-token";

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
    public PasswordEncoder ciamPasswordEncoder() {
        return new PasswordEncoder(4);
    }

    @Bean
    public AuditLogger auditLogger() {
        return event -> {
        };
    }

    @Bean
    public DeviceTokenRateLimiter deviceTokenRateLimiter() {
        return (deviceId, clientId) -> DeviceTokenRateLimiter.Result.ALLOWED;
    }

    @Bean
    public LoginTicketConsumer loginTicketConsumer() {
        return ticket -> Optional.ofNullable(nextTicketFact).orElse(LoginTicketFact.unavailable());
    }

    @Bean
    public DeviceProofVerifier deviceProofVerifier() {
        return (deviceId, proofType, proof, nonce) -> null;
    }

    @Bean
    public VehicleBindingResolver vehicleBindingResolver() {
        return (deviceId, deviceCategory) -> null;
    }

    @Bean
    public JwtTokenService jwtTokenService() {
        JwtTokenService service = mock(JwtTokenService.class);
        when(service.generateAccessToken(any(AccessTokenContext.class))).thenReturn("jwt-it-user-token");
        when(service.validateAccessToken(DEVICE_TOKEN))
                .thenAnswer(invocation -> nextDeviceClaims);
        return service;
    }

    @Bean
    public UserDomainService userDomainService(UserRepository userRepository,
                                               net.hwyz.iov.cloud.sec.ciam.service.domain.repository.UserProfileRepository userProfileRepository) {
        return new UserDomainService(userRepository, userProfileRepository);
    }

    @Bean
    public IviSessionDomainService iviSessionDomainService(SessionRepository sessionRepository,
                                                           RefreshTokenRepository refreshTokenRepository) {
        return new IviSessionDomainService(sessionRepository, refreshTokenRepository);
    }

    @Bean
    public SessionDomainService sessionDomainService(SessionRepository sessionRepository,
                                                     RefreshTokenRepository refreshTokenRepository,
                                                     DeviceRepository deviceRepository) {
        return new SessionDomainService(sessionRepository, refreshTokenRepository, deviceRepository);
    }

    @Bean
    public RefreshTokenDomainService refreshTokenDomainService(RefreshTokenRepository refreshTokenRepository) {
        return new RefreshTokenDomainService(refreshTokenRepository);
    }

    @Bean
    public DeviceSessionDomainService deviceSessionDomainService(DeviceSessionRepository deviceSessionRepository) {
        return new DeviceSessionDomainService(deviceSessionRepository);
    }

    @Bean
    public OAuthClientDomainService oAuthClientDomainService(OAuthClientRepository clientRepository,
                                                             PasswordEncoder passwordEncoder) {
        return new OAuthClientDomainService(clientRepository, passwordEncoder);
    }

    @Bean
    public OAuthAppService oAuthAppService(OAuthClientDomainService oAuthClientDomainService,
                                           DeviceSessionDomainService deviceSessionDomainService,
                                           SessionDomainService sessionDomainService,
                                           RefreshTokenDomainService refreshTokenDomainService,
                                           IviSessionDomainService iviSessionDomainService,
                                           UserDomainService userDomainService,
                                           LoginTicketConsumer loginTicketConsumer,
                                           DeviceTokenRateLimiter deviceTokenRateLimiter,
                                           DeviceProofVerifier deviceProofVerifier,
                                           VehicleBindingResolver vehicleBindingResolver,
                                           JwtTokenService jwtTokenService,
                                           CiamBindingTicketProperties bindingTicketProperties,
                                           CiamDeviceTokenProperties deviceTokenProperties,
                                           AuditLogger auditLogger) {
        return new OAuthAppService(
                mock(OAuthAuthorizationService.class),
                mock(DeviceAuthorizationService.class),
                refreshTokenDomainService,
                jwtTokenService,
                mock(OidcService.class),
                oAuthClientDomainService,
                deviceSessionDomainService,
                sessionDomainService,
                deviceProofVerifier,
                vehicleBindingResolver,
                deviceTokenRateLimiter,
                loginTicketConsumer,
                iviSessionDomainService,
                userDomainService,
                deviceTokenProperties,
                bindingTicketProperties,
                auditLogger);
    }

    /** 构造 IVI 设备令牌声明（用例按需覆盖）。 */
    static TokenClaims deviceClaims(String deviceId, String deviceSessionId, String vin, String clientId) {
        return TokenClaims.builder()
                .sub("device:principal-" + deviceId)
                .deviceId(deviceId)
                .clientId(clientId)
                .clientType("IVI")
                .scope("vehicle.activation")
                .sessionId(deviceSessionId)
                .vehicleId(vin)
                .iss(Instant.now().toString())
                .build();
    }
}
