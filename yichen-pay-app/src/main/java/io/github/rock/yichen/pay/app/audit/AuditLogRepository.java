package io.github.rock.yichen.pay.app.audit;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 平台管理操作审计：只记录已成功的动作，不保存密钥、签名等敏感信息。 */
@Repository
public class AuditLogRepository {

    private final JdbcClient jdbc;

    public AuditLogRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public record AuditLogEntry(
            long id,
            String actor,
            String action,
            String targetType,
            String targetId,
            String merchantId,
            String detail,
            Instant createdAt) {}

    public record AuditLogPage(List<AuditLogEntry> items, long total) {}

    public void insert(
            String actor,
            String action,
            String targetType,
            String targetId,
            String merchantId,
            String detail,
            Instant createdAt) {
        jdbc.sql(
                        """
                        INSERT INTO audit_log (actor, action, target_type, target_id, merchant_id,
                                               detail, created_at)
                        VALUES (:actor, :action, :targetType, :targetId, :merchantId, :detail,
                                :createdAt)
                        """)
                .param("actor", actor)
                .param("action", action)
                .param("targetType", targetType)
                .param("targetId", targetId)
                .param("merchantId", merchantId == null ? "" : merchantId)
                .param("detail", detail == null ? "" : detail)
                .param("createdAt", Timestamp.from(createdAt))
                .update();
    }

    /**
     * 删除创建时间早于 {@code cutoff} 的记录，单次最多 {@code limit} 行；返回实际删除行数。
     * 分批删除避免长事务与长时间持锁，供保留策略循环调用。
     */
    public int deleteOlderThan(Instant cutoff, int limit) {
        return jdbc.sql(
                        """
                        DELETE FROM audit_log
                        WHERE id IN (
                            SELECT id FROM audit_log
                            WHERE created_at < :cutoff
                            ORDER BY created_at, id
                            LIMIT :limit)
                        """)
                .param("cutoff", Timestamp.from(cutoff))
                .param("limit", Math.max(1, limit))
                .update();
    }

    /** 按操作人、动作与商户过滤，结果按时间倒序。 */
    public AuditLogPage list(String actor, String action, String merchantId, int page, int size) {
        StringBuilder where = new StringBuilder(" WHERE 1 = 1");
        Map<String, Object> params = new LinkedHashMap<>();
        if (actor != null) {
            where.append(" AND actor = :actor");
            params.put("actor", actor);
        }
        if (action != null) {
            where.append(" AND action = :action");
            params.put("action", action);
        }
        if (merchantId != null) {
            where.append(" AND merchant_id = :merchantId");
            params.put("merchantId", merchantId);
        }

        long total = jdbc.sql("SELECT COUNT(*) FROM audit_log" + where)
                .params(params)
                .query(Long.class)
                .single();

        params.put("limit", size);
        params.put("offset", (long) page * size);
        List<AuditLogEntry> items = jdbc.sql(
                        """
                        SELECT id, actor, action, target_type, target_id, merchant_id, detail, created_at
                        FROM audit_log
                        """
                                + where
                                + " ORDER BY created_at DESC, id DESC LIMIT :limit OFFSET :offset")
                .params(params)
                .query((rs, rowNum) -> new AuditLogEntry(
                        rs.getLong("id"),
                        rs.getString("actor"),
                        rs.getString("action"),
                        rs.getString("target_type"),
                        rs.getString("target_id"),
                        rs.getString("merchant_id"),
                        rs.getString("detail"),
                        rs.getTimestamp("created_at").toInstant()))
                .list();

        return new AuditLogPage(items, total);
    }
}
