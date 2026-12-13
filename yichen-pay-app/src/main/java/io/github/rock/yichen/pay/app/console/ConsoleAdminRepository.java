package io.github.rock.yichen.pay.app.console;

import java.util.List;
import java.util.Optional;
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

    public Optional<ConsoleViews.MerchantRow> findMerchant(String merchantId) {
        return jdbc.sql("SELECT id, code, name, status, rate_limit_per_minute FROM merchant WHERE id = :id")
                .param("id", merchantId)
                .query((rs, rowNum) -> new ConsoleViews.MerchantRow(
                        rs.getString("id"),
                        rs.getString("code"),
                        rs.getString("name"),
                        rs.getString("status"),
                        rs.getObject("rate_limit_per_minute", Integer.class)))
                .optional();
    }

    /** 设置商户独立配额；quota 为空表示清除配置、跟随全局。返回 false 表示商户不存在。 */
    public boolean updateMerchantQuota(String merchantId, Integer quota) {
        int rows = jdbc.sql(
                        """
                        UPDATE merchant SET rate_limit_per_minute = :quota, updated_at = now()
                        WHERE id = :id
                        """)
                .param("id", merchantId)
                .param("quota", quota, java.sql.Types.INTEGER)
                .update();
        return rows > 0;
    }

    /** 停用或恢复商户；返回 false 表示商户不存在。 */
    public boolean updateMerchantStatus(String merchantId, String status) {
        int rows = jdbc.sql(
                        """
                        UPDATE merchant SET status = :status, updated_at = now()
                        WHERE id = :id AND status <> :status
                        """)
                .param("id", merchantId)
                .param("status", status)
                .update();
        if (rows > 0) {
            return true;
        }
        return merchantExists(merchantId);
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
