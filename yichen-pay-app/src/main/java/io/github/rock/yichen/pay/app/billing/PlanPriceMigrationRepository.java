package io.github.rock.yichen.pay.app.billing;

import java.time.Instant;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 价目迁移台账的持久化（ADR 0047）：批次表 + 逐订阅 item 表，只增不改。
 * <p>
 * 属于运营数据，不进 {@code core} 端口；与 {@code audit_log}、{@code channel_statement} 同口径。
 */
@Repository
public class PlanPriceMigrationRepository {

    private final JdbcClient jdbc;

    public PlanPriceMigrationRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** 批次视图：带来源与目标价目的版本号，供控制台按套餐展示迁移历史。 */
    public record MigrationBatch(
            String id,
            String planId,
            String fromPriceId,
            String toPriceId,
            int fromVersion,
            int toVersion,
            String merchantId,
            int migratedCount,
            int skippedCount,
            Instant createdAt) {}

    /** 某套餐的迁移批次，按创建时间倒序。 */
    public List<MigrationBatch> listByPlan(String planId, int limit) {
        return jdbc.sql(
                        """
                        SELECT m.id, m.plan_id, m.from_price_id, m.to_price_id,
                               fp.version_no AS from_version, tp.version_no AS to_version,
                               m.merchant_id, m.migrated_count, m.skipped_count, m.created_at
                        FROM plan_price_migration m
                        JOIN plan_price fp ON fp.id = m.from_price_id
                        JOIN plan_price tp ON tp.id = m.to_price_id
                        WHERE m.plan_id = :planId
                        ORDER BY m.created_at DESC, m.id DESC
                        LIMIT :limit
                        """)
                .param("planId", planId)
                .param("limit", limit)
                .query((rs, rowNum) -> new MigrationBatch(
                        rs.getString("id"),
                        rs.getString("plan_id"),
                        rs.getString("from_price_id"),
                        rs.getString("to_price_id"),
                        rs.getInt("from_version"),
                        rs.getInt("to_version"),
                        rs.getString("merchant_id"),
                        rs.getInt("migrated_count"),
                        rs.getInt("skipped_count"),
                        rs.getTimestamp("created_at").toInstant()))
                .list();
    }

    /** 写一条迁移批次。 */
    public void insertBatch(
            String id,
            String planId,
            String fromPriceId,
            String toPriceId,
            String merchantId,
            int migratedCount,
            int skippedCount,
            Instant now) {
        jdbc.sql(
                        """
                        INSERT INTO plan_price_migration (
                            id, plan_id, from_price_id, to_price_id, merchant_id,
                            migrated_count, skipped_count, created_at)
                        VALUES (
                            :id, :planId, :fromPriceId, :toPriceId, :merchantId,
                            :migratedCount, :skippedCount, :createdAt)
                        """)
                .param("id", id)
                .param("planId", planId)
                .param("fromPriceId", fromPriceId)
                .param("toPriceId", toPriceId)
                .param("merchantId", merchantId)
                .param("migratedCount", migratedCount)
                .param("skippedCount", skippedCount)
                .param("createdAt", java.sql.Timestamp.from(now))
                .update();
    }

    /** 记录一条被迁移的订阅及其前后金额。 */
    public void insertItem(
            String id,
            String migrationId,
            String subscriptionId,
            long previousAmountMinor,
            long newAmountMinor,
            Instant now) {
        jdbc.sql(
                        """
                        INSERT INTO plan_price_migration_item (
                            id, migration_id, subscription_id, previous_amount_minor, new_amount_minor, created_at)
                        VALUES (
                            :id, :migrationId, :subscriptionId, :previousAmountMinor, :newAmountMinor, :createdAt)
                        """)
                .param("id", id)
                .param("migrationId", migrationId)
                .param("subscriptionId", subscriptionId)
                .param("previousAmountMinor", previousAmountMinor)
                .param("newAmountMinor", newAmountMinor)
                .param("createdAt", java.sql.Timestamp.from(now))
                .update();
    }
}
