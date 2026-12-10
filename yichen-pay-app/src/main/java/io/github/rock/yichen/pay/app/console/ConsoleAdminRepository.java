package io.github.rock.yichen.pay.app.console;

import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 控制台管理写操作：商户开通与商户用户创建。 */
@Repository
public class ConsoleAdminRepository {

    private final JdbcClient jdbc;

    public ConsoleAdminRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public boolean merchantExists(String merchantId) {
        return jdbc.sql("SELECT COUNT(*) FROM merchant WHERE id = :id")
                        .param("id", merchantId)
                        .query(Long.class)
                        .single()
                > 0;
    }

    public boolean insertMerchant(String id, String code, String name) {
        int rows = jdbc.sql(
                        """
                        INSERT INTO merchant (id, code, name, status, created_at, updated_at)
                        VALUES (:id, :code, :name, 'ACTIVE', now(), now())
                        ON CONFLICT DO NOTHING
                        """)
                .param("id", id)
                .param("code", code)
                .param("name", name)
                .update();
        return rows > 0;
    }

    public boolean insertUser(String id, String merchantId, String username, String passwordHash) {
        int rows = jdbc.sql(
                        """
                        INSERT INTO app_user (id, merchant_id, username, password_hash, role, enabled,
                                              created_at, updated_at)
                        VALUES (:id, :merchantId, :username, :passwordHash, 'MERCHANT_USER', true,
                                now(), now())
                        ON CONFLICT DO NOTHING
                        """)
                .param("id", id)
                .param("merchantId", merchantId)
                .param("username", username)
                .param("passwordHash", passwordHash)
                .update();
        return rows > 0;
    }

    public List<ConsoleViews.UserRow> listUsers(String merchantId) {
        String sql = "SELECT id, username, role, merchant_id, enabled FROM app_user"
                + (merchantId == null ? "" : " WHERE merchant_id = :merchantId")
                + " ORDER BY username";
        var spec = jdbc.sql(sql);
        if (merchantId != null) {
            spec = spec.param("merchantId", merchantId);
        }
        return spec.query((rs, rowNum) -> new ConsoleViews.UserRow(
                        rs.getString("id"),
                        rs.getString("username"),
                        rs.getString("role"),
                        rs.getString("merchant_id"),
                        rs.getBoolean("enabled")))
                .list();
    }
}
