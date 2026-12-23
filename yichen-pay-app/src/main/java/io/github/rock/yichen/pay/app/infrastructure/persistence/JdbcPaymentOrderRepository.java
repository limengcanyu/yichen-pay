package io.github.rock.yichen.pay.app.infrastructure.persistence;

import io.github.rock.yichen.pay.core.money.Money;
import io.github.rock.yichen.pay.core.payment.OptimisticLockConflictException;
import io.github.rock.yichen.pay.core.payment.PaymentOrder;
import io.github.rock.yichen.pay.core.payment.PaymentStatus;
import io.github.rock.yichen.pay.core.port.PaymentOrderRepository;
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
public class JdbcPaymentOrderRepository implements PaymentOrderRepository {

    private final JdbcClient jdbc;

    public JdbcPaymentOrderRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<PaymentOrder> findById(String id) {
        return jdbc.sql("SELECT * FROM payment_order WHERE id = :id")
                .param("id", id)
                .query((rs, rowNum) -> map(rs))
                .optional();
    }

    @Override
    public Optional<String> findMerchantId(String paymentOrderId) {
        return jdbc.sql("SELECT merchant_id FROM payment_order WHERE id = :id")
                .param("id", paymentOrderId)
                .query(String.class)
                .optional();
    }

    @Override
    public Optional<PaymentOrder> findByMerchantOrderNoAndIdempotencyKey(
            String merchantId, String merchantOrderNo, String idempotencyKey) {
        return jdbc.sql(
                        """
                        SELECT * FROM payment_order
                        WHERE merchant_id = :merchantId
                          AND merchant_order_no = :merchantOrderNo
                          AND idempotency_key = :idempotencyKey
                        """)
                .param("merchantId", merchantId)
                .param("merchantOrderNo", merchantOrderNo)
                .param("idempotencyKey", idempotencyKey)
                .query((rs, rowNum) -> map(rs))
                .optional();
    }

    @Override
    public boolean insert(PaymentOrder order, String merchantId, String invoiceId, String paymentMethodId) {
        int rows = jdbc.sql(
                        """
                        INSERT INTO payment_order (
                            id, merchant_id, merchant_order_no, idempotency_key, amount_minor, currency,
                            status, provider, channel_trade_no, refunded_minor, failure_reason,
                            created_at, updated_at, invoice_id, payment_method_id)
                        VALUES (
                            :id, :merchantId, :merchantOrderNo, :idempotencyKey, :amountMinor, :currency,
                            :status, :provider, :channelTradeNo, :refundedMinor, :failureReason,
                            :createdAt, :updatedAt, :invoiceId, :paymentMethodId)
                        ON CONFLICT (merchant_id, merchant_order_no, idempotency_key) DO NOTHING
                        """)
                .param("invoiceId", invoiceId)
                .param("paymentMethodId", paymentMethodId)
                .param("id", order.id())
                .param("merchantId", merchantId)
                .param("merchantOrderNo", order.merchantOrderNo())
                .param("idempotencyKey", order.idempotencyKey())
                .param("amountMinor", order.amount().minorUnits())
                .param("currency", order.amount().currency().getCurrencyCode())
                .param("status", order.status().name())
                .param("provider", order.provider())
                .param("channelTradeNo", order.channelTradeNo())
                .param("refundedMinor", order.refundedAmount().minorUnits())
                .param("failureReason", order.failureReason())
                .param("createdAt", Timestamp.from(order.createdAt()))
                .param("updatedAt", Timestamp.from(order.updatedAt()))
                .update();
        return rows > 0;
    }

    @Override
    public Optional<PaymentOrder> findActiveByInvoiceId(String invoiceId) {
        return jdbc.sql(
                        """
                        SELECT * FROM payment_order
                        WHERE invoice_id = :invoiceId AND status IN ('CREATED', 'PAYING')
                        ORDER BY created_at DESC
                        LIMIT 1
                        """)
                .param("invoiceId", invoiceId)
                .query((rs, rowNum) -> map(rs))
                .optional();
    }

    @Override
    public Optional<String> findPaymentMethodId(String paymentOrderId) {
        return jdbc.sql("SELECT payment_method_id FROM payment_order WHERE id = :id")
                .param("id", paymentOrderId)
                .query(String.class)
                .optional();
    }

    @Override
    public List<PaymentOrder> findUnknownCharges(Instant updatedAtOrAfter, Instant updatedAtOrBefore, int limit) {
        return jdbc.sql(
                        """
                        SELECT * FROM payment_order
                        WHERE invoice_id IS NOT NULL
                          AND status = 'PAYING'
                          AND updated_at >= :after
                          AND updated_at <= :before
                        ORDER BY updated_at
                        LIMIT :limit
                        """)
                .param("after", Timestamp.from(updatedAtOrAfter))
                .param("before", Timestamp.from(updatedAtOrBefore))
                .param("limit", limit)
                .query((rs, rowNum) -> map(rs))
                .list();
    }

    @Override
    public List<PaymentOrder> findParkedUnknownCharges(Instant updatedAtBefore, int limit) {
        return jdbc.sql(
                        """
                        SELECT * FROM payment_order
                        WHERE invoice_id IS NOT NULL
                          AND status = 'PAYING'
                          AND updated_at <= :before
                        ORDER BY updated_at
                        LIMIT :limit
                        """)
                .param("before", Timestamp.from(updatedAtBefore))
                .param("limit", limit)
                .query((rs, rowNum) -> map(rs))
                .list();
    }

    @Override
    public long countUnknownChargesBefore(Instant updatedAtBefore) {
        return jdbc.sql(
                        """
                        SELECT COUNT(*) FROM payment_order
                        WHERE invoice_id IS NOT NULL AND status = 'PAYING' AND updated_at <= :before
                        """)
                .param("before", Timestamp.from(updatedAtBefore))
                .query(Long.class)
                .single();
    }

    @Override
    public List<PaymentOrder> findRecoverablePayments(Instant updatedAtOrBefore, Instant updatedAtOrAfter, int limit) {
        return jdbc.sql(
                        """
                        SELECT * FROM payment_order
                        WHERE invoice_id IS NULL
                          AND status = 'PAYING'
                          AND provider IS NOT NULL
                          AND updated_at <= :before
                          AND updated_at > :after
                        ORDER BY updated_at
                        LIMIT :limit
                        """)
                .param("before", Timestamp.from(updatedAtOrBefore))
                .param("after", Timestamp.from(updatedAtOrAfter))
                .param("limit", limit)
                .query((rs, rowNum) -> map(rs))
                .list();
    }

    @Override
    public long countRecoverableParked(Instant updatedAtBefore) {
        return jdbc.sql(
                        """
                        SELECT COUNT(*) FROM payment_order
                        WHERE invoice_id IS NULL
                          AND status = 'PAYING'
                          AND provider IS NOT NULL
                          AND updated_at <= :before
                        """)
                .param("before", Timestamp.from(updatedAtBefore))
                .query(Long.class)
                .single();
    }

    @Override
    public long countUnreviewedRecoverableParked(Instant updatedAtBefore) {
        return jdbc.sql(
                        """
                        SELECT COUNT(*) FROM payment_order po
                        WHERE po.invoice_id IS NULL
                          AND po.status = 'PAYING'
                          AND po.provider IS NOT NULL
                          AND po.updated_at <= :before
                          AND NOT EXISTS (SELECT 1 FROM manual_review mr
                                          WHERE mr.target_type = 'PAYMENT' AND mr.target_id = po.id
                                            AND mr.revoked_at IS NULL)
                        """)
                .param("before", Timestamp.from(updatedAtBefore))
                .query(Long.class)
                .single();
    }

    @Override
    public long countUnreviewedUnknownChargesBefore(Instant updatedAtBefore) {
        return jdbc.sql(
                        """
                        SELECT COUNT(*) FROM payment_order po
                        WHERE po.invoice_id IS NOT NULL
                          AND po.status = 'PAYING'
                          AND po.updated_at <= :before
                          AND NOT EXISTS (SELECT 1 FROM manual_review mr
                                          WHERE mr.target_type = 'PAYMENT' AND mr.target_id = po.id
                                            AND mr.revoked_at IS NULL)
                        """)
                .param("before", Timestamp.from(updatedAtBefore))
                .query(Long.class)
                .single();
    }

    @Override
    public Optional<String> findInvoiceId(String paymentOrderId) {
        return jdbc.sql("SELECT invoice_id FROM payment_order WHERE id = :id")
                .param("id", paymentOrderId)
                .query(String.class)
                .optional();
    }

    @Override
    public Optional<PaymentOrderRepository.ChargeFailureStats> chargeFailureStats(String invoiceId) {
        return jdbc.sql(
                        """
                        SELECT COUNT(*) AS attempts, MAX(updated_at) AS last_failed_at
                        FROM payment_order
                        WHERE invoice_id = :invoiceId AND status = 'FAILED'
                        """)
                .param("invoiceId", invoiceId)
                .query((rs, rowNum) -> {
                    int attempts = rs.getInt("attempts");
                    Timestamp lastFailedAt = rs.getTimestamp("last_failed_at");
                    return new PaymentOrderRepository.ChargeFailureStats(
                            attempts, lastFailedAt == null ? null : lastFailedAt.toInstant());
                })
                .optional()
                .filter(stats -> stats.failedAttempts() > 0);
    }

    @Override
    public boolean deleteCreated(String id) {
        int rows = jdbc.sql("DELETE FROM payment_order WHERE id = :id AND status = 'CREATED'")
                .param("id", id)
                .update();
        return rows > 0;
    }

    @Override
    public void update(PaymentOrder order) {
        int rows = jdbc.sql(
                        """
                        UPDATE payment_order
                        SET status = :status,
                            provider = :provider,
                            channel_trade_no = :channelTradeNo,
                            refunded_minor = :refundedMinor,
                            failure_reason = :failureReason,
                            updated_at = :updatedAt,
                            version = version + 1
                        WHERE id = :id AND version = :version
                        """)
                .param("id", order.id())
                .param("status", order.status().name())
                .param("provider", order.provider())
                .param("channelTradeNo", order.channelTradeNo())
                .param("refundedMinor", order.refundedAmount().minorUnits())
                .param("failureReason", order.failureReason())
                .param("updatedAt", Timestamp.from(order.updatedAt()))
                .param("version", order.version())
                .update();
        if (rows == 0) {
            throw new OptimisticLockConflictException("支付单并发冲突，请重试: " + order.id());
        }
    }

    private PaymentOrder map(ResultSet rs) throws SQLException {
        Currency currency = Currency.getInstance(rs.getString("currency"));
        return PaymentOrder.restore(
                rs.getString("id"),
                rs.getString("merchant_order_no"),
                rs.getString("idempotency_key"),
                Money.ofMinor(rs.getLong("amount_minor"), currency),
                PaymentStatus.valueOf(rs.getString("status")),
                rs.getString("provider"),
                rs.getString("channel_trade_no"),
                Money.ofMinor(rs.getLong("refunded_minor"), currency),
                rs.getString("failure_reason"),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant(),
                rs.getLong("version"));
    }
}
