package io.github.rock.yichen.pay.app.console;

import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class ConsoleUserRepository {

    private final JdbcClient jdbc;

    public ConsoleUserRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<ConsoleUser> findByUsername(String username) {
        return jdbc.sql(
                        """
                        SELECT id, username, password_hash, role, merchant_id, enabled
                        FROM app_user
                        WHERE username = :username
                        """)
                .param("username", username)
                .query((rs, rowNum) -> new ConsoleUser(
                        rs.getString("id"),
                        rs.getString("username"),
                        rs.getString("password_hash"),
                        rs.getString("role"),
                        rs.getString("merchant_id"),
                        rs.getBoolean("enabled")))
                .optional();
    }

    /** 用户名已存在时跳过，返回是否由本次插入创建。 */
    public boolean insertIfAbsent(ConsoleUser user) {
        int rows = jdbc.sql(
                        """
                        INSERT INTO app_user (id, merchant_id, username, password_hash, role, enabled,
                                              created_at, updated_at)
                        VALUES (:id, NULLIF(:merchantId, ''), :username, :passwordHash, :role, :enabled,
                                now(), now())
                        ON CONFLICT (username) DO NOTHING
                        """)
                .param("id", user.id())
                .param("merchantId", user.merchantId() == null ? "" : user.merchantId())
                .param("username", user.username())
                .param("passwordHash", user.passwordHash())
                .param("role", user.role())
                .param("enabled", user.enabled())
                .update();
        return rows > 0;
    }
}
