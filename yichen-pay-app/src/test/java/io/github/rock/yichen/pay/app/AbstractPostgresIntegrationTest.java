package io.github.rock.yichen.pay.app;

import io.github.rock.yichen.pay.app.console.ConsoleAdminBootstrap;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * 全体集成测试共用的 PostgreSQL 单例容器（ADR 0086）。
 *
 * <p>改造前每个测试类各起一个容器、各跑一遍全量 Flyway 迁移，73 个类串行跑下来在受限环境里会偶发
 * {@code Connection refused}。现在整个 JVM 只有一个容器，由 Ryuk 在进程结束后回收；类与类之间靠
 * 每个测试方法前的 truncate 隔离，效果等价于「新容器 + 迁移跑完」。
 *
 * <p>子类只写 {@code @SpringBootTest} 与业务断言，不要再声明容器或 {@code @DynamicPropertySource}。
 */
public abstract class AbstractPostgresIntegrationTest {

    /**
     * 保留给需要在测试方法外直连数据库的用例（如 @BeforeAll 里读库时间）。
     *
     * <p>连接上限放宽到 300：上下文缓存里每个 Spring 上下文各带一个连接池，共用同一容器时叠加很容易撞上
     * PostgreSQL 默认的 100。
     */
    protected static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            // 本机多仓并行时据此分辨归属：清理只按本标签过滤，不用全机级的 label=org.testcontainers=true（ADR 0137）
            .withLabel("io.yichen.project", "yichen-pay")
            .withCommand("postgres", "-c", "max_connections=300");

    static {
        POSTGRES.start();
    }

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        // 测试是串行执行，池子开小、空闲几乎不占连接，避免几十个上下文把容器的连接数吃光
        registry.add("spring.datasource.hikari.maximum-pool-size", () -> "4");
        registry.add("spring.datasource.hikari.minimum-idle", () -> "1");
    }

    @Autowired
    private JdbcClient resetJdbc;

    @Autowired
    private ConsoleAdminBootstrap adminBootstrap;

    /**
     * 清空全部业务表，保留 Flyway 历史。表清单动态取自 {@code information_schema}，新增迁移不需要回来改这里。
     *
     * <p>清空会连带清掉两样「平台不变量」——{@code V7} 迁移插入的默认商户与 {@link ConsoleAdminBootstrap}
     * 启动时插入的平台管理员，而大量用例假设它们存在（登录、租户回落），所以清空后立刻重放。
     */
    @BeforeEach
    void resetDatabase() {
        List<String> tables = resetJdbc
                .sql(
                        """
                                SELECT table_name FROM information_schema.tables
                                 WHERE table_schema = current_schema()
                                   AND table_type = 'BASE TABLE'
                                   AND table_name <> 'flyway_schema_history'
                                """)
                .query(String.class)
                .list();
        if (!tables.isEmpty()) {
            resetJdbc
                    .sql("TRUNCATE TABLE " + String.join(", ", tables) + " RESTART IDENTITY CASCADE")
                    .update();
        }
        reseedPlatformFixtures();
    }

    private void reseedPlatformFixtures() {
        // 与 V7__add_merchant_and_console_users.sql 里的默认商户保持一致
        resetJdbc
                .sql(
                        """
                        INSERT INTO merchant (id, code, name, status, created_at, updated_at)
                        VALUES ('MRC-DEFAULT', 'default', '默认商户', 'ACTIVE', now(), now())
                        """)
                .update();
        adminBootstrap.run(new DefaultApplicationArguments(new String[0]));
    }
}
