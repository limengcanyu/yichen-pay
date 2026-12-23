package io.github.rock.yichen.pay.app.console;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * 人工结案标记的读写（ADR 0119）。
 *
 * <p>这张表只服务控制台：不动单据状态、不进账本、不对外暴露开放 API，所以不进 {@code core.port}。
 * 三条悬置跑道的计数与列表都靠它区分「还需要人处理」和「人已经核过了」。</p>
 *
 * <p>只增不改的边界在撤销：撤销写 {@code revoked_at} 三列，历史行保留，同一张单撤销后可再结案
 * （{@code uk_manual_review_active} 保证同时只有一条生效）。</p>
 */
@Component
public class ManualReviewRepository {

    private static final String COLUMNS =
            """
            SELECT id, target_type, target_id, conclusion, note, actor, created_at
            """;

    private final JdbcClient jdbc;

    public ManualReviewRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** 落一条结案标记，返回主键；同一张单已有生效标记时抛 {@link IllegalStateException}。 */
    public long insert(
            String targetType, String targetId, String conclusion, String note, String actor, Instant createdAt) {
        Long id = jdbc.sql(
                        """
                        INSERT INTO manual_review (target_type, target_id, conclusion, note, actor, created_at)
                        VALUES (:targetType, :targetId, :conclusion, :note, :actor, :createdAt)
                        RETURNING id
                        """)
                .param("targetType", targetType)
                .param("targetId", targetId)
                .param("conclusion", conclusion)
                .param("note", note)
                .param("actor", actor)
                .param("createdAt", Timestamp.from(createdAt))
                .query(Long.class)
                .single();
        return id == null ? 0 : id;
    }

    /** 某张单当前生效的结案标记。 */
    public Optional<ConsoleViews.ManualReviewSummary> findActive(String targetType, String targetId) {
        return jdbc.sql(
                        COLUMNS
                                + """
                        FROM manual_review
                        WHERE target_type = :targetType AND target_id = :targetId AND revoked_at IS NULL
                        """)
                .param("targetType", targetType)
                .param("targetId", targetId)
                .query((rs, rowNum) -> map(rs))
                .optional();
    }

    /**
     * 一批单据里哪些已有生效结案，键为 {@code target_id}。
     *
     * <p>列表页靠它一次取齐，避免逐行查造成 N+1；空集合直接返回空 Map，不发 SQL。</p>
     */
    public Map<String, ConsoleViews.ManualReviewSummary> findActiveByTargets(
            String targetType, Collection<String> targetIds) {
        if (targetIds == null || targetIds.isEmpty()) {
            return Map.of();
        }
        return jdbc
                .sql(
                        COLUMNS
                                + """
                        FROM manual_review
                        WHERE target_type = :targetType AND target_id IN (:targetIds) AND revoked_at IS NULL
                        """)
                .param("targetType", targetType)
                .param("targetIds", targetIds)
                .query((rs, rowNum) -> Map.entry(rs.getString("target_id"), map(rs)))
                .list()
                .stream()
                .collect(java.util.stream.Collectors.toMap(
                        Map.Entry::getKey, Map.Entry::getValue, (left, right) -> left, LinkedHashMap::new));
    }

    /** 按主键取一条（含已撤销），撤销端点在归属校验前用它判断存在性。 */
    public Optional<Row> findById(long id) {
        return jdbc.sql(
                        """
                        SELECT id, target_type, target_id, conclusion, note, actor, created_at, revoked_at
                        FROM manual_review WHERE id = :id
                        """)
                .param("id", id)
                .query((rs, rowNum) -> new Row(
                        rs.getLong("id"),
                        rs.getString("target_type"),
                        rs.getString("target_id"),
                        rs.getString("conclusion"),
                        rs.getString("note"),
                        rs.getString("actor"),
                        rs.getTimestamp("created_at").toInstant(),
                        rs.getTimestamp("revoked_at") == null
                                ? null
                                : rs.getTimestamp("revoked_at").toInstant()))
                .optional();
    }

    /** 撤销一条生效标记；已撤销或不存在返回 {@code false}。 */
    public boolean revoke(long id, String actor, String reason, Instant at) {
        int rows = jdbc.sql(
                        """
                        UPDATE manual_review
                        SET revoked_at = :at, revoked_by = :actor, revoke_reason = :reason
                        WHERE id = :id AND revoked_at IS NULL
                        """)
                .param("at", Timestamp.from(at))
                .param("actor", actor)
                .param("reason", reason)
                .param("id", id)
                .update();
        return rows > 0;
    }

    /** 台账读模型：比列表投影多带撤销信息，供撤销端点回显。 */
    public record Row(
            long id,
            String targetType,
            String targetId,
            String conclusion,
            String note,
            String actor,
            Instant createdAt,
            Instant revokedAt) {}

    private ConsoleViews.ManualReviewSummary map(ResultSet rs) throws SQLException {
        return new ConsoleViews.ManualReviewSummary(
                rs.getString("id"),
                rs.getString("target_type"),
                rs.getString("target_id"),
                rs.getString("conclusion"),
                rs.getString("note"),
                rs.getString("actor"),
                rs.getTimestamp("created_at").toInstant());
    }
}
