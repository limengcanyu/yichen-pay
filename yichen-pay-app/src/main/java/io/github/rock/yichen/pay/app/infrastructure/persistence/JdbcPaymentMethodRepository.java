package io.github.rock.yichen.pay.app.infrastructure.persistence;

import io.github.rock.yichen.pay.core.billing.PaymentMethod;
import io.github.rock.yichen.pay.core.billing.PaymentMethodStatus;
import io.github.rock.yichen.pay.core.payment.OptimisticLockConflictException;
import io.github.rock.yichen.pay.core.port.PaymentMethodRepository;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcPaymentMethodRepository implements PaymentMethodRepository {

    private final JdbcClient jdbc;

    public JdbcPaymentMethodRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void insert(PaymentMethod method) {
        jdbc.sql(
                        """
                        INSERT INTO subscription_payment_method (
                            id, subscription_id, provider, token, brand, last4,
                            exp_month, exp_year, status, created_at, updated_at, version)
                        VALUES (
                            :id, :subscriptionId, :provider, :token, :brand, :last4,
                            :expMonth, :expYear, :status, :createdAt, :updatedAt, :version)
                        """)
                .param("id", method.id())
                .param("subscriptionId", method.subscriptionId())
                .param("provider", method.provider())
                .param("token", method.token())
                .param("brand", method.brand())
                .param("last4", method.last4())
                .param("expMonth", method.expMonth())
                .param("expYear", method.expYear())
                .param("status", method.status().name())
                .param("createdAt", Timestamp.from(method.createdAt()))
                .param("updatedAt", Timestamp.from(method.updatedAt()))
                .param("version", method.version())
                .update();
    }

    @Override
    public Optional<PaymentMethod> findById(String id) {
        return jdbc.sql("SELECT * FROM subscription_payment_method WHERE id = :id")
                .param("id", id)
                .query((rs, rowNum) -> map(rs))
                .optional();
    }

    @Override
    public Optional<PaymentMethod> findActiveBySubscriptionId(String subscriptionId) {
        return jdbc.sql(
                        """
                        SELECT * FROM subscription_payment_method
                        WHERE subscription_id = :subscriptionId AND status = 'ACTIVE'
                        """)
                .param("subscriptionId", subscriptionId)
                .query((rs, rowNum) -> map(rs))
                .optional();
    }

    @Override
    public List<PaymentMethod> findBySubscriptionId(String subscriptionId, int limit) {
        return jdbc.sql(
                        """
                        SELECT * FROM subscription_payment_method
                        WHERE subscription_id = :subscriptionId
                        ORDER BY created_at DESC
                        LIMIT :limit
                        """)
                .param("subscriptionId", subscriptionId)
                .param("limit", limit)
                .query((rs, rowNum) -> map(rs))
                .list();
    }

    @Override
    public void update(PaymentMethod method) {
        int rows = jdbc.sql(
                        """
                        UPDATE subscription_payment_method
                        SET status = :status,
                            updated_at = :updatedAt,
                            version = :version + 1
                        WHERE id = :id AND version = :version
                        """)
                .param("id", method.id())
                .param("status", method.status().name())
                .param("updatedAt", Timestamp.from(method.updatedAt()))
                .param("version", method.version())
                .update();
        if (rows == 0) {
            throw new OptimisticLockConflictException("支付方式并发冲突，请重试: " + method.id());
        }
    }

    private PaymentMethod map(ResultSet rs) throws SQLException {
        Integer expMonth = rs.getObject("exp_month", Integer.class);
        Integer expYear = rs.getObject("exp_year", Integer.class);
        return PaymentMethod.restore(
                rs.getString("id"),
                rs.getString("subscription_id"),
                rs.getString("provider"),
                rs.getString("token"),
                rs.getString("brand"),
                rs.getString("last4"),
                expMonth,
                expYear,
                PaymentMethodStatus.valueOf(rs.getString("status")),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant(),
                rs.getLong("version"));
    }
}
