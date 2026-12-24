package io.github.rock.yichen.pay.app.infrastructure.persistence;

import io.github.rock.yichen.pay.app.ManualReviewConclusions;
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

    /**
     * 终局结案的单退出自动重放候选（ADR 0121）：{@code CHANNEL_ABSENT} / {@code MANUAL_SETTLED}
     * 都意味着人已判定这张单不该再由系统自动碰。撤销写 {@code revoked_at} 后条件不成立，
     * 该单自然回到候选集，不需要补偿任务。
     *
     * <p>拼接用普通字符串：文本块会吃掉行尾空白，{@code AND } 与下一段会粘在一起（M78 踩过）。</p>
     */
    private static final String NOT_TERMINALLY_REVIEWED = " AND NOT EXISTS (SELECT 1 FROM manual_review mr"
            + " WHERE mr.target_type = 'PAYMENT' AND mr.target_id = payment_order.id"
            + " AND mr.revoked_at IS NULL AND mr.conclusion IN (:terminal))";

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
    public Optional<PaymentOrder> findByIdForUpdate(String id) {
        // 锁的是「这笔钱属于哪张单」这一行；判断「记没记过」与记账动作都在持锁期内完成（ADR 0127）
        return jdbc.sql("SELECT * FROM payment_order WHERE id = :id FOR UPDATE")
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
                        """
                                + NOT_TERMINALLY_REVIEWED
                                + """
                          ORDER BY updated_at
                          LIMIT :limit
                          """)
                .param("after", Timestamp.from(updatedAtOrAfter))
                .param("before", Timestamp.from(updatedAtOrBefore))
                .param("terminal", ManualReviewConclusions.TERMINAL)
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
                        """
                                + NOT_TERMINALLY_REVIEWED
                                + """
                          ORDER BY updated_at
                          LIMIT :limit
                          """)
                .param("before", Timestamp.from(updatedAtBefore))
                .param("terminal", ManualReviewConclusions.TERMINAL)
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
                        """
                                + NOT_TERMINALLY_REVIEWED
                                + """
                          ORDER BY updated_at
                          LIMIT :limit
                          """)
                .param("before", Timestamp.from(updatedAtOrBefore))
                .param("after", Timestamp.from(updatedAtOrAfter))
                .param("terminal", ManualReviewConclusions.TERMINAL)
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
