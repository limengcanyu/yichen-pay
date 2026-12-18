package io.github.rock.yichen.pay.app.infrastructure.persistence;

import io.github.rock.yichen.pay.core.billing.Plan;
import io.github.rock.yichen.pay.core.billing.PlanStatus;
import io.github.rock.yichen.pay.core.money.Money;
import io.github.rock.yichen.pay.core.payment.OptimisticLockConflictException;
import io.github.rock.yichen.pay.core.port.PlanRepository;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Currency;
import java.util.List;
import java.util.Optional;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcPlanRepository implements PlanRepository {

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
            return jdbc.sql(
                            """
                            SELECT * FROM plan
                            ORDER BY created_at DESC, id ASC
                            LIMIT :limit
                            """)
                    .param("limit", limit)
                    .query((rs, rowNum) -> new OwnedPlan(map(rs), rs.getString("merchant_id")))
                    .list();
        }
        return jdbc.sql(
                        """
                        SELECT * FROM plan
                        WHERE merchant_id = :merchantId
                        ORDER BY created_at DESC, id ASC
                        LIMIT :limit
                        """)
                .param("merchantId", merchantId)
                .param("limit", limit)
                .query((rs, rowNum) -> new OwnedPlan(map(rs), rs.getString("merchant_id")))
                .list();
    }

    @Override
    public boolean insert(Plan plan, String merchantId) {
        try {
            jdbc.sql(
                            """
                            INSERT INTO plan (
                                id, merchant_id, code, name, amount_minor, currency,
                                period_days, trial_days, status, created_at, updated_at, version)
                            VALUES (
                                :id, :merchantId, :code, :name, :amountMinor, :currency,
                                :periodDays, :trialDays, :status, :createdAt, :updatedAt, :version)
                            """)
                    .param("id", plan.id())
                    .param("merchantId", merchantId)
                    .param("code", plan.code())
                    .param("name", plan.name())
                    .param("amountMinor", plan.amount().minorUnits())
                    .param("currency", plan.amount().currency().getCurrencyCode())
                    .param("periodDays", plan.periodDays())
                    .param("trialDays", plan.trialDays())
                    .param("status", plan.status().name())
                    .param("createdAt", java.sql.Timestamp.from(plan.createdAt()))
                    .param("updatedAt", java.sql.Timestamp.from(plan.updatedAt()))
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
                            updated_at = :updatedAt,
                            version = :version + 1
                        WHERE id = :id AND version = :version
                        """)
                .param("id", plan.id())
                .param("status", plan.status().name())
                .param("updatedAt", java.sql.Timestamp.from(plan.updatedAt()))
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

    private Plan map(ResultSet rs) throws SQLException {
        Currency currency = Currency.getInstance(rs.getString("currency"));
        Instant createdAt = rs.getTimestamp("created_at").toInstant();
        return Plan.restore(
                rs.getString("id"),
                rs.getString("code"),
                rs.getString("name"),
                Money.ofMinor(rs.getLong("amount_minor"), currency),
                rs.getInt("period_days"),
                rs.getInt("trial_days"),
                PlanStatus.valueOf(rs.getString("status")),
                createdAt,
                rs.getTimestamp("updated_at").toInstant(),
                rs.getLong("version"));
    }
}
