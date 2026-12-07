package net.hwyz.iov.cloud.sec.ciam.service.userinfo;

import com.alibaba.druid.pool.DruidDataSource;
import net.hwyz.iov.cloud.sec.ciam.service.adapter.web.controller.service.ServiceUserController;
import net.hwyz.iov.cloud.sec.ciam.service.application.service.AccountQueryAppService;
import net.hwyz.iov.cloud.sec.ciam.service.common.security.FieldEncryptor;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.DeactivationRequestRepository;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.MergeRequestRepository;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.UserIdentityRepository;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.UserProfileRepository;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.UserRepository;
import net.hwyz.iov.cloud.sec.ciam.service.domain.repository.UserTagRepository;
import net.hwyz.iov.cloud.sec.ciam.service.domain.search.SearchService;
import org.apache.ibatis.executor.statement.StatementHandler;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Signature;
import org.apache.ibatis.session.ResultHandler;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.EnableTransactionManagement;

import javax.sql.DataSource;
import java.sql.Statement;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicInteger;

import static org.mockito.Mockito.mock;

/**
 * SEC-CIAM-DSN-CR-011 隔离集成测试最小装配（真实 MySQL）。
 * <p>
 * 不加载 Nacos 与 CIAM 全量业务组件；用户/资料/标签仓储为真实实现；
 * 未参与批量路径的协作者以 Mock 注入（identity/merge/deactivation/search）；
 * 额外注册 SQL 计数拦截器（{@link SqlCountInterceptor}）用于断言批量路径恰 3 条 SQL。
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
public class UserInfoBatchItTestApplication {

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

    /** SQL 计数拦截器（MyBatis-Plus 自动配置会收集 Interceptor bean） */
    @Bean
    public SqlCountInterceptor sqlCountInterceptor() {
        return new SqlCountInterceptor();
    }

    @Bean
    public FieldEncryptor fieldEncryptor() {
        return new FieldEncryptor(Base64.getEncoder().encodeToString(new byte[32]));
    }

    @Bean
    public AccountQueryAppService accountQueryAppService(UserRepository userRepository,
                                                         UserProfileRepository profileRepository,
                                                         UserTagRepository tagRepository,
                                                         FieldEncryptor fieldEncryptor) {
        return new AccountQueryAppService(userRepository,
                mock(UserIdentityRepository.class),
                profileRepository,
                tagRepository,
                mock(MergeRequestRepository.class),
                mock(DeactivationRequestRepository.class),
                mock(SearchService.class),
                fieldEncryptor);
    }

    @Bean
    public ServiceUserController serviceUserController(AccountQueryAppService accountQueryAppService) {
        return new ServiceUserController(accountQueryAppService);
    }

    /**
     * 统计实际执行的查询语句数（StatementHandler#query 每次真实 SQL 执行调用一次）。
     */
    @Intercepts(@Signature(type = StatementHandler.class, method = "query",
            args = {Statement.class, ResultHandler.class}))
    public static class SqlCountInterceptor implements Interceptor {

        private static final AtomicInteger COUNT = new AtomicInteger();

        static void reset() {
            COUNT.set(0);
        }

        static int count() {
            return COUNT.get();
        }

        @Override
        public Object intercept(Invocation invocation) throws Throwable {
            COUNT.incrementAndGet();
            return invocation.proceed();
        }
    }
}
