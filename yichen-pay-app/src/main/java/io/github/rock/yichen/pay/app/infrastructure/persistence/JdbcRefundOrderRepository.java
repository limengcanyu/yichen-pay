package io.github.rock.yichen.pay.app.infrastructure.persistence;

import io.github.rock.yichen.pay.app.ManualReviewConclusions;
import io.github.rock.yichen.pay.core.money.Money;
import io.github.rock.yichen.pay.core.payment.OptimisticLockConflictException;
import io.github.rock.yichen.pay.core.payment.RefundOrder;
import io.github.rock.yichen.pay.core.payment.RefundStatus;
import io.github.rock.yichen.pay.core.port.RefundOrderRepository;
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
public class JdbcRefundOrderRepository implements RefundOrderRepository {

    /**
     * 终局结案的单退出卡单重放候选（ADR 0121）：渠道确认无此单、或线下已另行退款时，
     * 每 60 秒再发一次只会白折腾渠道，甚至重复退款。撤销后条件不成立，该单自然回到候选集。
     */
    private static final String NOT_TERMINALLY_REVIEWED = " AND NOT EXISTS (SELECT 1 FROM manual_review mr"
            + " WHERE mr.target_type = 'REFUND' AND mr.target_id = refund_order.id"
            + " AND mr.revoked_at IS NULL AND mr.conclusion IN (:terminal))";

    private final JdbcClient jdbc;

    public JdbcRefundOrderRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<RefundOrder> findById(String id) {
        return jdbc.sql("SELECT * FROM refund_order WHERE id = :id")
                .param("id", id)
                .query((rs, rowNum) -> map(rs))
                .optional();
    }

    @Override
    public Optional<RefundOrder> findByIdForUpdate(String id) {
        return jdbc.sql("SELECT * FROM refund_order WHERE id = :id FOR UPDATE")
                .param("id", id)
                .query((rs, rowNum) -> map(rs))
                .optional();
    }

    @Override
    public Optional<RefundOrder> findByPaymentOrderIdAndIdempotencyKey(String paymentOrderId, String idempotencyKey) {
        return jdbc.sql(
                        """
                        SELECT * FROM refund_order
                        WHERE payment_order_id = :paymentOrderId AND idempotency_key = :idempotencyKey
                        """)
                .param("paymentOrderId", paymentOrderId)
                .param("idempotencyKey", idempotencyKey)
                .query((rs, rowNum) -> map(rs))
                .optional();
    }

    @Override
    public boolean insert(RefundOrder order) {
        int rows = jdbc.sql(
                        """
                        INSERT INTO refund_order (
                            id, payment_order_id, idempotency_key, amount_minor, currency,
                            status, channel_refund_no, failure_reason, created_at, updated_at)
                        VALUES (
                            :id, :paymentOrderId, :idempotencyKey, :amountMinor, :currency,
                            :status, :channelRefundNo, :failureReason, :createdAt, :updatedAt)
                        ON CONFLICT (payment_order_id, idempotency_key) DO NOTHING
                        """)
                .param("id", order.id())
                .param("paymentOrderId", order.paymentOrderId())
                .param("idempotencyKey", order.idempotencyKey())
                .param("amountMinor", order.amount().minorUnits())
                .param("currency", order.amount().currency().getCurrencyCode())
                .param("status", order.status().name())
                .param("channelRefundNo", order.channelRefundNo())
                .param("failureReason", order.failureReason())
                .param("createdAt", Timestamp.from(order.createdAt()))
                .param("updatedAt", Timestamp.from(order.updatedAt()))
                .update();
        return rows > 0;
    }

    @Override
    public void update(RefundOrder order) {
        int rows = jdbc.sql(
                        """
                        UPDATE refund_order
                        SET status = :status,
                            channel_refund_no = :channelRefundNo,
                            failure_reason = :failureReason,
                            updated_at = :updatedAt,
                            version = version + 1
                        WHERE id = :id AND version = :version
                        """)
                .param("id", order.id())
                .param("status", order.status().name())
                .param("channelRefundNo", order.channelRefundNo())
                .param("failureReason", order.failureReason())
                .param("updatedAt", Timestamp.from(order.updatedAt()))
                .param("version", order.version())
                .update();
        if (rows == 0) {
            throw new OptimisticLockConflictException("退款单并发冲突，请重试: " + order.id());
        }
    }

    @Override
    public List<RefundOrder> findStaleProcessing(Instant updatedBefore, int limit) {
        return jdbc.sql(
                        """
                        SELECT * FROM refund_order
                        WHERE status = 'PROCESSING' AND updated_at < :before
                        """
                                + NOT_TERMINALLY_REVIEWED
                                + """
                          ORDER BY updated_at
                          LIMIT :limit
                          """)
                .param("before", Timestamp.from(updatedBefore))
                .param("terminal", ManualReviewConclusions.TERMINAL)
                .param("limit", limit)
                .query((rs, rowNum) -> map(rs))
                .list();
    }

    /** 指定状态的退款单数量，供积压指标使用。 */
    public long countByStatus(RefundStatus status) {
        Long count = jdbc.sql("SELECT COUNT(*) FROM refund_order WHERE status = :status")
                .param("status", status.name())
                .query(Long.class)
                .single();
        return count == null ? 0 : count;
    }

    /** 指定状态里还没有人工结案标记的数量（ADR 0119）；退款单沿 payment_order 反查归属。 */
    public long countUnreviewedByStatus(RefundStatus status) {
        Long count = jdbc.sql(
                        """
                        SELECT COUNT(*) FROM refund_order ro
                        WHERE ro.status = :status
                          AND NOT EXISTS (SELECT 1 FROM manual_review mr
                                          WHERE mr.target_type = 'REFUND' AND mr.target_id = ro.id
                                            AND mr.revoked_at IS NULL)
                        """)
                .param("status", status.name())
                .query(Long.class)
                .single();
        return count == null ? 0 : count;
    }

    /** 指定状态里还没有人工结案标记的最早创建时间；无记录时为空。 */
    public Optional<Instant> oldestUnreviewedCreatedAtByStatus(RefundStatus status) {
        List<Timestamp> rows = jdbc.sql(
                        """
                        SELECT MIN(ro.created_at) FROM refund_order ro
                        WHERE ro.status = :status
                          AND NOT EXISTS (SELECT 1 FROM manual_review mr
                                          WHERE mr.target_type = 'REFUND' AND mr.target_id = ro.id
                                            AND mr.revoked_at IS NULL)
                        """)
                .param("status", status.name())
                .query((rs, rowNum) -> rs.getTimestamp(1))
                .list();
        return rows.isEmpty()
                ? Optional.empty()
                : Optional.ofNullable(rows.get(0)).map(Timestamp::toInstant);
    }

    /** 指定状态中最早创建的时间；无记录时为空。 */
    public Optional<Instant> oldestCreatedAtByStatus(RefundStatus status) {
        List<Timestamp> rows = jdbc.sql("SELECT MIN(created_at) FROM refund_order WHERE status = :status")
                .param("status", status.name())
                .query((rs, rowNum) -> rs.getTimestamp(1))
                .list();
        return rows.isEmpty()
                ? Optional.empty()
                : Optional.ofNullable(rows.get(0)).map(Timestamp::toInstant);
    }

    private RefundOrder map(ResultSet rs) throws SQLException {
        Currency currency = Currency.getInstance(rs.getString("currency"));
        return RefundOrder.restore(
                rs.getString("id"),
                rs.getString("payment_order_id"),
                rs.getString("idempotency_key"),
                Money.ofMinor(rs.getLong("amount_minor"), currency),
                RefundStatus.valueOf(rs.getString("status")),
                rs.getString("channel_refund_no"),
                rs.getString("failure_reason"),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant(),
                rs.getLong("version"));
    }
}
