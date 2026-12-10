package net.hwyz.iov.cloud.sec.ciam.service.mptaccount;

import com.alibaba.druid.pool.DruidDataSource;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.AccountQueryAppService;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.AdminAccountAppService;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.AvatarUploadAppService;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.DevicePushAppService;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.UserProfileAppService;
import net.hwyz.iov.cloud.sec.ciam.service.common.audit.AuditLogger;
import net.hwyz.iov.cloud.sec.ciam.service.common.security.FieldEncryptor;
import net.hwyz.iov.cloud.sec.ciam.service.domain.gateway.AvatarUploadRegistry;
import net.hwyz.iov.cloud.sec.ciam.service.domain.gateway.ImageObjectInfo;
import net.hwyz.iov.cloud.sec.ciam.service.domain.gateway.ImageStorageGateway;
import net.hwyz.iov.cloud.sec.ciam.service.domain.gateway.ImageUploadTicket;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.DeactivationRequestRepository;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.MergeRequestRepository;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.UserCredentialRepository;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.UserIdentityRepository;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.UserProfileRepository;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.UserRepository;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.UserTagRepository;
import net.hwyz.iov.cloud.sec.ciam.service.domain.search.SearchService;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.EnableTransactionManagement;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import static org.mockito.Mockito.mock;

/**
 * SEC-CIAM-DSN-CR-012 隔离集成测试最小装配（真实 MySQL）。
 *
 * <p>不加载 Nacos 与 CIAM 全量业务组件；用户/标识/资料仓储为真实实现，账号写入与查询应用服务
 * 走真实链路。头像上传复用 CR-004 应用服务，存储网关为可控桩、归属登记为内存实现
 * （真实 EDD-OSS 契约与 Redis 登记由 CR-004 的 IT 覆盖）。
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
public class MptAccountItTestApplication {

    @Bean
    public DataSource dataSource(@Value("${spring.datasource.url}") String url,
                                 @Value("${spring.datasource.username:root}") String user,
                                 @Value("${spring.datasource.password:}") String password) {
        DruidDataSource dataSource = new DruidDataSource();
        dataSource.setUrl(url);
        dataSource.setUsername(user);
        dataSource.setPassword(password);
        // 环境缺失时快速失败，避免无限制重连导致测试挂起（环境不可用不得静默跳过）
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
    public AuditLogger auditLogger() {
        return event -> {
        };
    }

    @Bean
    public FieldEncryptor fieldEncryptor() {
        return new FieldEncryptor(Base64.getEncoder()
                .encodeToString("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8)));
    }

    @Bean
    public DevicePushAppService devicePushAppService() {
        return mock(DevicePushAppService.class);
    }

    @Bean
    public AdminAccountAppService adminAccountAppService(UserRepository userRepository,
                                                         UserIdentityRepository identityRepository,
                                                         UserProfileRepository profileRepository,
                                                         UserCredentialRepository credentialRepository,
                                                         AuditLogger auditLogger,
                                                         FieldEncryptor fieldEncryptor,
                                                         DevicePushAppService devicePushAppService) {
        return new AdminAccountAppService(userRepository, identityRepository, profileRepository,
                credentialRepository, auditLogger, fieldEncryptor, devicePushAppService);
    }

    @Bean
    public AccountQueryAppService accountQueryAppService(UserRepository userRepository,
                                                         UserIdentityRepository identityRepository,
                                                         UserProfileRepository profileRepository,
                                                         FieldEncryptor fieldEncryptor) {
        return new AccountQueryAppService(userRepository, identityRepository, profileRepository,
                mock(UserTagRepository.class), mock(MergeRequestRepository.class),
                mock(DeactivationRequestRepository.class), mock(SearchService.class), fieldEncryptor);
    }

    @Bean
    public UserProfileAppService userProfileAppService(UserProfileRepository profileRepository,
                                                       AuditLogger auditLogger) {
        return new UserProfileAppService(profileRepository, auditLogger);
    }

    @Bean
    public AvatarUploadRegistry avatarUploadRegistry() {
        return new InMemoryAvatarUploadRegistry();
    }

    /**
     * 可控的图片存储网关桩：objectId 即上传任务标识，accessUrl 由 record 生成。
     */
    @Bean
    public ImageStorageGateway imageStorageGateway() {
        return new ImageStorageGateway() {
            @Override
            public ImageUploadTicket generateUpload(String originalFilename, String contentType, long size) {
                String objectId = "it-" + originalFilename + "-" + size;
                return ImageUploadTicket.builder()
                        .objectId(objectId)
                        .objectKey("images/sec-ciam/" + objectId + ".png")
                        .uploadUrl("https://cos.example.com/presigned/" + objectId)
                        .httpMethod("PUT")
                        .contentType(contentType)
                        .expiresAt(System.currentTimeMillis() + 900_000L)
                        .build();
            }

            @Override
            public ImageObjectInfo completeUpload(String objectId) {
                return ImageObjectInfo.builder()
                        .objectId(objectId)
                        .accessUrl("https://bucket.cos.example.com/images/sec-ciam/" + objectId + ".png")
                        .contentType("image/png")
                        .size(204_800L)
                        .build();
            }
        };
    }

    @Bean
    public AvatarUploadAppService avatarUploadAppService(UserProfileAppService userProfileAppService,
                                                         ImageStorageGateway imageStorageGateway,
                                                         AvatarUploadRegistry avatarUploadRegistry,
                                                         AuditLogger auditLogger) {
        AvatarUploadAppService service = new AvatarUploadAppService(userProfileAppService,
                imageStorageGateway, avatarUploadRegistry, auditLogger);
        // 手工装配不经过 @Value 注入，显式打开开关并设置归属登记 TTL
        ReflectionTestUtils.setField(service, "uploadEnabled", true);
        ReflectionTestUtils.setField(service, "registryTtlSeconds", 960L);
        return service;
    }

    /**
     * 内存归属登记：仅用于隔离集成测试，真实实现为 Redis。
     */
    static class InMemoryAvatarUploadRegistry implements AvatarUploadRegistry {

        private final Map<String, String> owners = new ConcurrentHashMap<>();
        private final Map<String, ImageObjectInfo> completions = new ConcurrentHashMap<>();

        @Override
        public void bind(String uploadId, String userId, long ttlSeconds) {
            owners.put(uploadId, userId);
        }

        @Override
        public Optional<String> findOwner(String uploadId) {
            return Optional.ofNullable(owners.get(uploadId));
        }

        @Override
        public Optional<ImageObjectInfo> findCompletion(String uploadId) {
            return Optional.ofNullable(completions.get(uploadId));
        }

        @Override
        public void markCompleted(String uploadId, String userId, ImageObjectInfo object, long ttlSeconds) {
            completions.put(uploadId, object);
        }

        @Override
        public void release(String uploadId) {
            owners.remove(uploadId);
            completions.remove(uploadId);
        }
    }
}
