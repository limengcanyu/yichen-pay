package io.github.rock.yichen.pay.app.infrastructure.persistence;

import io.github.rock.yichen.pay.core.billing.BillingPeriod;
import io.github.rock.yichen.pay.core.billing.Plan;
import io.github.rock.yichen.pay.core.billing.PlanPrice;
import io.github.rock.yichen.pay.core.billing.PlanPriceStatus;
import io.github.rock.yichen.pay.core.billing.PlanStatus;
import io.github.rock.yichen.pay.core.money.Money;
import io.github.rock.yichen.pay.core.payment.OptimisticLockConflictException;
import io.github.rock.yichen.pay.core.port.PlanRepository;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Currency;
import java.util.List;
import java.util.Optional;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcPlanRepository implements PlanRepository {

    /**
     * 列表投影显式列出 plan 与在售价目两边的列，价目列加前缀，
     * 避免 {@code p.currency} 与 {@code pp.currency} 同名互相覆盖。
     */
    private static final String LIST_SQL =
            """
            SELECT p.id, p.merchant_id, p.code, p.name, p.amount_minor, p.currency,
                   p.period_unit, p.period_length, p.trial_days, p.status, p.created_at, p.updated_at, p.version,
                   pp.id AS price_id, pp.plan_id AS price_plan_id, pp.version_no AS price_version_no,
                   pp.amount_minor AS price_amount_minor, pp.currency AS price_currency,
                   pp.effective_from AS price_effective_from, pp.status AS price_status,
                   pp.retired_at AS price_retired_at, pp.created_at AS price_created_at
            FROM plan p
            LEFT JOIN plan_price pp ON pp.plan_id = p.id AND pp.retired_at IS NULL
            """;

    private final JdbcClient jdbc;

    public JdbcPlanRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<Plan> findById(String id) {
        return jdbc.sql("SELECT * FROM plan WHERE id = :id")
                .param("id", id)
                .query((rs, rowNum) -> map(rs))
                .optional();
    }

    @Override
    public Optional<Plan> findByMerchantAndCode(String merchantId, String code) {
        return jdbc.sql("SELECT * FROM plan WHERE merchant_id = :merchantId AND code = :code")
                .param("merchantId", merchantId)
                .param("code", code)
                .query((rs, rowNum) -> map(rs))
                .optional();
    }

    @Override
    public List<OwnedPlan> list(String merchantId, int limit) {
        if (merchantId == null) {
            return jdbc.sql(LIST_SQL + "ORDER BY p.created_at DESC, p.id ASC LIMIT :limit")
                    .param("limit", limit)
                    .query((rs, rowNum) -> owned(rs))
                    .list();
        }
        return jdbc.sql(LIST_SQL
                        + "WHERE p.merchant_id = :merchantId ORDER BY p.created_at DESC, p.id ASC LIMIT :limit")
                .param("merchantId", merchantId)
                .param("limit", limit)
                .query((rs, rowNum) -> owned(rs))
                .list();
    }

    @Override
    public boolean insert(Plan plan, String merchantId) {
        try {
            jdbc.sql(
                            """
                            INSERT INTO plan (
                                id, merchant_id, code, name, amount_minor, currency,
                                period_unit, period_length, trial_days, status, created_at, updated_at, version)
                            VALUES (
                                :id, :merchantId, :code, :name, :amountMinor, :currency,
                                :periodUnit, :periodLength, :trialDays, :status, :createdAt, :updatedAt, :version)
                            """)
                    .param("id", plan.id())
                    .param("merchantId", merchantId)
                    .param("code", plan.code())
                    .param("name", plan.name())
                    .param("amountMinor", plan.amount().minorUnits())
                    .param("currency", plan.amount().currency().getCurrencyCode())
                    .param("periodUnit", plan.period().unit().name())
                    .param("periodLength", plan.period().length())
                    .param("trialDays", plan.trialDays())
                    .param("status", plan.status().name())
                    .param("createdAt", Timestamp.from(plan.createdAt()))
                    .param("updatedAt", Timestamp.from(plan.updatedAt()))
                    .param("version", plan.version())
                    .update();
            return true;
        } catch (DuplicateKeyException ex) {
            return false;
        }
    }

    @Override
    public void update(Plan plan) {
        int rows = jdbc.sql(
                        """
                        UPDATE plan
                        SET status = :status,
                            amount_minor = :amountMinor,
                            currency = :currency,
                            updated_at = :updatedAt,
                            version = :version + 1
                        WHERE id = :id AND version = :version
                        """)
                .param("id", plan.id())
                .param("status", plan.status().name())
                .param("amountMinor", plan.amount().minorUnits())
                .param("currency", plan.amount().currency().getCurrencyCode())
                .param("updatedAt", Timestamp.from(plan.updatedAt()))
                .param("version", plan.version())
                .update();
        if (rows == 0) {
            throw new OptimisticLockConflictException("套餐并发冲突，请重试: " + plan.id());
        }
    }

    @Override
    public Optional<String> findMerchantId(String planId) {
        return jdbc.sql("SELECT merchant_id FROM plan WHERE id = :id")
                .param("id", planId)
                .query(String.class)
                .optional();
    }

    @Override
    public Optional<PlanPrice> findActivePrice(String planId) {
        return jdbc.sql("SELECT * FROM plan_price WHERE plan_id = :planId AND retired_at IS NULL")
                .param("planId", planId)
                .query((rs, rowNum) -> mapPrice(rs))
                .optional();
    }

    @Override
    public List<PlanPrice> listPrices(String planId, int limit) {
        return jdbc.sql(
                        """
                        SELECT * FROM plan_price
                        WHERE plan_id = :planId
                        ORDER BY version_no DESC
                        LIMIT :limit
                        """)
                .param("planId", planId)
                .param("limit", limit)
                .query((rs, rowNum) -> mapPrice(rs))
                .list();
    }

    @Override
    public void insertPrice(PlanPrice price) {
        try {
            jdbc.sql(
                            """
                            INSERT INTO plan_price (
                                id, plan_id, version_no, amount_minor, currency,
                                effective_from, status, retired_at, created_at)
                            VALUES (
                                :id, :planId, :versionNo, :amountMinor, :currency,
                                :effectiveFrom, :status, :retiredAt, :createdAt)
                            """)
                    .param("id", price.id())
                    .param("planId", price.planId())
                    .param("versionNo", price.versionNo())
                    .param("amountMinor", price.amount().minorUnits())
                    .param("currency", price.amount().currency().getCurrencyCode())
                    .param("effectiveFrom", Timestamp.from(price.effectiveFrom()))
                    .param("status", price.status().name())
                    .param("retiredAt", price.retiredAt() == null ? null : Timestamp.from(price.retiredAt()))
                    .param("createdAt", Timestamp.from(price.createdAt()))
                    .update();
        } catch (DuplicateKeyException ex) {
            throw new OptimisticLockConflictException("价目版本并发冲突，请重试: " + price.planId());
        }
    }

    @Override
    public void retirePrice(String priceId, Instant retiredAt) {
        int rows = jdbc.sql(
                        """
                        UPDATE plan_price
                        SET status = 'RETIRED',
                            retired_at = :retiredAt
                        WHERE id = :id AND retired_at IS NULL
                        """)
                .param("id", priceId)
                .param("retiredAt", Timestamp.from(retiredAt))
                .update();
        if (rows == 0) {
            throw new OptimisticLockConflictException("价目已被并发退役，请重试: " + priceId);
        }
    }

    @Override
    public int nextPriceVersion(String planId) {
        Integer max = jdbc.sql("SELECT COALESCE(MAX(version_no), 0) FROM plan_price WHERE plan_id = :planId")
                .param("planId", planId)
                .query(Integer.class)
                .single();
        return (max == null ? 0 : max) + 1;
    }

    private OwnedPlan owned(ResultSet rs) throws SQLException {
        return new OwnedPlan(map(rs), rs.getString("merchant_id"), mapPriceOrNull(rs, "price_"));
    }

    private Plan map(ResultSet rs) throws SQLException {
        Currency currency = Currency.getInstance(rs.getString("currency"));
        Instant createdAt = rs.getTimestamp("created_at").toInstant();
        return Plan.restore(
                rs.getString("id"),
                rs.getString("code"),
                rs.getString("name"),
                Money.ofMinor(rs.getLong("amount_minor"), currency),
                BillingPeriod.of(rs.getString("period_unit"), rs.getInt("period_length")),
                rs.getInt("trial_days"),
                PlanStatus.valueOf(rs.getString("status")),
                createdAt,
                rs.getTimestamp("updated_at").toInstant(),
                rs.getLong("version"));
    }

    private PlanPrice mapPrice(ResultSet rs) throws SQLException {
        return mapPriceOrNull(rs, "");
    }

    /** 按前缀读取价目列；{@code id} 为空（LEFT JOIN 未命中）时返回 null。 */
    private PlanPrice mapPriceOrNull(ResultSet rs, String prefix) throws SQLException {
        String id = rs.getString(prefix + "id");
        if (id == null) {
            return null;
        }
        Timestamp retiredAt = rs.getTimestamp(prefix + "retired_at");
        return PlanPrice.restore(
                id,
                rs.getString(prefix + "plan_id"),
                rs.getInt(prefix + "version_no"),
                Money.ofMinor(
                        rs.getLong(prefix + "amount_minor"), Currency.getInstance(rs.getString(prefix + "currency"))),
                rs.getTimestamp(prefix + "effective_from").toInstant(),
                PlanPriceStatus.valueOf(rs.getString(prefix + "status")),
                retiredAt == null ? null : retiredAt.toInstant(),
                rs.getTimestamp(prefix + "created_at").toInstant());
    }
}
