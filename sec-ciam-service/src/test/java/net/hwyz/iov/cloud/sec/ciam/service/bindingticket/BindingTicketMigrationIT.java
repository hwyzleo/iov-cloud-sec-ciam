package net.hwyz.iov.cloud.sec.ciam.service.bindingticket;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Flyway 迁移路径集成测试（SEC-CIAM-DSN-CR-006 D006-08）。
 * <p>
 * 用 Spring 管理的 Flyway + 框架 Druid 数据源（含 WallFilter）执行 V1～V13，
 * 验证 V12（绑定列/索引）与 V13（ivi-capp grant/scope 登记）在真实启动路径上可应用。
 * 使用独立库 {@code ciam_cr006_fw_it}，每次开始前重建。
 */
@SpringBootTest(classes = BindingTicketMigrationIT.MigrationOnlyApplication.class,
        properties = {
                "spring.flyway.enabled=true",
                "spring.flyway.locations=classpath:db/migration",
                "spring.flyway.baseline-on-migrate=true",
                "spring.sql.init.mode=never"
        })
class BindingTicketMigrationIT {

    private static final String URL = System.getProperty("ciam.it.mysql.url",
            System.getenv().getOrDefault("CIAM_IT_MYSQL_URL",
                    "jdbc:mysql://127.0.0.1:3306/ciam_cr006_fw_it?useSSL=false&allowPublicKeyRetrieval=true"
                            + "&characterEncoding=utf8&connectionTimeZone=UTC"
                            + "&forceConnectionTimeZoneToSession=true&preserveInstants=true"));
    private static final String USER = System.getProperty("ciam.it.mysql.user",
            System.getenv().getOrDefault("CIAM_IT_MYSQL_USER", "root"));
    private static final String PASSWORD = System.getProperty("ciam.it.mysql.password",
            System.getenv().getOrDefault("CIAM_IT_MYSQL_PASSWORD", ""));

    static {
        recreateSchema();
    }

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @DynamicPropertySource
    static void datasourceProps(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> URL);
        registry.add("spring.datasource.username", () -> USER);
        registry.add("spring.datasource.password", () -> PASSWORD);
    }

    @Test
    @DisplayName("V12/V13 通过 Spring Flyway 成功应用：绑定列/索引与 ivi-capp 能力登记存在")
    void migrationsApplied() {
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE version = '12' AND success = 1", Integer.class));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE version = '13' AND success = 1", Integer.class));

        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() "
                        + "AND table_name = 'ciam_refresh_token' AND column_name = 'device_session_id'",
                Integer.class));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() "
                        + "AND table_name = 'ciam_refresh_token' AND column_name = 'vehicle_id'", Integer.class));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() "
                        + "AND table_name = 'ciam_refresh_token' AND column_name = 'client_type'", Integer.class));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() "
                        + "AND table_name = 'ciam_refresh_token' AND index_name = 'idx_device_vehicle'",
                Integer.class));

        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() "
                        + "AND table_name = 'ciam_session' AND column_name = 'device_session_id'", Integer.class));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() "
                        + "AND table_name = 'ciam_session' AND column_name = 'binding_relation_id'",
                Integer.class));

        String grants = jdbcTemplate.queryForObject(
                "SELECT grant_types FROM ciam_oauth_client WHERE client_id = 'ivi-capp'", String.class);
        assertEquals(true, grants != null && grants.contains("binding-ticket"), "ivi-capp 必须登记 binding-ticket grant");
        assertEquals(true, grants.contains("device-identity"), "既有 device-identity grant 不得丢失");

        String scopes = jdbcTemplate.queryForObject(
                "SELECT scopes FROM ciam_oauth_client WHERE client_id = 'ivi-capp'", String.class);
        assertEquals(true, scopes != null && scopes.contains("ivi.user.session"), "ivi-capp 必须登记车机用户 scope");
    }

    private static void recreateSchema() {
        String head = URL.contains("?") ? URL.substring(0, URL.indexOf('?')) : URL;
        String schema = head.substring(head.lastIndexOf('/') + 1);
        String serverUrl = head.substring(0, head.lastIndexOf('/') + 1)
                + (URL.contains("?") ? URL.substring(URL.indexOf('?')) : "");
        try (Connection connection = DriverManager.getConnection(serverUrl, USER, PASSWORD);
             Statement statement = connection.createStatement()) {
            statement.execute("DROP DATABASE IF EXISTS `" + schema + "`");
            statement.execute("CREATE DATABASE `" + schema
                    + "` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci");
        } catch (Exception e) {
            throw new IllegalStateException("CIAM CR-006 Flyway 集成测试库准备失败: " + e.getMessage(), e);
        }
    }

    @Configuration
    @EnableAutoConfiguration(excludeName = {
            "net.hwyz.iov.cloud.framework.audit.service.AsyncLogService",
            "net.hwyz.iov.cloud.framework.audit.aspect.LogAspect",
            "net.hwyz.iov.cloud.framework.security.config.WebMvcConfig",
            "net.hwyz.iov.cloud.framework.security.service.TokenService",
            "net.hwyz.iov.cloud.framework.security.aspect.PreAuthorizeAspect",
            "net.hwyz.iov.cloud.framework.security.aspect.InnerAuthAspect",
            "net.hwyz.iov.cloud.framework.security.handler.GlobalExceptionHandler",
            "net.hwyz.iov.cloud.framework.datascope.aspect.DataScopeAspect",
            "net.hwyz.iov.cloud.framework.kafka.autoconfigure.KafkaAutoConfiguration",
            "net.hwyz.iov.cloud.framework.kafka.autoconfigure.KafkaAdminOperationsAutoConfiguration",
            "net.hwyz.iov.cloud.framework.kafka.autoconfigure.KafkaTopicProvisioningAutoConfiguration",
            "net.hwyz.iov.cloud.framework.mysql.time.MysqlTimeAutoConfiguration"
    })
    static class MigrationOnlyApplication {
    }
}
