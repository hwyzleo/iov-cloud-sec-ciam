package net.hwyz.iov.cloud.sec.ciam.service.usersearch;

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
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.EnableTransactionManagement;

import javax.sql.DataSource;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Base64;

import static org.mockito.Mockito.mock;

/**
 * SEC-CIAM-DSN-CR-013 隔离集成测试最小装配（真实 MySQL + 真实 PageHelper 物理分页）。
 * <p>
 * 与 CR-011 的 IT 装配差异：<b>不排除</b> {@code PageHelperAutoConfiguration}，
 * 以便验证分页插件真实织入 {@code LIMIT}（TC013-12）；未参与检索路径的协作者以 Mock 注入。
 * 额外注册 SQL 捕获拦截器（{@link SqlCaptureInterceptor}）用于断言物理分页与 count 语句。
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
        "net.hwyz.iov.cloud.framework.mysql.time.MysqlTimeAutoConfiguration"
})
@EnableTransactionManagement
@MapperScan("net.hwyz.iov.cloud.sec.ciam.service.infrastructure.persistence.mapper")
@ComponentScan(basePackages = {
        "net.hwyz.iov.cloud.sec.ciam.service.infrastructure.persistence.repository",
        "net.hwyz.iov.cloud.sec.ciam.service.infrastructure.persistence.converter"
})
public class UserSearchItTestApplication {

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

    /** SQL 捕获拦截器（MyBatis-Plus 自动配置会收集 Interceptor bean） */
    @Bean
    public SqlCaptureInterceptor sqlCaptureInterceptor() {
        return new SqlCaptureInterceptor();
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
     * 捕获 StatementHandler 最终执行的 SQL（PageHelper 已重写，可断言 {@code LIMIT} 与 count 语句）。
     */
    @Intercepts(@Signature(type = StatementHandler.class, method = "prepare",
            args = {Connection.class, Integer.class}))
    public static class SqlCaptureInterceptor implements Interceptor {

        private static final List<String> SQLS = Collections.synchronizedList(new ArrayList<>());

        static void reset() {
            SQLS.clear();
        }

        static List<String> sqls() {
            synchronized (SQLS) {
                return List.copyOf(SQLS);
            }
        }

        @Override
        public Object intercept(Invocation invocation) throws Throwable {
            StatementHandler handler = (StatementHandler) invocation.getTarget();
            SQLS.add(handler.getBoundSql().getSql());
            return invocation.proceed();
        }
    }
}
