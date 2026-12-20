package io.github.rock.yichen.pay.app.infrastructure.persistence;

import io.github.rock.yichen.pay.core.billing.BillingPeriod;
import io.github.rock.yichen.pay.core.billing.Subscription;
import io.github.rock.yichen.pay.core.billing.SubscriptionStatus;
import io.github.rock.yichen.pay.core.money.Money;
import io.github.rock.yichen.pay.core.payment.OptimisticLockConflictException;
import io.github.rock.yichen.pay.core.port.SubscriptionRepository;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Currency;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcSubscriptionRepository implements SubscriptionRepository {

    private final JdbcClient jdbc;

    public JdbcSubscriptionRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<Subscription> findById(String id) {
        return jdbc.sql("SELECT * FROM subscription WHERE id = :id")
                .param("id", id)
                .query((rs, rowNum) -> map(rs))
                .optional();
    }

    @Override
    public List<Subscription> findByCustomerId(String customerId, int limit) {
        return jdbc.sql(
                        """
                        SELECT * FROM subscription
                        WHERE customer_id = :customerId
                        ORDER BY created_at DESC
                        LIMIT :limit
                        """)
                .param("customerId", customerId)
                .param("limit", limit)
                .query((rs, rowNum) -> map(rs))
                .list();
    }

    @Override
    public List<Subscription> findByCustomerId(String customerId, String merchantId, int limit) {
        if (merchantId == null) {
            return findByCustomerId(customerId, limit);
        }
        return jdbc.sql(
                        """
                        SELECT * FROM subscription
                        WHERE customer_id = :customerId AND merchant_id = :merchantId
                        ORDER BY created_at DESC
                        LIMIT :limit
                        """)
                .param("customerId", customerId)
                .param("merchantId", merchantId)
                .param("limit", limit)
                .query((rs, rowNum) -> map(rs))
                .list();
    }

    @Override
    public List<Subscription> findDueForBilling(Instant asOf, int limit) {
        return jdbc.sql(
                        """
                        SELECT * FROM subscription
                        WHERE status = 'ACTIVE' AND current_period_end <= :asOf
                        ORDER BY current_period_end ASC, id ASC
                        LIMIT :limit
                        """)
                .param("asOf", Timestamp.from(asOf))
                .param("limit", limit)
                .query((rs, rowNum) -> map(rs))
                .list();
    }

    @Override
    public List<Subscription> findPastDueBefore(Instant cutoff, int limit) {
        return jdbc.sql(
                        """
                        SELECT * FROM subscription
                        WHERE status = 'PAST_DUE' AND updated_at <= :cutoff
                        ORDER BY updated_at ASC, id ASC
                        LIMIT :limit
                        """)
                .param("cutoff", Timestamp.from(cutoff))
                .param("limit", limit)
                .query((rs, rowNum) -> map(rs))
                .list();
    }

    @Override
    public long countPastDueBefore(Instant cutoff) {
        return jdbc.sql(
                        """
                        SELECT COUNT(*) FROM subscription
                        WHERE status = 'PAST_DUE' AND updated_at <= :cutoff
                        """)
                .param("cutoff", Timestamp.from(cutoff))
                .query(Long.class)
                .single();
    }

    @Override
    public List<Subscription> findTrialExpired(Instant asOf, int limit) {
        return jdbc.sql(
                        """
                        SELECT * FROM subscription
                        WHERE status = 'TRIALING' AND trial_end <= :asOf
                        ORDER BY trial_end ASC, id ASC
                        LIMIT :limit
                        """)
                .param("asOf", Timestamp.from(asOf))
                .param("limit", limit)
                .query((rs, rowNum) -> map(rs))
                .list();
    }

    @Override
    public long countTrialExpired(Instant asOf) {
        return jdbc.sql(
                        """
                        SELECT COUNT(*) FROM subscription
                        WHERE status = 'TRIALING' AND trial_end <= :asOf
                        """)
                .param("asOf", Timestamp.from(asOf))
                .query(Long.class)
                .single();
    }

    @Override
    public Optional<String> findMerchantId(String subscriptionId) {
        return jdbc.sql("SELECT merchant_id FROM subscription WHERE id = :id")
                .param("id", subscriptionId)
                .query(String.class)
                .optional();
    }

    @Override
    public void insert(Subscription subscription, String merchantId, String planPriceId) {
        jdbc.sql(
                        """
                        INSERT INTO subscription (
                            id, customer_id, plan_code, amount_minor, currency, status,
                            current_period_start, current_period_end, trial_end, cancel_at_period_end,
                            created_at, updated_at, version, merchant_id, plan_price_id,
                            period_unit, period_length, period_anchor_day,
                            pending_plan_code, pending_amount_minor, pending_plan_price_id,
                            paused_at)
                        VALUES (
                            :id, :customerId, :planCode, :amountMinor, :currency, :status,
                            :currentPeriodStart, :currentPeriodEnd, :trialEnd, :cancelAtPeriodEnd,
                            :createdAt, :updatedAt, :version, :merchantId, :planPriceId,
                            :periodUnit, :periodLength, :periodAnchorDay,
                            :pendingPlanCode, :pendingAmountMinor, :pendingPlanPriceId,
                            :pausedAt)
                        """)
                .param("merchantId", merchantId)
                .param("planPriceId", planPriceId == null ? subscription.planPriceId() : planPriceId)
                .param("id", subscription.id())
                .param("customerId", subscription.customerId())
                .param("planCode", subscription.planCode())
                .param("amountMinor", subscription.amount().minorUnits())
                .param("currency", subscription.amount().currency().getCurrencyCode())
                .param("status", subscription.status().name())
                .param("currentPeriodStart", Timestamp.from(subscription.currentPeriodStart()))
                .param("currentPeriodEnd", Timestamp.from(subscription.currentPeriodEnd()))
                .param("trialEnd", Timestamp.from(subscription.trialEnd()))
                .param("cancelAtPeriodEnd", subscription.isCancelAtPeriodEnd())
                .param("createdAt", Timestamp.from(subscription.createdAt()))
                .param("updatedAt", Timestamp.from(subscription.updatedAt()))
                .param("version", subscription.version())
                .param(
                        "periodUnit",
                        subscription.billingPeriod() == null
                                ? null
                                : subscription.billingPeriod().unit().name())
                .param(
                        "periodLength",
                        subscription.billingPeriod() == null
                                ? null
                                : subscription.billingPeriod().length())
                .param("periodAnchorDay", subscription.periodAnchorDay())
                .param("pendingPlanCode", subscription.pendingPlanCode())
                .param(
                        "pendingAmountMinor",
                        subscription.pendingAmount() == null
                                ? null
                                : subscription.pendingAmount().minorUnits())
                .param("pendingPlanPriceId", subscription.pendingPlanPriceId())
                .param("pausedAt", subscription.pausedAt() == null ? null : Timestamp.from(subscription.pausedAt()))
                .update();
    }

    @Override
    public void update(Subscription subscription) {
        int rows = jdbc.sql(
                        """
                        UPDATE subscription
                        SET status = :status,
                            current_period_start = :currentPeriodStart,
                            current_period_end = :currentPeriodEnd,
                            cancel_at_period_end = :cancelAtPeriodEnd,
                            plan_code = :planCode,
                            amount_minor = :amountMinor,
                            plan_price_id = :planPriceId,
                            pending_plan_code = :pendingPlanCode,
                            pending_amount_minor = :pendingAmountMinor,
                            pending_plan_price_id = :pendingPlanPriceId,
                            paused_at = :pausedAt,
                            updated_at = :updatedAt,
                            version = :version + 1
                        WHERE id = :id AND version = :version
                        """)
                .param("id", subscription.id())
                .param("status", subscription.status().name())
                .param("planCode", subscription.planCode())
                .param("amountMinor", subscription.amount().minorUnits())
                .param("planPriceId", subscription.planPriceId())
                .param("pendingPlanCode", subscription.pendingPlanCode())
                .param(
                        "pendingAmountMinor",
                        subscription.pendingAmount() == null
                                ? null
                                : subscription.pendingAmount().minorUnits())
                .param("pendingPlanPriceId", subscription.pendingPlanPriceId())
                .param("currentPeriodStart", Timestamp.from(subscription.currentPeriodStart()))
                .param("currentPeriodEnd", Timestamp.from(subscription.currentPeriodEnd()))
                .param("cancelAtPeriodEnd", subscription.isCancelAtPeriodEnd())
                .param("pausedAt", subscription.pausedAt() == null ? null : Timestamp.from(subscription.pausedAt()))
                .param("updatedAt", Timestamp.from(subscription.updatedAt()))
                .param("version", subscription.version())
                .update();
        if (rows == 0) {
            throw new OptimisticLockConflictException("订阅并发冲突，请重试: " + subscription.id());
        }
    }

    @Override
    public List<Subscription> findMigratable(
            String merchantId, String planCode, String fromPriceId, long fromAmountMinor, int limit) {
        return jdbc.sql(
                        """
                        SELECT * FROM subscription
                        WHERE merchant_id = :merchantId
                          AND plan_code = :planCode
                          AND status IN ('TRIALING', 'ACTIVE')
                          AND (plan_price_id = :fromPriceId
                               OR (plan_price_id IS NULL AND amount_minor = :fromAmountMinor))
                        ORDER BY created_at ASC, id ASC
                        LIMIT :limit
                        """)
                .param("merchantId", merchantId)
                .param("planCode", planCode)
                .param("fromPriceId", fromPriceId)
                .param("fromAmountMinor", fromAmountMinor)
                .param("limit", limit)
                .query((rs, rowNum) -> map(rs))
                .list();
    }

    @Override
    public long countMigratable(String merchantId, String planCode, String fromPriceId, long fromAmountMinor) {
        return jdbc.sql(
                        """
                        SELECT COUNT(*) FROM subscription
                        WHERE merchant_id = :merchantId
                          AND plan_code = :planCode
                          AND status IN ('TRIALING', 'ACTIVE')
                          AND (plan_price_id = :fromPriceId
                               OR (plan_price_id IS NULL AND amount_minor = :fromAmountMinor))
                        """)
                .param("merchantId", merchantId)
                .param("planCode", planCode)
                .param("fromPriceId", fromPriceId)
                .param("fromAmountMinor", fromAmountMinor)
                .query(Long.class)
                .single();
    }

    @Override
    public void updatePrice(Subscription subscription, String planPriceId) {
        int rows = jdbc.sql(
                        """
                        UPDATE subscription
                        SET amount_minor = :amountMinor,
                            plan_price_id = :planPriceId,
                            version = :version + 1
                        WHERE id = :id AND version = :version
                        """)
                .param("id", subscription.id())
                .param("amountMinor", subscription.amount().minorUnits())
                .param("planPriceId", planPriceId)
                .param("version", subscription.version())
                .update();
        if (rows == 0) {
            throw new OptimisticLockConflictException("订阅并发冲突，请重试: " + subscription.id());
        }
    }

    private Subscription map(ResultSet rs) throws SQLException {
        Currency currency = Currency.getInstance(rs.getString("currency"));
        return Subscription.restore(
                rs.getString("id"),
                rs.getString("customer_id"),
                rs.getString("plan_code"),
                Money.ofMinor(rs.getLong("amount_minor"), currency),
                rs.getTimestamp("current_period_start").toInstant(),
                rs.getTimestamp("current_period_end").toInstant(),
                rs.getTimestamp("trial_end").toInstant(),
                rs.getTimestamp("created_at").toInstant(),
                SubscriptionStatus.valueOf(rs.getString("status")),
                rs.getBoolean("cancel_at_period_end"),
                rs.getTimestamp("updated_at").toInstant(),
                rs.getLong("version"),
                BillingPeriod.fromNullable(rs.getString("period_unit"), rs.getObject("period_length", Integer.class))
                        .orElse(null),
                rs.getObject("period_anchor_day", Integer.class),
                rs.getString("plan_price_id"),
                rs.getString("pending_plan_code"),
                rs.getObject("pending_amount_minor", Long.class) == null
                        ? null
                        : Money.ofMinor(rs.getLong("pending_amount_minor"), currency),
                rs.getString("pending_plan_price_id"),
                rs.getTimestamp("paused_at") == null
                        ? null
                        : rs.getTimestamp("paused_at").toInstant());
    }
}
