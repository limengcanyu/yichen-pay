package io.github.rock.yichen.pay.app.infrastructure.persistence;

import io.github.rock.yichen.pay.core.billing.Invoice;
import io.github.rock.yichen.pay.core.billing.InvoiceKind;
import io.github.rock.yichen.pay.core.billing.InvoiceStatus;
import io.github.rock.yichen.pay.core.money.Money;
import io.github.rock.yichen.pay.core.payment.OptimisticLockConflictException;
import io.github.rock.yichen.pay.core.port.InvoiceRepository;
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
public class JdbcInvoiceRepository implements InvoiceRepository {

    private final JdbcClient jdbc;

    public JdbcInvoiceRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<Invoice> findById(String id) {
        return jdbc.sql("SELECT * FROM invoice WHERE id = :id")
                .param("id", id)
                .query((rs, rowNum) -> map(rs))
                .optional();
    }

    @Override
    public List<Invoice> findBySubscriptionId(String subscriptionId, int limit) {
        return jdbc.sql(
                        """
                        SELECT * FROM invoice
                        WHERE subscription_id = :subscriptionId
                        ORDER BY period_start DESC
                        LIMIT :limit
                        """)
                .param("subscriptionId", subscriptionId)
                .param("limit", limit)
                .query((rs, rowNum) -> map(rs))
                .list();
    }

    @Override
    public List<Invoice> findBySubscriptionId(String subscriptionId, InvoiceKind kind, int limit) {
        return jdbc.sql(
                        """
                        SELECT * FROM invoice
                        WHERE subscription_id = :subscriptionId
                          AND (CAST(:kind AS VARCHAR) IS NULL OR invoice_kind = CAST(:kind AS VARCHAR))
                        ORDER BY period_start DESC
                        LIMIT :limit
                        """)
                .param("subscriptionId", subscriptionId)
                .param("kind", kind == null ? null : kind.name())
                .param("limit", limit)
                .query((rs, rowNum) -> map(rs))
                .list();
    }

    @Override
    public Optional<Invoice> findBySubscriptionIdAndPeriodStart(String subscriptionId, Instant periodStart) {
        return jdbc.sql(
                        """
                        SELECT * FROM invoice
                        WHERE subscription_id = :subscriptionId AND period_start = :periodStart
                        """)
                .param("subscriptionId", subscriptionId)
                .param("periodStart", Timestamp.from(periodStart))
                .query((rs, rowNum) -> map(rs))
                .optional();
    }

    @Override
    public List<Invoice> findOpenDueBefore(Instant asOf, int limit) {
        // 只扫未终止、未暂停订阅的账单：已取消与暂停中都不自动扣款，也不该占满扫描批次（ADR 0039 / 0058）；
        // 不能收窄成 ACTIVE：会掐掉 PAST_DUE 换卡后扣款恢复的路径
        return jdbc.sql(
                        """
                        SELECT i.* FROM invoice i
                        JOIN subscription s ON s.id = i.subscription_id
                        WHERE i.status = 'OPEN' AND i.due_at <= :asOf
                          AND s.status NOT IN ('CANCELED', 'PAUSED')
                        ORDER BY i.due_at ASC, i.id ASC
                        LIMIT :limit
                        """)
                .param("asOf", Timestamp.from(asOf))
                .param("limit", limit)
                .query((rs, rowNum) -> map(rs))
                .list();
    }

    @Override
    public void insert(Invoice invoice) {
        jdbc.sql(
                        """
                        INSERT INTO invoice (
                            id, subscription_id, invoice_kind, amount_minor, currency, status,
                            period_start, period_end, due_at, issued_at, paid_at,
                            payment_order_id, void_reason, created_at, updated_at, version)
                        VALUES (
                            :id, :subscriptionId, :invoiceKind, :amountMinor, :currency, :status,
                            :periodStart, :periodEnd, :dueAt, :issuedAt, :paidAt,
                            :paymentOrderId, :voidReason, :createdAt, :updatedAt, :version)
                        """)
                .param("id", invoice.id())
                .param("subscriptionId", invoice.subscriptionId())
                .param("invoiceKind", invoice.kind().name())
                .param("amountMinor", invoice.amount().minorUnits())
                .param("currency", invoice.amount().currency().getCurrencyCode())
                .param("status", invoice.status().name())
                .param("periodStart", Timestamp.from(invoice.periodStart()))
                .param("periodEnd", Timestamp.from(invoice.periodEnd()))
                .param("dueAt", Timestamp.from(invoice.dueAt()))
                .param("issuedAt", toTimestamp(invoice.issuedAt()))
                .param("paidAt", toTimestamp(invoice.paidAt()))
                .param("paymentOrderId", invoice.paymentOrderId())
                .param("voidReason", invoice.voidReason())
                .param("createdAt", Timestamp.from(invoice.createdAt()))
                .param("updatedAt", Timestamp.from(invoice.updatedAt()))
                .param("version", invoice.version())
                .update();
    }

    @Override
    public void update(Invoice invoice) {
        int rows = jdbc.sql(
                        """
                        UPDATE invoice
                        SET status = :status,
                            issued_at = :issuedAt,
                            paid_at = :paidAt,
                            payment_order_id = :paymentOrderId,
                            void_reason = :voidReason,
                            updated_at = :updatedAt,
                            version = :version + 1
                        WHERE id = :id AND version = :version
                        """)
                .param("id", invoice.id())
                .param("status", invoice.status().name())
                .param("issuedAt", toTimestamp(invoice.issuedAt()))
                .param("paidAt", toTimestamp(invoice.paidAt()))
                .param("paymentOrderId", invoice.paymentOrderId())
                .param("voidReason", invoice.voidReason())
                .param("updatedAt", Timestamp.from(invoice.updatedAt()))
                .param("version", invoice.version())
                .update();
        if (rows == 0) {
            throw new OptimisticLockConflictException("账单并发冲突，请重试: " + invoice.id());
        }
    }

    private Timestamp toTimestamp(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }

    private Invoice map(ResultSet rs) throws SQLException {
        Currency currency = Currency.getInstance(rs.getString("currency"));
        Timestamp issuedAt = rs.getTimestamp("issued_at");
        Timestamp paidAt = rs.getTimestamp("paid_at");
        return Invoice.restore(
                rs.getString("id"),
                rs.getString("subscription_id"),
                InvoiceKind.valueOf(rs.getString("invoice_kind")),
                Money.ofMinor(rs.getLong("amount_minor"), currency),
                rs.getTimestamp("period_start").toInstant(),
                rs.getTimestamp("period_end").toInstant(),
                rs.getTimestamp("due_at").toInstant(),
                rs.getTimestamp("created_at").toInstant(),
                InvoiceStatus.valueOf(rs.getString("status")),
                issuedAt == null ? null : issuedAt.toInstant(),
                paidAt == null ? null : paidAt.toInstant(),
                rs.getString("payment_order_id"),
                rs.getString("void_reason"),
                rs.getTimestamp("updated_at").toInstant(),
                rs.getLong("version"));
    }
}
