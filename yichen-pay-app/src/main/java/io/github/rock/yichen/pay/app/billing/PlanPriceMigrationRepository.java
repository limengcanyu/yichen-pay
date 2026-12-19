package io.github.rock.yichen.pay.app.billing;

import java.time.Instant;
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
