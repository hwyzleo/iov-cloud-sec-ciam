package net.hwyz.iov.cloud.sec.ciam.service.appkey;

import org.flywaydb.core.Flyway;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.concurrent.ThreadLocalRandom;

/**
 * SEC-CIAM-DSN-CR-010 AppKey 集成测试基类（AC010-11）。
 * <p>
 * 环境门禁（对齐 CR-003～009 的 IT 模式，环境缺失不得静默跳过并计为通过）：
 * <ul>
 *   <li>MySQL：{@code ciam.it.mysql.*} / {@code CIAM_IT_MYSQL_*}，隔离库 {@code ciam_cr010_it}，
 *       Flyway V1～V16 在类加载期执行；</li>
 *   <li>{@code CIAM_IT_MYSQL_REQUIRED=true} 时依赖不可用一律 FAIL；</li>
 *   <li>OpenBao 不参与 IT：Secret 托管以内存 Fake 端口替代（真实 OpenBao 联调另行留证）。</li>
 * </ul>
 */
abstract class AppKeyItBase {

    static final String RUN_SUFFIX = String.valueOf(ThreadLocalRandom.current().nextInt(1_000_000, 9_999_999));

    static final String FULL_URL = System.getProperty("ciam.it.mysql.url",
            System.getenv().getOrDefault("CIAM_IT_MYSQL_URL",
                    "jdbc:mysql://127.0.0.1:3306/ciam_cr010_it?useSSL=false&allowPublicKeyRetrieval=true"
                            + "&characterEncoding=utf8&connectionTimeZone=UTC"
                            + "&forceConnectionTimeZoneToSession=true&preserveInstants=true"));
    static final String USER = System.getProperty("ciam.it.mysql.user",
            System.getenv().getOrDefault("CIAM_IT_MYSQL_USER", "root"));
    static final String PASSWORD = System.getProperty("ciam.it.mysql.password",
            System.getenv().getOrDefault("CIAM_IT_MYSQL_PASSWORD", ""));
    static final boolean MYSQL_REQUIRED = Boolean.parseBoolean(System.getProperty("ciam.it.mysql.required",
            System.getenv().getOrDefault("CIAM_IT_MYSQL_REQUIRED", "false")));

    private static final String SCHEMA = extractSchema(FULL_URL);

    static {
        try {
            ensureSchemaAndMigrate();
        } catch (Exception e) {
            if (MYSQL_REQUIRED) {
                throw new IllegalStateException(
                        "CIAM CR-010 集成测试 MySQL 环境缺失或迁移失败（CIAM_IT_MYSQL_REQUIRED=true）："
                                + "不允许静默跳过。错误: " + e.getMessage(), e);
            }
            System.err.println("[AppKeyItBase] MySQL 不可用且未强制：相关测试将如实失败，不计为通过。"
                    + "错误: " + e.getMessage());
        }
        System.err.println("[AppKeyItBase] 环境: mysql=" + SCHEMA);
    }

    @DynamicPropertySource
    static void datasourceProps(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> FULL_URL);
        registry.add("spring.datasource.username", () -> USER);
        registry.add("spring.datasource.password", () -> PASSWORD);
        // application.yml 默认 enabled=false（回滚开关）；集成测试显式开启，
        // 避免 @ConfigurationProperties 绑定把内存装配的 true 覆盖回 false。
        registry.add("ciam.app-key.enabled", () -> "true");
        registry.add("ciam.app-key.secret-ttl", () -> "P7D");
    }

    private static void ensureSchemaAndMigrate() throws Exception {
        String serverUrl = serverLevelUrl(FULL_URL);
        try (Connection connection = DriverManager.getConnection(serverUrl, USER, PASSWORD);
             Statement statement = connection.createStatement()) {
            statement.execute("CREATE DATABASE IF NOT EXISTS `" + SCHEMA
                    + "` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci");
        }
        Flyway flyway = Flyway.configure()
                .dataSource(FULL_URL, USER, PASSWORD)
                .locations("classpath:db/migration")
                .load();
        flyway.migrate();
    }

    private static String extractSchema(String url) {
        String head = url;
        int q = url.indexOf('?');
        if (q >= 0) {
            head = url.substring(0, q);
        }
        int slash = head.lastIndexOf('/');
        if (slash < 0 || slash == head.length() - 1) {
            throw new IllegalArgumentException("无法从 JDBC URL 解析库名: " + head);
        }
        return head.substring(slash + 1);
    }

    private static String serverLevelUrl(String url) {
        int q = url.indexOf('?');
        String head = q >= 0 ? url.substring(0, q) : url;
        int slash = head.lastIndexOf('/');
        return head.substring(0, slash + 1) + (q >= 0 ? url.substring(q) : "");
    }
}
