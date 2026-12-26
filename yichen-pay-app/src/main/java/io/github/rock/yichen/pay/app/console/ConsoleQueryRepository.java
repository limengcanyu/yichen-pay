package io.github.rock.yichen.pay.app.console;

import io.github.rock.yichen.pay.app.billing.ChargeStallReason;
import io.github.rock.yichen.pay.app.billing.ChargeStallReasonResolver;
import io.github.rock.yichen.pay.ledger.ChartOfAccounts;
import io.github.rock.yichen.pay.ledger.PaymentPosting;
import io.github.rock.yichen.pay.ledger.SettlementPosting;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 控制台只读查询：显式按商户过滤，平台管理员传入 null 表示不限制。 */
@Repository
public class ConsoleQueryRepository {

    /**
     * 扣款尝试共用列（ADR 0060）：列表与订阅/账单详情的两处尝试链必须用同一份，
     * 否则新增投影字段时漏改其中一处会让 {@code mapChargeAttempt} 直接抛异常（M47-1 踩过）。
     */
    /** 人工结案标记的联表列（ADR 0119）：四个查询共用一份，加字段时不会漏改。 */
    /** 一次批量取凭证的条数上限（ADR 0131）：巡检一行最多几张，50 是同屏展开几行也够用的余量。 */
    public static final int MAX_ENTRY_LOOKUP = 50;

    private static final String REVIEW_COLUMNS =
            """
            , mr.id AS review_id, mr.target_type AS review_target_type, mr.target_id AS review_target_id,
              mr.conclusion AS review_conclusion, mr.note AS review_note, mr.actor AS review_actor,
              mr.created_at AS review_created_at
            """;

    private static final String PAYMENT_REVIEW_JOIN = "\nLEFT JOIN manual_review mr"
            + "\n       ON mr.target_type = 'PAYMENT' AND mr.target_id = po.id AND mr.revoked_at IS NULL";

    private static final String REFUND_REVIEW_JOIN = "\nLEFT JOIN manual_review mr"
            + "\n       ON mr.target_type = 'REFUND' AND mr.target_id = r.id AND mr.revoked_at IS NULL";

    private static final String CHARGE_ATTEMPT_COLUMNS =
            """
            SELECT po.id, po.invoice_id, i.subscription_id, s.status AS subscription_status,
                   i.status AS invoice_status, s.customer_id,
                   COUNT(*) FILTER (WHERE po.status = 'FAILED') OVER (PARTITION BY po.invoice_id) AS failed_attempts,
                   COUNT(*) FILTER (WHERE po.status = 'PAYING') OVER (PARTITION BY po.invoice_id) AS in_flight_attempts,
                   EXISTS (SELECT 1 FROM subscription_payment_method pm
                           WHERE pm.subscription_id = i.subscription_id AND pm.status = 'ACTIVE') AS has_payment_method,
                   ROW_NUMBER() OVER (PARTITION BY po.invoice_id ORDER BY po.created_at, po.id) AS attempt_no,
                   po.amount_minor, po.currency, po.provider, po.status, po.channel_trade_no,
                   po.failure_reason, po.created_at, po.updated_at
            """
                    + REVIEW_COLUMNS;

    private static final String CHARGE_ATTEMPT_FROM =
            """
            FROM payment_order po
            JOIN invoice i ON i.id = po.invoice_id
            JOIN subscription s ON s.id = i.subscription_id
            """
                    + PAYMENT_REVIEW_JOIN;

    /**
     * 退款行共用投影（ADR 0066）：退款列表与支付详情的退款记录必须用同一份，
     * 否则加字段时漏改一处会让 {@code mapRefund} 直接抛异常（同 CHARGE_ATTEMPT_COLUMNS 的教训）。
     */
    private static final String REFUND_COLUMNS =
            """
            SELECT r.id, r.payment_order_id, p.merchant_id, p.merchant_order_no,
                   r.amount_minor, r.currency, r.status, r.channel_refund_no,
                   r.failure_reason, r.created_at, r.updated_at
            """
                    + REVIEW_COLUMNS;

    private static final String REFUND_FROM =
            """
            FROM refund_order r
            JOIN payment_order p ON p.id = r.payment_order_id
            """
                    + REFUND_REVIEW_JOIN;

    /**
     * 月度对账单的组内版本号（ADR 0111）：同商户 + 同月 + 同币种按生成时间升序的第几版、共几版。
     *
     * <p>版本是**派生**信息，不落库：补发只是再插一行，「哪份最新」由 (generated_at, id) 自然表达，
     * 加一列 version 反而要在每次插入时争抢同一个值。相关子查询走
     * {@code idx_settlement_month_statement_period (merchant_id, month, currency, generated_at DESC)}，
     * 每次只在同组内数几行。</p>
     */
    private static final String MONTH_STATEMENT_VERSION_COLUMNS =
            """
            , (SELECT COUNT(*) FROM settlement_month_statement o
                WHERE o.merchant_id = s.merchant_id AND o.month = s.month AND o.currency = s.currency
              ) AS version_count
            , (SELECT COUNT(*) FROM settlement_month_statement o
                WHERE o.merchant_id = s.merchant_id AND o.month = s.month AND o.currency = s.currency
                  AND (o.generated_at, o.id) <= (s.generated_at, s.id)
              ) AS version_no
            """;

    /** 支付详情里退款记录的上限（ADR 0066）：一笔支付理论上可退很多次，详情页不做全量导出。 */
    static final int REFUND_DETAIL_LIMIT = 200;

    private final JdbcClient jdbc;

    private final ChargeStallReasonResolver stallReasonResolver;

    public ConsoleQueryRepository(JdbcClient jdbc, ChargeStallReasonResolver stallReasonResolver) {
        this.jdbc = jdbc;
        this.stallReasonResolver = stallReasonResolver;
    }

    /**
     * 支付列表；{@code fromTs}/{@code toTs} 是已按对账时区换好的区间边界（ADR 0069）。
     *
     * <p>区间与趋势图同一口径：{@code created_at >= fromTs AND created_at < toTs}，左闭右开，
     * 保证「图上那天几笔」点进来正好是几笔。
     */
    public ConsoleViews.PageResponse<ConsoleViews.PaymentRow> listPayments(
            String merchantId,
            String status,
            String merchantOrderNo,
            Instant fromTs,
            Instant toTs,
            int page,
            int size) {
        return listPayments(merchantId, status, merchantOrderNo, fromTs, toTs, null, page, size);
    }

    /**
     * 支付列表，可选只看悬置单（ADR 0113）。
     *
     * <p>{@code stalledBefore} 非空时的筛选条件与 {@code PaymentRecoverJob} 的候选查询逐字一致：
     * 两处任何一个条件不同，界面就会出现「说有 3 单、任务扫到 0 单」——这种不一致比没有界面更糟。</p>
     */
    public ConsoleViews.PageResponse<ConsoleViews.PaymentRow> listPayments(
            String merchantId,
            String status,
            String merchantOrderNo,
            Instant fromTs,
            Instant toTs,
            Instant stalledBefore,
            int page,
            int size) {
        // 列名一律带 po. 前缀：查询联了 manual_review（ADR 0119），created_at / id 会重名
        StringBuilder where = new StringBuilder(" WHERE 1 = 1");
        Map<String, Object> params = new LinkedHashMap<>();
        if (merchantId != null) {
            where.append(" AND po.merchant_id = :merchantId");
            params.put("merchantId", merchantId);
        }
        if (status != null) {
            where.append(" AND po.status = :status");
            params.put("status", status);
        }
        if (merchantOrderNo != null) {
            where.append(" AND po.merchant_order_no = :merchantOrderNo");
            params.put("merchantOrderNo", merchantOrderNo);
        }
        if (fromTs != null) {
            where.append(" AND po.created_at >= :fromTs");
            params.put("fromTs", Timestamp.from(fromTs));
        }
        if (toTs != null) {
            where.append(" AND po.created_at < :toTs");
            params.put("toTs", Timestamp.from(toTs));
        }
        if (stalledBefore != null) {
            appendStalled(where, "po.");
            params.put("stalledBefore", Timestamp.from(stalledBefore));
        }

        // where 里的谓词都带 po. 前缀（REVIEW_COLUMNS 的 join 需要别名），计数也必须给别名
        long total = jdbc.sql("SELECT COUNT(*) FROM payment_order po" + where)
                .params(params)
                .query(Long.class)
                .single();

        params.put("limit", size);
        params.put("offset", (long) page * size);
        List<ConsoleViews.PaymentRow> items = jdbc.sql("SELECT po.*" + REVIEW_COLUMNS + " FROM payment_order po"
                        + PAYMENT_REVIEW_JOIN
                        + where
                        + " ORDER BY po.created_at DESC, po.id DESC LIMIT :limit OFFSET :offset")
                .params(params)
                .query((rs, rowNum) -> mapPayment(rs))
                .list();

        return new ConsoleViews.PageResponse<>(items, total, page, size);
    }

    /** 悬置判定：普通支付、渠道已受理、安静够久（ADR 0112 / 0113，与自动任务候选查询一致）。 */
    /** 没有生效人工结案标记（ADR 0119）；支付单侧要求主表别名为 {@code po}。 */
    private static final String UNREVIEWED_PAYMENT =
            """
             AND NOT EXISTS (SELECT 1 FROM manual_review mr
                             WHERE mr.target_type = 'PAYMENT' AND mr.target_id = po.id AND mr.revoked_at IS NULL)
            """;

    /** 同上，退款单侧要求主表别名为 {@code ro}。 */
    private static final String UNREVIEWED_REFUND =
            """
             AND NOT EXISTS (SELECT 1 FROM manual_review mr
                             WHERE mr.target_type = 'REFUND' AND mr.target_id = ro.id AND mr.revoked_at IS NULL)
            """;

    /** 同上，存在生效结案（用于「其中已结案」的计数）；支付侧别名 {@code po}。 */
    private static final String REVIEWED_PAYMENT =
            """
             AND EXISTS (SELECT 1 FROM manual_review mr
                         WHERE mr.target_type = 'PAYMENT' AND mr.target_id = po.id AND mr.revoked_at IS NULL)
            """;

    /** 同上，存在生效结案；退款侧别名 {@code ro}。 */
    private static final String REVIEWED_REFUND =
            """
             AND EXISTS (SELECT 1 FROM manual_review mr
                         WHERE mr.target_type = 'REFUND' AND mr.target_id = ro.id AND mr.revoked_at IS NULL)
            """;

    private static void appendStalled(StringBuilder where, String prefix) {
        where.append(" AND ")
                .append(prefix)
                .append("status = 'PAYING'")
                .append(" AND ")
                .append(prefix)
                .append("invoice_id IS NULL")
                .append(" AND ")
                .append(prefix)
                .append("provider IS NOT NULL")
                .append(" AND ")
                .append(prefix)
                .append("updated_at <= :stalledBefore");
    }

    /**
     * 悬置支付单计数（ADR 0113）：{@code withinWindow} 是任务还会自动回查的，{@code parked} 是已超窗口、
     * 只能人工核对的。分两个数是因为两者该采取的动作不同，合成一个总数只会引出「现在该干什么」的追问。
     *
     * @param windowFloor {@code now - windowDays}；{@code updated_at} 早于它的计入 {@code parked}
     */
    public ConsoleViews.StalledPaymentSummary countStalled(
            String merchantId, Instant stalledBefore, Instant windowFloor, long afterHours, long windowDays) {
        StringBuilder where = new StringBuilder(" WHERE 1 = 1");
        Map<String, Object> params = new LinkedHashMap<>();
        if (merchantId != null) {
            where.append(" AND merchant_id = :merchantId");
            params.put("merchantId", merchantId);
        }
        appendStalled(where, "");
        params.put("stalledBefore", Timestamp.from(stalledBefore));

        long total = jdbc.sql("SELECT COUNT(*) FROM payment_order" + where)
                .params(params)
                .query(Long.class)
                .single();

        params.put("windowFloor", Timestamp.from(windowFloor));
        long parked = jdbc.sql("SELECT COUNT(*) FROM payment_order po" + where + " AND po.updated_at <= :windowFloor")
                .params(params)
                .query(Long.class)
                .single();
        // 未结案口径（ADR 0119）：告警与运营要处理的是这个数；parked 保留为客观量
        long unreviewed = jdbc.sql("SELECT COUNT(*) FROM payment_order po"
                        + where
                        + " AND po.updated_at <= :windowFloor"
                        + UNREVIEWED_PAYMENT)
                .params(params)
                .query(Long.class)
                .single();

        return new ConsoleViews.StalledPaymentSummary(
                total - parked, parked, unreviewed, afterHours, windowDays, stalledBefore);
    }

    public Optional<ConsoleViews.PaymentRow> findPayment(String id, String merchantId) {
        String sql = "SELECT po.*" + REVIEW_COLUMNS + " FROM payment_order po" + PAYMENT_REVIEW_JOIN
                + " WHERE po.id = :id" + (merchantId == null ? "" : " AND po.merchant_id = :merchantId");
        var spec = jdbc.sql(sql).param("id", id);
        if (merchantId != null) {
            spec = spec.param("merchantId", merchantId);
        }
        return spec.query((rs, rowNum) -> mapPayment(rs)).optional();
    }

    /**
     * 支付详情（ADR 0066）：支付本体 + 该支付单的退款记录（倒序，上限 {@link #REFUND_DETAIL_LIMIT}）。
     *
     * <p>先按租户过滤取本体，未命中直接返回空（不泄露存在性）；命中再取退款记录，
     * 退款行与退款列表共用同一份投影。
     */
    public Optional<ConsoleViews.PaymentDetailView> findPaymentDetail(String paymentId, String merchantId) {
        Optional<ConsoleViews.PaymentRow> found = findPayment(paymentId, merchantId);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        ConsoleViews.PaymentRow row = found.get();

        List<ConsoleViews.RefundRow> refunds = jdbc.sql(REFUND_COLUMNS
                        + REFUND_FROM
                        + " WHERE r.payment_order_id = :paymentId"
                        + " ORDER BY r.created_at DESC, r.id DESC LIMIT :limit")
                .param("paymentId", paymentId)
                .param("limit", REFUND_DETAIL_LIMIT)
                .query((rs, rowNum) -> mapRefund(rs))
                .list();

        return Optional.of(new ConsoleViews.PaymentDetailView(
                row.id(),
                row.merchantId(),
                row.merchantOrderNo(),
                row.amountMinor(),
                row.currency(),
                row.status(),
                row.provider(),
                row.channelTradeNo(),
                row.refundedMinor(),
                row.createdAt(),
                row.updatedAt(),
                refunds));
    }

    /**
     * 按业务日聚合支付与退款（ADR 0068）。
     *
     * <p>日界用 {@code created_at AT TIME ZONE :zone}，时区由调用方传入（与日终对账同一口径）；
     * 支付与退款各自按日聚合后 {@code FULL OUTER JOIN}，避免两条查询在两次快照上合并。
     * 空日由调用方补齐，这里只返回有数据的日。
     */
    public List<ConsoleViews.DailyStatRow> dailyStats(LocalDate from, LocalDate to, String merchantId, ZoneId zone) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("zone", zone.getId());
        params.put("fromTs", Timestamp.from(from.atStartOfDay(zone).toInstant()));
        params.put("toTs", Timestamp.from(to.plusDays(1).atStartOfDay(zone).toInstant()));

        String payScope = "";
        String refundScope = "";
        if (merchantId != null) {
            payScope = " AND merchant_id = :merchantId";
            refundScope = " AND p.merchant_id = :merchantId";
            params.put("merchantId", merchantId);
        }

        // 支付成功的三个状态：只算 SUCCEEDED 会漏掉退过款的单（同 ADR 0063 的范围）
        String sql =
                """
                WITH pay AS (
                    SELECT (created_at AT TIME ZONE :zone)::date AS d,
                           COUNT(*) FILTER (
                               WHERE status IN ('SUCCEEDED', 'PARTIALLY_REFUNDED', 'REFUNDED')) AS paid_count,
                           COALESCE(SUM(amount_minor) FILTER (
                               WHERE status IN ('SUCCEEDED', 'PARTIALLY_REFUNDED', 'REFUNDED')), 0) AS paid_minor,
                           COUNT(*) FILTER (WHERE status = 'FAILED') AS failed_count
                    FROM payment_order
                    WHERE created_at >= :fromTs AND created_at < :toTs
                    """
                        + payScope
                        + """
                    GROUP BY 1
                ), refund AS (
                    SELECT (r.created_at AT TIME ZONE :zone)::date AS d,
                           COUNT(*) AS refunded_count,
                           COALESCE(SUM(r.amount_minor), 0) AS refunded_minor
                    FROM refund_order r
                    JOIN payment_order p ON p.id = r.payment_order_id
                    WHERE r.status = 'SUCCEEDED' AND r.created_at >= :fromTs AND r.created_at < :toTs
                    """
                        + refundScope
                        + """
                    GROUP BY 1
                )
                SELECT COALESCE(pay.d, refund.d) AS d,
                       COALESCE(pay.paid_count, 0) AS paid_count,
                       COALESCE(pay.paid_minor, 0) AS paid_minor,
                       COALESCE(pay.failed_count, 0) AS failed_count,
                       COALESCE(refund.refunded_count, 0) AS refunded_count,
                       COALESCE(refund.refunded_minor, 0) AS refunded_minor
                FROM pay FULL OUTER JOIN refund ON pay.d = refund.d
                ORDER BY d
                """;

        return jdbc.sql(sql)
                .params(params)
                .query((rs, rowNum) -> new ConsoleViews.DailyStatRow(
                        rs.getDate("d").toLocalDate(),
                        rs.getLong("paid_count"),
                        rs.getLong("paid_minor"),
                        rs.getLong("failed_count"),
                        rs.getLong("refunded_count"),
                        rs.getLong("refunded_minor")))
                .list();
    }

    /**
     * 对账差异按业务日聚合（ADR 0070）。
     *
     * <p>以 {@code recon_batch} 为主表左连明细：**零差异的批次也要出现在趋势里**——「那天跑了对账、一条不差」
     * 与「那天没跑对账」是两件事，缺了前者会让运营以为调度挂了。工单另起一个子查询按 biz_date 聚合再左连接，
     * 三表一次连会按工单数放大明细计数。
     *
     * <p>商户视角的 {@code batches} 数「包含本商户明细的批次」而不是批次数，与 {@code listReconBatches} 同口径，
     * 不暴露平台上当天跑了几个渠道；没本商户明细的批次对该商户不出现。
     */
    public List<ConsoleViews.ReconciliationDailyRow> reconciliationDaily(
            LocalDate from, LocalDate to, String merchantId) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("fromDate", from);
        params.put("toDate", to);

        // 商户视角必须用内连接：左连接会让「没本商户明细的批次」也冒出一行（各项 0），
        // 等于告诉商户「平台那天还跑了别的批次」
        String itemJoinType = "LEFT JOIN";
        String itemJoin = "";
        String ticketScope = "";
        String batchCount = "COUNT(DISTINCT b.id)";
        if (merchantId != null) {
            itemJoinType = "JOIN";
            itemJoin = " AND i.merchant_id = :merchantId";
            ticketScope = " AND i.merchant_id = :merchantId";
            batchCount = "COUNT(DISTINCT i.batch_id)";
            params.put("merchantId", merchantId);
        }

        String sql =
                """
                WITH daily AS (
                    SELECT b.biz_date AS d,
                           %s AS batches,
                           COUNT(*) FILTER (WHERE i.diff_type = 'MATCHED') AS matched,
                           COUNT(*) FILTER (WHERE i.diff_type = 'LOCAL_ONLY') AS local_only,
                           COUNT(*) FILTER (WHERE i.diff_type = 'CHANNEL_ONLY') AS channel_only,
                           COUNT(*) FILTER (WHERE i.diff_type = 'AMOUNT_MISMATCH') AS amount_mismatch,
                           COUNT(*) FILTER (WHERE i.diff_type = 'STATUS_MISMATCH') AS status_mismatch
                    FROM recon_batch b
                    %s recon_item i ON i.batch_id = b.id%s
                    WHERE b.biz_date >= :fromDate AND b.biz_date <= :toDate
                    GROUP BY b.biz_date
                ), ticket AS (
                    SELECT b.biz_date AS d, COUNT(*) AS open_tickets
                    FROM recon_diff_ticket t
                    JOIN recon_item i ON i.id = t.recon_item_id
                    JOIN recon_batch b ON b.id = i.batch_id
                    WHERE t.status = 'OPEN' AND b.biz_date >= :fromDate AND b.biz_date <= :toDate%s
                    GROUP BY b.biz_date
                )
                SELECT daily.d AS d,
                       daily.batches,
                       daily.matched,
                       daily.local_only,
                       daily.channel_only,
                       daily.amount_mismatch,
                       daily.status_mismatch,
                       COALESCE(ticket.open_tickets, 0) AS open_tickets
                FROM daily
                LEFT JOIN ticket ON ticket.d = daily.d
                ORDER BY daily.d
                """
                        .formatted(batchCount, itemJoinType, itemJoin, ticketScope);

        return jdbc.sql(sql)
                .params(params)
                .query((rs, rowNum) -> new ConsoleViews.ReconciliationDailyRow(
                        rs.getDate("d").toLocalDate(),
                        rs.getLong("batches"),
                        rs.getLong("matched"),
                        rs.getLong("local_only"),
                        rs.getLong("channel_only"),
                        rs.getLong("amount_mismatch"),
                        rs.getLong("status_mismatch"),
                        rs.getLong("open_tickets")))
                .list();
    }

    public List<ConsoleViews.MerchantRow> listMerchants() {
        return jdbc.sql("SELECT id, code, name, status, rate_limit_per_minute FROM merchant ORDER BY created_at, id")
                .query((rs, rowNum) -> new ConsoleViews.MerchantRow(
                        rs.getString("id"),
                        rs.getString("code"),
                        rs.getString("name"),
                        rs.getString("status"),
                        rs.getObject("rate_limit_per_minute", Integer.class)))
                .list();
    }

    /** 退款列表；{@code fromTs}/{@code toTs} 按退款自身的 {@code created_at} 收窄（ADR 0069）。 */
    public ConsoleViews.PageResponse<ConsoleViews.RefundRow> listRefunds(
            String merchantId, String status, String paymentId, Instant fromTs, Instant toTs, int page, int size) {
        StringBuilder where = new StringBuilder(" WHERE 1 = 1");
        Map<String, Object> params = new LinkedHashMap<>();
        if (merchantId != null) {
            where.append(" AND p.merchant_id = :merchantId");
            params.put("merchantId", merchantId);
        }
        if (status != null) {
            where.append(" AND r.status = :status");
            params.put("status", status);
        }
        if (paymentId != null) {
            // 与 status 并列的等值条件（ADR 0067）：收窄到某一笔支付的退款，越权即空结果
            where.append(" AND r.payment_order_id = :paymentId");
            params.put("paymentId", paymentId);
        }
        if (fromTs != null) {
            where.append(" AND r.created_at >= :fromTs");
            params.put("fromTs", Timestamp.from(fromTs));
        }
        if (toTs != null) {
            where.append(" AND r.created_at < :toTs");
            params.put("toTs", Timestamp.from(toTs));
        }

        long total = jdbc.sql("SELECT COUNT(*)" + REFUND_FROM + where)
                .params(params)
                .query(Long.class)
                .single();

        params.put("limit", size);
        params.put("offset", (long) page * size);
        List<ConsoleViews.RefundRow> items = jdbc.sql(REFUND_COLUMNS
                        + REFUND_FROM
                        + where
                        + " ORDER BY r.created_at DESC, r.id DESC LIMIT :limit OFFSET :offset")
                .params(params)
                .query((rs, rowNum) -> mapRefund(rs))
                .list();

        return new ConsoleViews.PageResponse<>(items, total, page, size);
    }

    /**
     * 退款详情（ADR 0065）：本体 join 来源支付单按租户过滤，命中后补该退款的凭证摘要。
     *
     * <p>退款单没有 {@code merchant_id}，商户归属沿 {@code payment_order_id} 继承（与列表同一路径）。
     * 凭证号前缀引用 {@code PaymentPosting} 常量，与记账端同源；拿不到凭证只返回 {@code ledger = null}，
     * 不做判定——「该不该有凭证」归 ADR 0063 的巡检。
     */
    public Optional<ConsoleViews.RefundDetailView> findRefundDetail(String refundId, String merchantId) {
        StringBuilder where = new StringBuilder(" WHERE r.id = :id");
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("id", refundId);
        if (merchantId != null) {
            where.append(" AND p.merchant_id = :merchantId");
            params.put("merchantId", merchantId);
        }

        Optional<ConsoleViews.RefundDetailView> found = jdbc.sql(
                        """
                        SELECT r.id, r.payment_order_id, p.merchant_id, p.merchant_order_no,
                               r.amount_minor, r.currency, r.status, r.channel_refund_no,
                               r.failure_reason, r.created_at, r.updated_at,
                               p.amount_minor AS pay_amount_minor, p.refunded_minor AS pay_refunded_minor,
                               p.currency AS pay_currency, p.status AS pay_status, p.provider AS pay_provider,
                               p.channel_trade_no AS pay_channel_trade_no, p.created_at AS pay_created_at"""
                                + REVIEW_COLUMNS
                                + """
                        FROM refund_order r
                        JOIN payment_order p ON p.id = r.payment_order_id"""
                                + REFUND_REVIEW_JOIN
                                + where)
                .params(params)
                .query((rs, rowNum) -> new ConsoleViews.RefundDetailView(
                        rs.getString("id"),
                        rs.getString("payment_order_id"),
                        rs.getString("merchant_id"),
                        rs.getString("merchant_order_no"),
                        rs.getLong("amount_minor"),
                        rs.getString("currency"),
                        rs.getString("status"),
                        rs.getString("channel_refund_no"),
                        rs.getString("failure_reason"),
                        rs.getTimestamp("created_at").toInstant(),
                        rs.getTimestamp("updated_at").toInstant(),
                        new ConsoleViews.PaymentBrief(
                                rs.getString("payment_order_id"),
                                rs.getString("merchant_order_no"),
                                rs.getLong("pay_amount_minor"),
                                rs.getLong("pay_refunded_minor"),
                                rs.getString("pay_currency"),
                                rs.getString("pay_status"),
                                rs.getString("pay_provider"),
                                rs.getString("pay_channel_trade_no"),
                                rs.getTimestamp("pay_created_at").toInstant()),
                        null,
                        mapReview(rs)))
                .optional();
        if (found.isEmpty()) {
            return Optional.empty();
        }
        ConsoleViews.RefundDetailView detail = found.get();

        Optional<ConsoleViews.LedgerBrief> ledger = jdbc.sql(
                        """
                        SELECT je.entry_no, je.occurred_at,
                               COALESCE(SUM(jl.amount_minor) FILTER (WHERE jl.direction = 'DEBIT'), 0) AS debit_total,
                               COALESCE(SUM(jl.amount_minor) FILTER (WHERE jl.direction = 'CREDIT'), 0) AS credit_total
                        FROM journal_entry je
                        LEFT JOIN journal_line jl ON jl.entry_no = je.entry_no
                        WHERE je.entry_no = :entryNo
                        GROUP BY je.entry_no, je.occurred_at
                        """)
                .param("entryNo", PaymentPosting.REFUND_ENTRY_PREFIX + refundId)
                .query((rs, rowNum) -> new ConsoleViews.LedgerBrief(
                        rs.getString("entry_no"),
                        rs.getTimestamp("occurred_at").toInstant(),
                        rs.getLong("debit_total"),
                        rs.getLong("credit_total")))
                .optional();

        return Optional.of(detail.withLedger(ledger.orElse(null)));
    }

    /**
     * 对账批次分页（ADR 0071）：{@code bizDate} 是精确单日而不是区间——对账的钻取单位就是「这一天这批」，
     * 区间语义只留在按日趋势端点里。
     *
     * <p>日期条件写成 {@code (CAST(:bizDate AS date) IS NULL OR biz_date = CAST(:bizDate AS date))}，
     * 不拼接 {@code WHERE}：text block 拼接少一个空格就会变成 {@code FROM recon_batchWHERE}，
     * 而这类错误只在空条件时暴露（AGENTS 里 `:merchantIdGROUP` 那个坑的同类）。
     */
    public ConsoleViews.PageResponse<ConsoleViews.ReconBatchRow> listReconBatches(
            String merchantId, LocalDate bizDate, String provider, int page, int size) {
        if (merchantId != null) {
            return listMerchantReconBatches(merchantId, bizDate, provider, page, size);
        }
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("bizDate", bizDate);
        params.put("provider", provider);
        params.put("limit", size);
        params.put("offset", (long) page * size);

        long total = jdbc.sql(
                        """
                        SELECT COUNT(*) FROM recon_batch
                        WHERE (CAST(:bizDate AS date) IS NULL OR biz_date = CAST(:bizDate AS date))
                          AND (CAST(:provider AS text) IS NULL OR provider = :provider)
                        """)
                .param("bizDate", bizDate)
                .param("provider", provider)
                .query(Long.class)
                .single();

        List<ConsoleViews.ReconBatchRow> items = jdbc.sql(
                        """
                        SELECT id, biz_date, provider, status, total_count, matched_count, diff_count,
                               created_at, completed_at
                        FROM recon_batch
                        WHERE (CAST(:bizDate AS date) IS NULL OR biz_date = CAST(:bizDate AS date))
                          AND (CAST(:provider AS text) IS NULL OR provider = :provider)
                        ORDER BY biz_date DESC, created_at DESC
                        LIMIT :limit OFFSET :offset
                        """)
                .params(params)
                .query((rs, rowNum) -> mapReconBatch(rs))
                .list();

        return new ConsoleViews.PageResponse<>(items, total, page, size);
    }

    /** 商户视角：只返回包含本商户明细的批次，汇总数按本商户明细重算。 */
    private ConsoleViews.PageResponse<ConsoleViews.ReconBatchRow> listMerchantReconBatches(
            String merchantId, LocalDate bizDate, String provider, int page, int size) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("merchantId", merchantId);
        params.put("bizDate", bizDate);
        params.put("provider", provider);
        params.put("limit", size);
        params.put("offset", (long) page * size);

        long total = jdbc.sql(
                        """
                        SELECT COUNT(DISTINCT b.id)
                        FROM recon_batch b
                        JOIN recon_item i ON i.batch_id = b.id AND i.merchant_id = :merchantId
                        WHERE (CAST(:bizDate AS date) IS NULL OR b.biz_date = CAST(:bizDate AS date))
                          AND (CAST(:provider AS text) IS NULL OR b.provider = :provider)
                        """)
                .param("merchantId", merchantId)
                .param("bizDate", bizDate)
                .param("provider", provider)
                .query(Long.class)
                .single();

        List<ConsoleViews.ReconBatchRow> items = jdbc.sql(
                        """
                        SELECT b.id, b.biz_date, b.provider, b.status,
                               COUNT(i.id) AS total_count,
                               COUNT(i.id) FILTER (WHERE i.diff_type = 'MATCHED') AS matched_count,
                               COUNT(i.id) FILTER (WHERE i.diff_type <> 'MATCHED') AS diff_count,
                               b.created_at, b.completed_at
                        FROM recon_batch b
                        JOIN recon_item i ON i.batch_id = b.id AND i.merchant_id = :merchantId
                        WHERE (CAST(:bizDate AS date) IS NULL OR b.biz_date = CAST(:bizDate AS date))
                          AND (CAST(:provider AS text) IS NULL OR b.provider = :provider)
                        GROUP BY b.id
                        ORDER BY b.biz_date DESC, b.created_at DESC
                        LIMIT :limit OFFSET :offset
                        """)
                .params(params)
                .query((rs, rowNum) -> mapReconBatch(rs))
                .list();

        return new ConsoleViews.PageResponse<>(items, total, page, size);
    }

    /**
     * 差异工单跨批次分页（ADR 0072）。
     *
     * <p>排序把 {@code OPEN} 放前面再按创建时间倒序：这个列表的用途是「还没结的差异」，
     * 不是按时间浏览历史。商户视角走 {@code recon_item.merchant_id}——工单表没有商户列，
     * 与 {@code reconciliationDaily} 同一口径；{@code CHANNEL_ONLY} 的无主流水（merchant_id 为 null）
     * 只对平台可见。
     *
     * <p>条件是等值过滤，用 {@code WHERE 1 = 1} 累加而不是在 text block 后面拼字符串：
     * 后者少一个空格就会变成 {@code FROM xWHERE}（ADR 0071 踩过）。
     */
    /**
     * 工单账龄分档（ADR 0074）：只统计 `OPEN`，按服务端时钟算账龄，四档固定全量返回（0 也在）。
     *
     * <p>金额口径 `COALESCE(local, channel, 0)`——两侧相加会把同一笔钱算两遍；都取渠道侧则「本地独有」时
     * 金额恒为 0。商户切片走 `recon_item.merchant_id`（与 ADR 0072 同口径）。
     */
    public ConsoleViews.ReconTicketAgingView reconTicketAging(String merchantId, Instant asOf) {
        StringBuilder where = new StringBuilder(" WHERE t.status = 'OPEN'");
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("asOf", Timestamp.from(asOf));
        if (merchantId != null) {
            where.append(" AND i.merchant_id = :merchantId");
            params.put("merchantId", merchantId);
        }

        Map<String, ConsoleViews.ReconTicketAgingBucket> found = new LinkedHashMap<>();
        jdbc.sql(
                        """
                        SELECT CASE
                                 WHEN t.created_at > CAST(:asOf AS timestamptz) - INTERVAL '1 day' THEN 'LT_1D'
                                 WHEN t.created_at > CAST(:asOf AS timestamptz) - INTERVAL '3 days' THEN 'D1_3'
                                 WHEN t.created_at > CAST(:asOf AS timestamptz) - INTERVAL '7 days' THEN 'D3_7'
                                 ELSE 'GT_7'
                               END AS bucket,
                               COUNT(*) AS tickets,
                               COALESCE(SUM(COALESCE(i.local_amount_minor, i.channel_amount_minor, 0)), 0)
                                   AS amount_minor
                        FROM recon_diff_ticket t
                        JOIN recon_item i ON i.id = t.recon_item_id
                        """
                                // where 两侧都要显式换行：text block 吃掉首个换行，`:merchantId` 会粘成
                                // `merchantIdGROUP`（AGENTS.md 记过两次的坑）
                                + "\n"
                                + where
                                + "\n"
                                + """
                                GROUP BY bucket
                                """)
                .params(params)
                .query((rs, rowNum) -> new ConsoleViews.ReconTicketAgingBucket(
                        rs.getString("bucket"), rs.getLong("tickets"), rs.getLong("amount_minor")))
                .list()
                .forEach(bucket -> found.put(bucket.bucket(), bucket));

        // 固定按档位顺序全量返回：前端卡片布局稳定，也避免「没有」被当成「没查」
        List<ConsoleViews.ReconTicketAgingBucket> buckets = new ArrayList<>();
        for (String bucket : List.of("LT_1D", "D1_3", "D3_7", "GT_7")) {
            buckets.add(found.getOrDefault(bucket, new ConsoleViews.ReconTicketAgingBucket(bucket, 0, 0)));
        }

        // 总数与最老等待单独一条：与分桶聚合混在一起要写窗口函数，不值得
        StringBuilder summaryWhere = new StringBuilder(" WHERE t.status = 'OPEN'");
        Map<String, Object> summaryParams = new LinkedHashMap<>();
        if (merchantId != null) {
            summaryWhere.append(" AND i.merchant_id = :merchantId");
            summaryParams.put("merchantId", merchantId);
        }
        Map<String, Object> summary = jdbc.sql(
                        """
                        SELECT COUNT(*) AS open_tickets, MIN(t.created_at) AS oldest
                        FROM recon_diff_ticket t
                        JOIN recon_item i ON i.id = t.recon_item_id
                        """
                                + summaryWhere)
                .params(summaryParams)
                .query((rs, rowNum) -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("openTickets", rs.getLong("open_tickets"));
                    row.put("oldest", rs.getTimestamp("oldest"));
                    return row;
                })
                .single();
        long openTickets = (Long) summary.get("openTickets");
        Timestamp oldest = (Timestamp) summary.get("oldest");
        Long oldestOpenSeconds = oldest == null
                ? null
                : Math.max(0L, asOf.getEpochSecond() - oldest.toInstant().getEpochSecond());
        return new ConsoleViews.ReconTicketAgingView(openTickets, oldestOpenSeconds, buckets);
    }

    public ConsoleViews.PageResponse<ConsoleViews.ReconTicketRow> listReconTickets(
            String merchantId, String status, String diffType, String resolvedBy, int page, int size) {
        StringBuilder where = new StringBuilder(" WHERE 1 = 1");
        Map<String, Object> params = new LinkedHashMap<>();
        if (merchantId != null) {
            where.append(" AND i.merchant_id = :merchantId");
            params.put("merchantId", merchantId);
        }
        if (status != null) {
            where.append(" AND t.status = :status");
            params.put("status", status);
        }
        if (diffType != null) {
            where.append(" AND t.diff_type = :diffType");
            params.put("diffType", diffType);
        }
        if (resolvedBy != null) {
            where.append(" AND t.resolved_by = :resolvedBy");
            params.put("resolvedBy", resolvedBy);
        }

        // 前导与尾随换行都显式补上：text block 会吃掉首个换行，`SELECT COUNT(*)` 与 `where` 直接贴上去
        // 会拼成 `1 = 1ORDER BY`（PG：trailing junk after numeric literal at or near "1ORDER"）
        String from = "\n"
                + """
                        FROM recon_diff_ticket t
                        JOIN recon_item i ON i.id = t.recon_item_id
                        JOIN recon_batch b ON b.id = t.batch_id
                        """
                + "\n";

        long total = jdbc.sql("SELECT COUNT(*)" + from + where)
                .params(params)
                .query(Long.class)
                .single();

        params.put("limit", size);
        params.put("offset", (long) page * size);
        List<ConsoleViews.ReconTicketRow> items = jdbc.sql(
                        """
                        SELECT t.id, t.batch_id, b.biz_date, b.provider, t.recon_item_id,
                               i.kind, i.biz_no, i.merchant_id, i.local_amount_minor, i.channel_amount_minor,
                               i.currency, i.local_status, i.channel_status,
                               t.diff_type, t.status, t.remark, t.created_at, t.updated_at,
                               t.resolved_by, t.resolved_at
                        """
                                + from
                                + where
                                + "\n"
                                + """
                                ORDER BY CASE WHEN t.status = 'OPEN' THEN 0 ELSE 1 END,
                                         t.created_at DESC, t.id DESC
                                LIMIT :limit OFFSET :offset
                                """)
                .params(params)
                .query((rs, rowNum) -> new ConsoleViews.ReconTicketRow(
                        rs.getString("id"),
                        rs.getString("batch_id"),
                        rs.getDate("biz_date").toLocalDate(),
                        rs.getString("provider"),
                        rs.getLong("recon_item_id"),
                        rs.getString("kind"),
                        rs.getString("biz_no"),
                        rs.getString("merchant_id"),
                        rs.getObject("local_amount_minor", Long.class),
                        rs.getObject("channel_amount_minor", Long.class),
                        rs.getString("currency"),
                        rs.getString("local_status"),
                        rs.getString("channel_status"),
                        rs.getString("diff_type"),
                        rs.getString("status"),
                        rs.getString("remark"),
                        rs.getTimestamp("created_at").toInstant(),
                        rs.getTimestamp("updated_at").toInstant(),
                        rs.getString("resolved_by"),
                        rs.getTimestamp("resolved_at") == null
                                ? null
                                : rs.getTimestamp("resolved_at").toInstant()))
                .list();

        return new ConsoleViews.PageResponse<>(items, total, page, size);
    }

    /**
     * 工单详情（ADR 0075）：工单本体 + 原始批次摘要 + 审计时间线。
     *
     * <p>工单投影与 {@link #listReconTickets} 完全一致，避免详情与列表两套口径。{@code merchantId} 非空时
     * 只放行本商户明细的工单；越权与不存在都返回 {@link Optional#empty()}，由调用方统一 404。
     */
    public Optional<ConsoleViews.ReconTicketDetail> findReconTicketDetail(String ticketId, String merchantId) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("ticketId", ticketId);
        if (merchantId != null) {
            params.put("merchantId", merchantId);
        }
        String where = " WHERE t.id = :ticketId" + (merchantId == null ? "" : " AND i.merchant_id = :merchantId");

        Optional<ConsoleViews.ReconTicketRow> ticket = jdbc.sql(
                        """
                        SELECT t.id, t.batch_id, b.biz_date, b.provider, t.recon_item_id,
                               i.kind, i.biz_no, i.merchant_id, i.local_amount_minor, i.channel_amount_minor,
                               i.currency, i.local_status, i.channel_status,
                               t.diff_type, t.status, t.remark, t.created_at, t.updated_at,
                               t.resolved_by, t.resolved_at
                        FROM recon_diff_ticket t
                        JOIN recon_item i ON i.id = t.recon_item_id
                        JOIN recon_batch b ON b.id = t.batch_id
                        """
                                + where)
                .params(params)
                .query((rs, rowNum) -> new ConsoleViews.ReconTicketRow(
                        rs.getString("id"),
                        rs.getString("batch_id"),
                        rs.getDate("biz_date").toLocalDate(),
                        rs.getString("provider"),
                        rs.getLong("recon_item_id"),
                        rs.getString("kind"),
                        rs.getString("biz_no"),
                        rs.getString("merchant_id"),
                        rs.getObject("local_amount_minor", Long.class),
                        rs.getObject("channel_amount_minor", Long.class),
                        rs.getString("currency"),
                        rs.getString("local_status"),
                        rs.getString("channel_status"),
                        rs.getString("diff_type"),
                        rs.getString("status"),
                        rs.getString("remark"),
                        rs.getTimestamp("created_at").toInstant(),
                        rs.getTimestamp("updated_at").toInstant(),
                        rs.getString("resolved_by"),
                        rs.getTimestamp("resolved_at") == null
                                ? null
                                : rs.getTimestamp("resolved_at").toInstant()))
                .optional();
        if (ticket.isEmpty()) {
            return Optional.empty();
        }

        // 批次摘要是原始行，不按商户重算：同一批次里的差异数量对平台与商户含义不同，重算口径在批次列表
        Optional<ConsoleViews.ReconBatchRow> batch = jdbc.sql(
                        """
                        SELECT id, biz_date, provider, status, total_count, matched_count, diff_count,
                               created_at, completed_at
                        FROM recon_batch WHERE id = :batchId
                        """)
                .param("batchId", ticket.get().batchId())
                .query((rs, rowNum) -> {
                    var completedAt = rs.getTimestamp("completed_at");
                    return new ConsoleViews.ReconBatchRow(
                            rs.getString("id"),
                            rs.getDate("biz_date").toLocalDate(),
                            rs.getString("provider"),
                            rs.getString("status"),
                            rs.getInt("total_count"),
                            rs.getInt("matched_count"),
                            rs.getInt("diff_count"),
                            rs.getTimestamp("created_at").toInstant(),
                            completedAt == null ? null : completedAt.toInstant());
                })
                .optional();
        if (batch.isEmpty()) {
            return Optional.empty();
        }

        // 时间线正序：审计页是倒序，这里要讲「先创建、后处理」的过程
        List<ConsoleViews.ReconTicketTimelineEntry> timeline = jdbc.sql(
                        """
                        SELECT action, actor, detail, created_at
                        FROM audit_log
                        WHERE target_type = 'RECON_TICKET' AND target_id = :ticketId
                        ORDER BY created_at, id
                        """)
                .param("ticketId", ticketId)
                .query((rs, rowNum) -> new ConsoleViews.ReconTicketTimelineEntry(
                        rs.getString("action"),
                        rs.getString("actor"),
                        rs.getString("detail"),
                        rs.getTimestamp("created_at").toInstant()))
                .list();

        ConsoleViews.ReconLocalOrder localOrder =
                findLocalOrder(ticket.get(), batch.get().provider(), merchantId).orElse(null);

        return Optional.of(new ConsoleViews.ReconTicketDetail(ticket.get(), batch.get(), timeline, localOrder));
    }

    /**
     * 按渠道单号反查本地支付单/退款单（ADR 0076）：{@code channel_trade_no} / {@code channel_refund_no}
     * 有索引但无唯一约束，所以同时带 {@code provider} 与商户切片，命中多条取最新一条。
     * 本地没有这张单（`CHANNEL_ONLY`）返回 {@link Optional#empty()}，不是错误。
     */
    private Optional<ConsoleViews.ReconLocalOrder> findLocalOrder(
            ConsoleViews.ReconTicketRow ticket, String provider, String merchantId) {
        String merchantFilter = merchantId == null ? "" : " AND po.merchant_id = :merchantId";
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("bizNo", ticket.bizNo());
        params.put("provider", provider);
        if (merchantId != null) {
            params.put("merchantId", merchantId);
        }

        String sql;
        if ("REFUND".equals(ticket.kind())) {
            // 退款单没有 provider / merchant_id，都从所属支付单 join，不冗余
            sql = "SELECT ro.id, ro.status, ro.created_at FROM refund_order ro"
                    + " JOIN payment_order po ON po.id = ro.payment_order_id"
                    + " WHERE ro.channel_refund_no = :bizNo AND po.provider = :provider"
                    + merchantFilter
                    + " ORDER BY ro.created_at DESC LIMIT 1";
        } else {
            sql = "SELECT po.id, po.status, po.created_at FROM payment_order po"
                    + " WHERE po.channel_trade_no = :bizNo AND po.provider = :provider"
                    + merchantFilter
                    + " ORDER BY po.created_at DESC LIMIT 1";
        }

        return jdbc.sql(sql)
                .params(params)
                .query((rs, rowNum) -> new ConsoleViews.ReconLocalOrder(
                        ticket.kind(),
                        rs.getString("id"),
                        rs.getString("status"),
                        rs.getTimestamp("created_at").toInstant()))
                .optional();
    }

    /** Webhook 投递记录直接来自 Outbox；商户用户只能看到本商户事件。 */
    public ConsoleViews.PageResponse<ConsoleViews.WebhookDeliveryRow> listWebhookDeliveries(
            String merchantId, String status, int page, int size) {
        StringBuilder where = new StringBuilder(" WHERE 1 = 1");
        Map<String, Object> params = new LinkedHashMap<>();
        if (merchantId != null) {
            where.append(" AND merchant_id = :merchantId");
            params.put("merchantId", merchantId);
        }
        if (status != null) {
            where.append(" AND status = :status");
            params.put("status", status);
        }

        long total = jdbc.sql("SELECT COUNT(*) FROM outbox_event" + where)
                .params(params)
                .query(Long.class)
                .single();

        params.put("limit", size);
        params.put("offset", (long) page * size);
        List<ConsoleViews.WebhookDeliveryRow> items = jdbc.sql(
                        "SELECT id, merchant_id, aggregate_type, aggregate_id, event_type, status, "
                                + "attempts, last_error, created_at, sent_at"
                                + " FROM outbox_event" + where
                                + " ORDER BY created_at DESC, id DESC LIMIT :limit OFFSET :offset")
                .params(params)
                .query((rs, rowNum) -> {
                    var sentAt = rs.getTimestamp("sent_at");
                    return new ConsoleViews.WebhookDeliveryRow(
                            rs.getString("id"),
                            rs.getString("merchant_id"),
                            rs.getString("aggregate_type"),
                            rs.getString("aggregate_id"),
                            rs.getString("event_type"),
                            rs.getString("status"),
                            rs.getInt("attempts"),
                            rs.getString("last_error"),
                            rs.getTimestamp("created_at").toInstant(),
                            sentAt == null ? null : sentAt.toInstant());
                })
                .list();

        return new ConsoleViews.PageResponse<>(items, total, page, size);
    }

    /** 扣款尝试：只取关联账单的支付单，按创建时间倒序；status 与 invoiceId 为可选过滤。 */
    /**
     * 扣款尝试分页查询。
     *
     * @param merchantId 登录商户；null 表示平台管理员，不限商户（ADR 0038）
     */
    public ConsoleViews.PageResponse<ConsoleViews.ChargeAttemptRow> listChargeAttempts(
            String status, String invoiceId, String merchantId, int page, int size) {
        StringBuilder where = new StringBuilder(" WHERE po.invoice_id IS NOT NULL");
        Map<String, Object> params = new LinkedHashMap<>();
        if (merchantId != null) {
            where.append(" AND s.merchant_id = :merchantId");
            params.put("merchantId", merchantId);
        }
        if (status != null) {
            where.append(" AND po.status = :status");
            params.put("status", status);
        }
        if (invoiceId != null) {
            where.append(" AND po.invoice_id = :invoiceId");
            params.put("invoiceId", invoiceId);
        }

        String fromClause = CHARGE_ATTEMPT_FROM;
        long total = jdbc.sql("SELECT COUNT(*)" + fromClause + where)
                .params(params)
                .query(Long.class)
                .single();

        params.put("limit", size);
        params.put("offset", (long) page * size);
        List<ConsoleViews.ChargeAttemptRow> items = jdbc.sql(CHARGE_ATTEMPT_COLUMNS
                        + fromClause
                        + where
                        + " ORDER BY po.created_at DESC, po.id DESC LIMIT :limit OFFSET :offset")
                .params(params)
                .query((rs, rowNum) -> mapChargeAttempt(rs))
                .list();

        return new ConsoleViews.PageResponse<>(items, total, page, size);
    }

    /**
     * 单条扣款尝试（ADR 0116）：与 {@link #listChargeAttempts} 共用投影与映射，
     * 商户切片按订阅归属，查不到即不存在（普通支付单不在集合内）。
     */
    public Optional<ConsoleViews.ChargeAttemptRow> findChargeAttempt(String paymentOrderId, String merchantId) {
        StringBuilder where = new StringBuilder(" WHERE po.id = :paymentOrderId");
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("paymentOrderId", paymentOrderId);
        if (merchantId != null) {
            where.append(" AND s.merchant_id = :merchantId");
            params.put("merchantId", merchantId);
        }
        return jdbc.sql(CHARGE_ATTEMPT_COLUMNS + CHARGE_ATTEMPT_FROM + where)
                .params(params)
                .query((rs, rowNum) -> mapChargeAttempt(rs))
                .optional();
    }

    /**
     * 扣款停滞概览（ADR 0062）：只统计 {@code OPEN} 且至少有一条扣款尝试的账单，一张账单一个桶。
     * 原因折叠交给 {@link ChargeStallReasonResolver}，SQL 只取五个标量——优先级与阶梯长度不能有第二份实现。
     * 金额是账单金额原始求和，不拆币种（同 ADR 0056）。
     */
    public ConsoleViews.ChargeStallSummaryView summarizeChargeStalls(String merchantId) {
        StringBuilder where = new StringBuilder(" WHERE i.status = 'OPEN'");
        Map<String, Object> params = new LinkedHashMap<>();
        if (merchantId != null) {
            where.append(" AND s.merchant_id = :merchantId");
            params.put("merchantId", merchantId);
        }

        record StallRow(
                String invoiceStatus,
                String subscriptionStatus,
                int failedAttempts,
                int inFlightAttempts,
                boolean hasPaymentMethod,
                long amountMinor) {}
        List<StallRow> rows = jdbc.sql(
                        """
                        SELECT i.status AS invoice_status, s.status AS subscription_status,
                               i.amount_minor,
                               COUNT(*) FILTER (WHERE po.status = 'FAILED') AS failed_attempts,
                               COUNT(*) FILTER (WHERE po.status = 'PAYING') AS in_flight_attempts,
                               EXISTS (SELECT 1 FROM subscription_payment_method pm
                                       WHERE pm.subscription_id = i.subscription_id AND pm.status = 'ACTIVE')
                                   AS has_payment_method
                        FROM payment_order po
                        JOIN invoice i ON i.id = po.invoice_id
                        JOIN subscription s ON s.id = i.subscription_id
                        """
                                + where
                                + " GROUP BY i.id, i.subscription_id, i.status, s.status, i.amount_minor")
                .params(params)
                .query((rs, rowNum) -> new StallRow(
                        rs.getString("invoice_status"),
                        rs.getString("subscription_status"),
                        rs.getInt("failed_attempts"),
                        rs.getInt("in_flight_attempts"),
                        rs.getBoolean("has_payment_method"),
                        rs.getLong("amount_minor")))
                .list();

        // 按枚举声明顺序预置五个桶，0 也返回，前端卡片布局因此稳定
        Map<String, long[]> byReason = new LinkedHashMap<>();
        for (ChargeStallReason reason : ChargeStallReason.values()) {
            byReason.put(reason.name(), new long[2]);
        }
        long stalledInvoices = 0;
        long stalledAmount = 0;
        for (StallRow row : rows) {
            String reason = stallReasonResolver.resolve(
                    row.invoiceStatus(),
                    row.subscriptionStatus(),
                    row.failedAttempts(),
                    row.inFlightAttempts(),
                    row.hasPaymentMethod());
            if (reason == null) {
                continue;
            }
            accumulate(byReason, reason, 1, row.amountMinor());
            stalledInvoices++;
            stalledAmount += row.amountMinor();
        }

        List<ConsoleViews.ChargeStallBucket> buckets = new ArrayList<>();
        byReason.forEach((reason, slot) -> buckets.add(new ConsoleViews.ChargeStallBucket(reason, slot[0], slot[1])));
        return new ConsoleViews.ChargeStallSummaryView(stalledInvoices, stalledAmount, buckets);
    }

    /**
     * 账本一致性巡检（ADR 0063）：最近 {@code limit} 条成功单据，与按凭证号规则推导出的凭证比对。
     *
     * <p>凭证号前缀引用 {@code PaymentPosting} / {@code SettlementPosting} 的常量
     * （{@code PAYMENT_ENTRY_PREFIX} / {@code REFUND_ENTRY_PREFIX} / {@code PAYOUT_ENTRY_PREFIX}），
     * 与记账端同源。三条链分开查、各自限流，避免一次全表扫描。
     */
    public ConsoleViews.LedgerIntegrityView ledgerIntegrity(String merchantId, int limit) {
        LedgerScan payments = paymentLedgerFindings(merchantId, limit);
        LedgerScan refunds = refundLedgerFindings(merchantId, limit);
        LedgerScan settlements = settlementLedgerFindings(merchantId, limit);
        LedgerScan orphans = orphanEntryFindings(merchantId, limit);

        List<ConsoleViews.LedgerIntegrityFinding> findings = new ArrayList<>(payments.findings());
        findings.addAll(refunds.findings());
        findings.addAll(settlements.findings());
        findings.addAll(orphans.findings());
        findings.sort(Comparator.comparing(ConsoleViews.LedgerIntegrityFinding::occurredAt)
                .reversed());

        // 四类差异固定全量返回，0 也在，前端布局因此稳定
        Map<String, long[]> byIssue = new LinkedHashMap<>();
        for (LedgerIntegrityIssue issue : LedgerIntegrityIssue.values()) {
            byIssue.put(issue.name(), new long[2]);
        }
        for (ConsoleViews.LedgerIntegrityFinding finding : findings) {
            accumulate(byIssue, finding.issue(), 1, 0);
        }
        List<ConsoleViews.LedgerIntegrityBucket> buckets = new ArrayList<>();
        byIssue.forEach((issue, slot) -> buckets.add(new ConsoleViews.LedgerIntegrityBucket(issue, slot[0])));

        // checked* 是扫到的单据数，不是差异数：无差异时也必须如实反映巡检覆盖面；
        // checkedEntries 是孤儿扫描看过的凭证条数，与单据数分开报（ADR 0089 决策 5）
        return new ConsoleViews.LedgerIntegrityView(
                payments.checked(),
                refunds.checked(),
                settlements.checked(),
                orphans.checked(),
                findings.size(),
                buckets,
                findings);
    }

    /** 一条链的巡检结果：扫了多少单、其中多少单有差异。 */
    private record LedgerScan(List<ConsoleViews.LedgerIntegrityFinding> findings, int checked) {}

    /**
     * 全账试算平衡（ADR 0090）：全表聚合，不按窗口截取——这是它与逐笔巡检的关键区别，
     * 窗口外被改坏的分录只有这里能发现。按币种分组，跨币种金额不可相加。
     *
     * <p>{@code limit} 只控制不平凭证明细的返回条数，与聚合结果无关。
     */
    public ConsoleViews.LedgerTrialBalanceView ledgerTrialBalance(int limit) {
        record SizeRow(int entries, int lines) {}
        SizeRow size = jdbc.sql(
                        """
                        SELECT (SELECT COUNT(*) FROM journal_entry) AS entries,
                               (SELECT COUNT(*) FROM journal_line) AS lines""")
                .query((rs, rowNum) -> new SizeRow(rs.getInt("entries"), rs.getInt("lines")))
                .single();

        List<ConsoleViews.TrialBalanceCurrency> totals = jdbc.sql(
                        """
                        SELECT currency,
                               COALESCE(SUM(amount_minor) FILTER (WHERE direction = 'DEBIT'), 0) AS debit_total,
                               COALESCE(SUM(amount_minor) FILTER (WHERE direction = 'CREDIT'), 0) AS credit_total
                        FROM journal_line
                        GROUP BY currency
                        ORDER BY currency""")
                .query((rs, rowNum) -> {
                    long debit = rs.getLong("debit_total");
                    long credit = rs.getLong("credit_total");
                    return new ConsoleViews.TrialBalanceCurrency(
                            rs.getString("currency"), debit, credit, debit - credit);
                })
                .list();

        // 空凭证（零分录）两边都是 0，不报不平：它的问题是「单据金额对不上 0」，
        // 由逐笔巡检的 AMOUNT_MISMATCH 与孤儿扫描负责，这里只回答算术自洽
        List<ConsoleViews.TrialBalanceImbalance> imbalances = jdbc.sql(
                        """
                        SELECT je.entry_no, je.occurred_at,
                               COALESCE(MIN(jl.currency), '') AS currency,
                               COALESCE(SUM(jl.amount_minor) FILTER (WHERE jl.direction = 'DEBIT'), 0) AS debit_total,
                               COALESCE(SUM(jl.amount_minor) FILTER (WHERE jl.direction = 'CREDIT'), 0) AS credit_total
                        FROM journal_entry je
                        LEFT JOIN journal_line jl ON jl.entry_no = je.entry_no
                        GROUP BY je.entry_no, je.occurred_at
                        HAVING COALESCE(SUM(jl.amount_minor) FILTER (WHERE jl.direction = 'DEBIT'), 0)
                            <> COALESCE(SUM(jl.amount_minor) FILTER (WHERE jl.direction = 'CREDIT'), 0)
                        ORDER BY je.occurred_at DESC
                        LIMIT :limit""")
                .param("limit", limit)
                .query((rs, rowNum) -> new ConsoleViews.TrialBalanceImbalance(
                        rs.getString("entry_no"),
                        rs.getString("currency"),
                        rs.getLong("debit_total"),
                        rs.getLong("credit_total"),
                        rs.getTimestamp("occurred_at").toInstant()))
                .list();

        long imbalanced = jdbc.sql(
                        """
                        SELECT COUNT(*) FROM (
                            SELECT je.entry_no
                            FROM journal_entry je
                            LEFT JOIN journal_line jl ON jl.entry_no = je.entry_no
                            GROUP BY je.entry_no
                            HAVING COALESCE(SUM(jl.amount_minor) FILTER (WHERE jl.direction = 'DEBIT'), 0)
                                <> COALESCE(SUM(jl.amount_minor) FILTER (WHERE jl.direction = 'CREDIT'), 0)
                        ) imbalanced""")
                .query(Long.class)
                .single();

        // 科目净额就是余额：1101 借方累计 - 贷方累计 = 应收未结算，2201 反之 = 应付商户
        List<ConsoleViews.TrialBalanceAccount> accounts = jdbc.sql(
                        """
                        SELECT account_code, currency,
                               COALESCE(SUM(amount_minor) FILTER (WHERE direction = 'DEBIT'), 0) AS debit_total,
                               COALESCE(SUM(amount_minor) FILTER (WHERE direction = 'CREDIT'), 0) AS credit_total
                        FROM journal_line
                        GROUP BY account_code, currency
                        ORDER BY account_code, currency""")
                .query((rs, rowNum) -> {
                    String code = rs.getString("account_code");
                    long debit = rs.getLong("debit_total");
                    long credit = rs.getLong("credit_total");
                    return new ConsoleViews.TrialBalanceAccount(
                            code, accountName(code), rs.getString("currency"), debit, credit, debit - credit);
                })
                .list();

        return new ConsoleViews.LedgerTrialBalanceView(
                size.entries(), size.lines(), totals, imbalanced, imbalances, accounts);
    }

    /**
     * 商户待结算净额（ADR 0091）：账本没有商户维度，商户由凭证号反查业务单获得。
     *
     * <p>只取 {@code 2201} 一条分录链（每张凭证在该科目恰好一行，不会重复计数），按「是支付凭证
     * 还是退款凭证」区分收款与退款，而不是看借贷方向——方向是记账细节，单据种类才是业务语义。
     * 退款链走 {@code refund_order → payment_order}：退款单没有 {@code merchant_id}，也不该有。
     *
     * <p>业务单不存在的孤儿凭证 {@code merchant_id} 为 null，直接排除：它归不了商户，由
     * {@code ORPHAN_ENTRY}（ADR 0089）报出。所以各行净额之和可能小于全表 {@code 2201} 净额。
     *
     * <p>人工补账与它的红冲也在里面（ADR 0125 决策 6）：补账凭证记的同样是 {@code 2201} 的钱，
     * 漏掉它们会让商户净额比账本少一笔，而巡检那边已经认了这笔。归属不看单号前缀、靠 join 业务表命中
     * 判断——人工凭证的单号既可能是支付单也可能是退款单，单号格式不是类型的事实来源。
     * 红冲靠「{@code 2201} 借贷方向」自然相抵，不需要额外的排除条件。
     *
     * <p>一次扫描后在内存里计数并截断 {@code limit}：商户 × 币种的行数很小，比再跑一遍同样的
     * 全表聚合去数商户更省。
     */
    /**
     * 商户名；不存在返回空。结算批次列表要显示「欠的是谁」，但商户名不是批次的属性，
     * 因此不落库也不由结算仓储返回（ADR 0092）。
     */
    public java.util.Optional<String> merchantName(String merchantId) {
        if (merchantId == null || merchantId.isBlank()) {
            return java.util.Optional.empty();
        }
        return jdbc.sql("SELECT name FROM merchant WHERE id = :id")
                .param("id", merchantId)
                .query(String.class)
                .optional();
    }

    public ConsoleViews.MerchantBalanceView merchantBalances(int limit) {
        int settleOffset = SettlementPosting.PAYOUT_ENTRY_PREFIX.length() + 1;
        int unsettleOffset = SettlementPosting.REVERSAL_ENTRY_PREFIX.length() + 1;
        String manualReversalPrefix = PaymentPosting.REVERSAL_ENTRY_PREFIX + PaymentPosting.MANUAL_ENTRY_PREFIX;
        List<ConsoleViews.MerchantBalanceRow> all = jdbc.sql(
                        """
                        WITH tagged AS (
                            SELECT je.entry_no,
                                   jl.currency,
                                   jl.amount_minor,
                                   jl.direction,
                                   CASE WHEN je.entry_no LIKE '%8$s%%' THEN 'MANUAL'
                                        WHEN je.entry_no LIKE '%9$s%%' THEN 'MANUAL_REVERSAL'
                                        WHEN je.entry_no LIKE '%1$s%%' THEN 'PAYMENT'
                                        WHEN je.entry_no LIKE '%2$s%%' THEN 'REFUND'
                                        WHEN je.entry_no LIKE '%6$s%%' THEN 'UNSETTLE'
                                        ELSE 'SETTLE' END AS kind,
                                   -- 业务凭证的主题单号直接读列（ADR 0128）：人工补账可能有 #2、#3，
                                   -- 再用 substring 反解会得到 PO-X#2 这种拼不回去的假单号
                                   CASE WHEN je.entry_no LIKE '%6$s%%' THEN substring(je.entry_no FROM %7$d)
                                        WHEN je.entry_no LIKE '%3$s%%' THEN substring(je.entry_no FROM %4$d)
                                        ELSE COALESCE(je.subject_no,
                                                      -- 兜底：手工导入或迁移期漏填时仍要能归集，剥掉全部前缀与 #n 序号
                                                      split_part(regexp_replace(je.entry_no,
                                                          '^(JE-REVERSAL-)*(JE-PAY-|JE-REFUND-|JE-MANUAL-)', ''), '#', 1))
                                        END AS ref_id
                            FROM journal_entry je
                            JOIN journal_line jl ON jl.entry_no = je.entry_no
                            WHERE jl.account_code = '%5$s'
                              AND (je.entry_no LIKE '%1$s%%' OR je.entry_no LIKE '%2$s%%'
                                   OR je.entry_no LIKE '%3$s%%' OR je.entry_no LIKE '%6$s%%'
                                   OR je.entry_no LIKE '%8$s%%' OR je.entry_no LIKE '%9$s%%')
                        ),
                        attributed AS (
                            SELECT t.entry_no, t.currency, t.kind, t.direction,
                                   -- 2201 是负债类：贷方增加应付商户，借方减少；一个符号表达式覆盖四类凭证
                                   CASE WHEN t.direction = 'CREDIT' THEN t.amount_minor
                                        ELSE -t.amount_minor END AS signed,
                                   COALESCE(po.merchant_id, rp.merchant_id, sb.merchant_id) AS merchant_id,
                                   po.id IS NOT NULL AS payment_side,
                                   ro.id IS NOT NULL AS refund_side
                            FROM tagged t
                            -- 人工与红冲凭证的单号既可能是支付单也可能是退款单，靠 join 命中判断归属，
                            -- 不看前缀：单据类型的唯一事实在业务表里（ADR 0125 决策 6）
                            LEFT JOIN payment_order po ON po.id = t.ref_id
                            LEFT JOIN refund_order ro ON ro.id = t.ref_id
                            LEFT JOIN payment_order rp ON rp.id = ro.payment_order_id
                            -- 出账与冲红共用 settlement_batch：ref_id 都是批次号，靠 kind 决定加减
                            LEFT JOIN settlement_batch sb ON t.kind IN ('SETTLE', 'UNSETTLE') AND sb.id = t.ref_id
                        ),
                        rolled AS (
                            SELECT a.merchant_id, m.name AS merchant_name, a.currency,
                                   COALESCE(SUM(a.signed) FILTER (
                                       WHERE a.kind IN ('PAYMENT', 'MANUAL', 'MANUAL_REVERSAL')
                                         AND a.payment_side), 0) AS paid_total,
                                   COALESCE(SUM(-a.signed) FILTER (
                                       WHERE a.kind IN ('REFUND', 'MANUAL', 'MANUAL_REVERSAL')
                                         AND a.refund_side), 0) AS refunded_total,
                                   -- 已出账按科目方向算：出账在 2201 借方、冲红在贷方，一个表达式自然相抵（ADR 0095）
                                   COALESCE(SUM(-a.signed) FILTER (
                                       WHERE a.kind IN ('SETTLE', 'UNSETTLE')), 0) AS settled_total,
                                   COUNT(DISTINCT a.entry_no) AS entry_count
                            FROM attributed a
                            LEFT JOIN merchant m ON m.id = a.merchant_id
                            WHERE a.merchant_id IS NOT NULL
                            GROUP BY a.merchant_id, m.name, a.currency
                        )
                        SELECT * FROM rolled
                        ORDER BY abs(paid_total - refunded_total - settled_total) DESC,
                                 merchant_id,
                                 currency"""
                                .formatted(
                                        PaymentPosting.PAYMENT_ENTRY_PREFIX,
                                        PaymentPosting.REFUND_ENTRY_PREFIX,
                                        SettlementPosting.PAYOUT_ENTRY_PREFIX,
                                        settleOffset,
                                        ChartOfAccounts.MERCHANT_PAYABLE.code(),
                                        SettlementPosting.REVERSAL_ENTRY_PREFIX,
                                        unsettleOffset,
                                        PaymentPosting.MANUAL_ENTRY_PREFIX,
                                        manualReversalPrefix))
                .query((rs, rowNum) -> {
                    long paid = rs.getLong("paid_total");
                    long refunded = rs.getLong("refunded_total");
                    long settled = rs.getLong("settled_total");
                    return new ConsoleViews.MerchantBalanceRow(
                            rs.getString("merchant_id"),
                            rs.getString("merchant_name"),
                            rs.getString("currency"),
                            paid,
                            refunded,
                            settled,
                            paid - refunded - settled,
                            rs.getInt("entry_count"));
                })
                .list();

        int checkedMerchants = (int) all.stream()
                .map(ConsoleViews.MerchantBalanceRow::merchantId)
                .distinct()
                .count();
        List<ConsoleViews.MerchantBalanceRow> rows = all.size() > limit ? all.subList(0, limit) : all;
        return new ConsoleViews.MerchantBalanceView(checkedMerchants, List.copyOf(rows));
    }

    /** 科目中文名从 {@link ChartOfAccounts} 取；未知编码返回 null，前端显示编码本身。 */
    private static String accountName(String accountCode) {
        if (ChartOfAccounts.CHANNEL_RECEIVABLE.code().equals(accountCode)) {
            return ChartOfAccounts.CHANNEL_RECEIVABLE.name();
        }
        if (ChartOfAccounts.MERCHANT_PAYABLE.code().equals(accountCode)) {
            return ChartOfAccounts.MERCHANT_PAYABLE.name();
        }
        return null;
    }

    /**
     * 支付链：退款不会抹掉支付凭证，因此三个「钱已收到」的状态都要查（ADR 0063）：
     * {@code SUCCEEDED}、部分退款后的 {@code PARTIALLY_REFUNDED}、全额退款后的 {@code REFUNDED}。
     * 只查前两种或只查 {@code SUCCEEDED} 都会漏掉退过款的单据，而退过款的单据恰恰最容易被人工动过。
     *
     * <p>凭证候选是集合而不是单个凭证号（ADR 0125 决策 1）：自动记账 `JE-PAY-`、人工补账 `JE-MANUAL-`、
     * 以及两者各自的红冲。人工补过账的单据在账上确实有钱，继续只认 `JE-PAY-` 会把它报成「凭证缺失」，
     * 与台账页的「已入账」直接矛盾。</p>
     */
    private LedgerScan paymentLedgerFindings(String merchantId, int limit) {
        StringBuilder where = new StringBuilder(" WHERE po.status IN ('SUCCEEDED', 'PARTIALLY_REFUNDED', 'REFUNDED')");
        Map<String, Object> params = new LinkedHashMap<>();
        if (merchantId != null) {
            // 尾随空格不能省：下面拼的是文本块，开头换行会被剥离，粘起来就成了 merchantIdGROUP
            where.append(" AND po.merchant_id = :merchantId ");
            params.put("merchantId", merchantId);
        }
        params.put("payPrefix", PaymentPosting.PAYMENT_ENTRY_PREFIX);
        params.put("manualPrefix", PaymentPosting.MANUAL_ENTRY_PREFIX);
        params.put("reversalPrefix", PaymentPosting.REVERSAL_ENTRY_PREFIX);
        params.put("reversalLike", PaymentPosting.REVERSAL_ENTRY_PREFIX + "%");
        params.put("manualSeq", PaymentPosting.MANUAL_ENTRY_SEQUENCE_SEPARATOR);
        params.put("limit", limit);
        List<ConsoleViews.LedgerIntegrityFinding> scanned = jdbc.sql(
                        """
                        SELECT po.id AS order_id, po.merchant_id, po.amount_minor, po.currency, po.created_at,
                               COUNT(DISTINCT je.entry_no) AS entry_count,
                               COALESCE(SUM(jl.amount_minor) FILTER (WHERE jl.direction = 'DEBIT'), 0) AS debit_total,
                               COALESCE(SUM(jl.amount_minor) FILTER (WHERE jl.direction = 'CREDIT'), 0) AS credit_total,
                               COALESCE(SUM(jl.amount_minor) FILTER (
                                   WHERE jl.direction = 'DEBIT' AND je.entry_no NOT LIKE :reversalLike), 0) AS own_debit,
                               COALESCE(SUM(jl.amount_minor) FILTER (
                                   WHERE jl.direction = 'DEBIT' AND je.entry_no LIKE :reversalLike), 0) AS reversal_debit,
                               -- 双记判定要把自动链与人工链拆开算（ADR 0130 决策 2）：own_debit 是两条链之和，
                               -- 减掉人工链剩下的才是自动链。manual_entry_no 交给前端做红冲入口
                               COALESCE(SUM(jl.amount_minor) FILTER (
                                   WHERE jl.direction = 'DEBIT' AND je.entry_no NOT LIKE :reversalLike
                                     AND (je.entry_no = :manualPrefix || po.id
                                          OR je.entry_no LIKE :manualPrefix || po.id || :manualSeq || '%')), 0) AS manual_debit,
                               COALESCE(SUM(jl.amount_minor) FILTER (
                                   WHERE jl.direction = 'DEBIT' AND je.entry_no LIKE :reversalLike
                                     AND (je.entry_no = :reversalPrefix || :manualPrefix || po.id
                                          OR je.entry_no LIKE :reversalPrefix || :manualPrefix || po.id || :manualSeq || '%')), 0) AS manual_reversal_debit,
                               MIN(je.entry_no) FILTER (
                                   WHERE je.entry_no NOT LIKE :reversalLike
                                     AND (je.entry_no = :manualPrefix || po.id
                                          OR je.entry_no LIKE :manualPrefix || po.id || :manualSeq || '%')) AS manual_entry_no,
                               -- 该单涉及的凭证号，供页面展开下钻（ADR 0131）
                               STRING_AGG(DISTINCT je.entry_no, ',' ORDER BY je.entry_no) AS entry_nos
                        FROM payment_order po
                        LEFT JOIN journal_entry je
                               ON (je.entry_no IN (:payPrefix || po.id, :reversalPrefix || :payPrefix || po.id)
                                   -- 人工链可能有 #2、#3（ADR 0128）：用 # 当边界，PO-1 不会误命中 PO-10
                                   OR je.entry_no = :manualPrefix || po.id
                                   OR je.entry_no LIKE :manualPrefix || po.id || :manualSeq || '%'
                                   OR je.entry_no = :reversalPrefix || :manualPrefix || po.id
                                   OR je.entry_no LIKE :reversalPrefix || :manualPrefix || po.id || :manualSeq || '%')
                        LEFT JOIN journal_line jl ON jl.entry_no = je.entry_no
                        """
                                + where
                                + """
                                GROUP BY po.id, po.merchant_id, po.amount_minor, po.currency, po.created_at
                                ORDER BY po.created_at DESC LIMIT :limit""")
                .params(params)
                .query((rs, rowNum) -> {
                    long expected = rs.getLong("amount_minor");
                    long debit = rs.getLong("debit_total");
                    long credit = rs.getLong("credit_total");
                    long ownDebit = rs.getLong("own_debit");
                    long manualDebit = rs.getLong("manual_debit");
                    long manualNet = manualDebit - rs.getLong("manual_reversal_debit");
                    long autoNet = ownDebit - manualDebit;
                    long netDebit = ownDebit - rs.getLong("reversal_debit");
                    boolean reversed = rs.getLong("reversal_debit") > 0;
                    String issue = ledgerIssue(
                            rs.getInt("entry_count") > 0,
                            debit,
                            credit,
                            autoNet,
                            manualNet,
                            netDebit,
                            reversed,
                            expected);
                    // 只有重复入账才交出「多余那张」：其余差异类型的多余凭证不是一个凭证号能表达的（ADR 0130 决策 5）
                    String redundant =
                            LedgerIntegrityIssue.DUPLICATE_ENTRY.name().equals(issue)
                                    ? rs.getString("manual_entry_no")
                                    : null;
                    return issue == null
                            ? null
                            : new ConsoleViews.LedgerIntegrityFinding(
                                    "PAYMENT",
                                    rs.getString("order_id"),
                                    rs.getString("merchant_id"),
                                    expected,
                                    netDebit,
                                    rs.getString("currency"),
                                    issue,
                                    null,
                                    redundant,
                                    splitEntryNos(rs.getString("entry_nos")),
                                    rs.getTimestamp("created_at").toInstant());
                })
                .list();
        List<ConsoleViews.LedgerIntegrityFinding> findings =
                scanned.stream().filter(Objects::nonNull).toList();
        return new LedgerScan(findings, scanned.size());
    }

    /**
     * 退款链：退款单本身不存商户，沿 {@code payment_order_id} 继承，与账单商户口径一致（ADR 0037）。
     * 凭证候选同支付链（ADR 0125 决策 1）：`JE-REFUND-` / `JE-MANUAL-` / 各自红冲。
     */
    private LedgerScan refundLedgerFindings(String merchantId, int limit) {
        StringBuilder where = new StringBuilder(" WHERE ro.status = 'SUCCEEDED'");
        Map<String, Object> params = new LinkedHashMap<>();
        if (merchantId != null) {
            // 尾随空格不能省：下面拼的是文本块，开头换行会被剥离，粘起来就成了 merchantIdGROUP
            where.append(" AND po.merchant_id = :merchantId ");
            params.put("merchantId", merchantId);
        }
        params.put("refundPrefix", PaymentPosting.REFUND_ENTRY_PREFIX);
        params.put("manualPrefix", PaymentPosting.MANUAL_ENTRY_PREFIX);
        params.put("reversalPrefix", PaymentPosting.REVERSAL_ENTRY_PREFIX);
        params.put("reversalLike", PaymentPosting.REVERSAL_ENTRY_PREFIX + "%");
        params.put("manualSeq", PaymentPosting.MANUAL_ENTRY_SEQUENCE_SEPARATOR);
        params.put("limit", limit);
        List<ConsoleViews.LedgerIntegrityFinding> scanned = jdbc.sql(
                        """
                        SELECT ro.id AS order_id, po.merchant_id, ro.amount_minor, ro.currency, ro.created_at,
                               COUNT(DISTINCT je.entry_no) AS entry_count,
                               COALESCE(SUM(jl.amount_minor) FILTER (WHERE jl.direction = 'DEBIT'), 0) AS debit_total,
                               COALESCE(SUM(jl.amount_minor) FILTER (WHERE jl.direction = 'CREDIT'), 0) AS credit_total,
                               COALESCE(SUM(jl.amount_minor) FILTER (
                                   WHERE jl.direction = 'DEBIT' AND je.entry_no NOT LIKE :reversalLike), 0) AS own_debit,
                               COALESCE(SUM(jl.amount_minor) FILTER (
                                   WHERE jl.direction = 'DEBIT' AND je.entry_no LIKE :reversalLike), 0) AS reversal_debit,
                               -- 双记判定要把自动链与人工链拆开算（ADR 0130 决策 2）：own_debit 是两条链之和，
                               -- 减掉人工链剩下的才是自动链。manual_entry_no 交给前端做红冲入口
                               COALESCE(SUM(jl.amount_minor) FILTER (
                                   WHERE jl.direction = 'DEBIT' AND je.entry_no NOT LIKE :reversalLike
                                     AND (je.entry_no = :manualPrefix || ro.id
                                          OR je.entry_no LIKE :manualPrefix || ro.id || :manualSeq || '%')), 0) AS manual_debit,
                               COALESCE(SUM(jl.amount_minor) FILTER (
                                   WHERE jl.direction = 'DEBIT' AND je.entry_no LIKE :reversalLike
                                     AND (je.entry_no = :reversalPrefix || :manualPrefix || ro.id
                                          OR je.entry_no LIKE :reversalPrefix || :manualPrefix || ro.id || :manualSeq || '%')), 0) AS manual_reversal_debit,
                               MIN(je.entry_no) FILTER (
                                   WHERE je.entry_no NOT LIKE :reversalLike
                                     AND (je.entry_no = :manualPrefix || ro.id
                                          OR je.entry_no LIKE :manualPrefix || ro.id || :manualSeq || '%')) AS manual_entry_no,
                               -- 该单涉及的凭证号，供页面展开下钻（ADR 0131）
                               STRING_AGG(DISTINCT je.entry_no, ',' ORDER BY je.entry_no) AS entry_nos
                        FROM refund_order ro
                        JOIN payment_order po ON po.id = ro.payment_order_id
                        LEFT JOIN journal_entry je
                               ON (je.entry_no IN (:refundPrefix || ro.id, :reversalPrefix || :refundPrefix || ro.id)
                                   OR je.entry_no = :manualPrefix || ro.id
                                   OR je.entry_no LIKE :manualPrefix || ro.id || :manualSeq || '%'
                                   OR je.entry_no = :reversalPrefix || :manualPrefix || ro.id
                                   OR je.entry_no LIKE :reversalPrefix || :manualPrefix || ro.id || :manualSeq || '%')
                        LEFT JOIN journal_line jl ON jl.entry_no = je.entry_no
                        """
                                + where
                                + """
                                GROUP BY ro.id, ro.amount_minor, ro.currency, ro.created_at, po.merchant_id
                                ORDER BY ro.created_at DESC LIMIT :limit""")
                .params(params)
                .query((rs, rowNum) -> {
                    long expected = rs.getLong("amount_minor");
                    long debit = rs.getLong("debit_total");
                    long credit = rs.getLong("credit_total");
                    long ownDebit = rs.getLong("own_debit");
                    long manualDebit = rs.getLong("manual_debit");
                    long manualNet = manualDebit - rs.getLong("manual_reversal_debit");
                    long autoNet = ownDebit - manualDebit;
                    long netDebit = ownDebit - rs.getLong("reversal_debit");
                    boolean reversed = rs.getLong("reversal_debit") > 0;
                    String issue = ledgerIssue(
                            rs.getInt("entry_count") > 0,
                            debit,
                            credit,
                            autoNet,
                            manualNet,
                            netDebit,
                            reversed,
                            expected);
                    // 只有重复入账才交出「多余那张」：其余差异类型的多余凭证不是一个凭证号能表达的（ADR 0130 决策 5）
                    String redundant =
                            LedgerIntegrityIssue.DUPLICATE_ENTRY.name().equals(issue)
                                    ? rs.getString("manual_entry_no")
                                    : null;
                    return issue == null
                            ? null
                            : new ConsoleViews.LedgerIntegrityFinding(
                                    "REFUND",
                                    rs.getString("order_id"),
                                    rs.getString("merchant_id"),
                                    expected,
                                    netDebit,
                                    rs.getString("currency"),
                                    issue,
                                    null,
                                    redundant,
                                    splitEntryNos(rs.getString("entry_nos")),
                                    rs.getTimestamp("created_at").toInstant());
                })
                .list();
        List<ConsoleViews.LedgerIntegrityFinding> findings =
                scanned.stream().filter(Objects::nonNull).toList();
        return new LedgerScan(findings, scanned.size());
    }

    /**
     * 结算链（ADR 0094、ADR 0095）：已出账/已冲红批次与它的 {@code JE-SETTLE-<批次号>} 凭证比对，
     * 已冲红的再比一次 {@code JE-UNSETTLE-<批次号>} 反向凭证。
     *
     * <p><b>只看净额大于 0 的批次</b>：净额为零的批次按设计不产生凭证（ADR 0093 决策 5），
     * 把它们纳入巡检会把「按规矩没凭证」报成「凭证缺失」。{@code DRAFT} / {@code CONFIRMED} 还没动钱，也不看。
     * {@code REVERSED} 必须在内：冲红只新增反向凭证，原结算凭证仍在账上，仍要逐笔对得上。</p>
     *
     * <p>应记金额取批次净额（{@code paid - refunded}）而不是 {@code 2201} 余额差：出账凭证的借方就是净额，
     * 拿余额差比会把同商户其他期间的凭证混进来。凭证侧仍按借方合计对齐，与支付/退款两链同口径。</p>
     */
    private LedgerScan settlementLedgerFindings(String merchantId, int limit) {
        // 行尾空格不能省：下面拼的是以换行开头的文本块，空格省掉会粘成 )GROUP BY
        StringBuilder where = new StringBuilder(
                " WHERE sb.status IN ('SETTLED', 'REVERSED') AND sb.paid_minor - sb.refunded_minor > 0 ");
        Map<String, Object> params = new LinkedHashMap<>();
        if (merchantId != null) {
            // 尾随空格不能省：下面拼的是文本块，开头换行会被剥离，粘起来就成了 merchantIdGROUP
            where.append(" AND sb.merchant_id = :merchantId ");
            params.put("merchantId", merchantId);
        }
        params.put("limit", limit);

        int checked = jdbc.sql("SELECT COUNT(*) FROM settlement_batch sb" + where)
                .params(params)
                .query(Integer.class)
                .single();

        List<ConsoleViews.LedgerIntegrityFinding> scanned = jdbc.sql(
                        """
                        SELECT sb.id AS order_id, sb.merchant_id,
                               sb.paid_minor - sb.refunded_minor AS expected_minor,
                               sb.currency, sb.settled_at,
                               je.entry_no,
                               COALESCE(SUM(jl.amount_minor) FILTER (WHERE jl.direction = 'DEBIT'), 0) AS debit_total,
                               COALESCE(SUM(jl.amount_minor) FILTER (WHERE jl.direction = 'CREDIT'), 0) AS credit_total,
                               STRING_AGG(DISTINCT je.entry_no, ',' ORDER BY je.entry_no) AS entry_nos
                        FROM settlement_batch sb
                        LEFT JOIN journal_entry je ON je.entry_no = sb.journal_entry_no
                        LEFT JOIN journal_line jl ON jl.entry_no = je.entry_no
                        """
                                + where
                                + """
                        GROUP BY sb.id, sb.merchant_id, sb.paid_minor, sb.refunded_minor, sb.currency, sb.settled_at,
                                 je.entry_no
                        ORDER BY sb.settled_at DESC
                        LIMIT :limit""")
                .params(params)
                .query((rs, rowNum) -> {
                    long expected = rs.getLong("expected_minor");
                    long debit = rs.getLong("debit_total");
                    long credit = rs.getLong("credit_total");
                    boolean present = rs.getString("entry_no") != null;
                    String issue = ledgerIssue(present, debit, credit, expected);
                    return issue == null
                            ? null
                            : new ConsoleViews.LedgerIntegrityFinding(
                                    "SETTLEMENT",
                                    rs.getString("order_id"),
                                    rs.getString("merchant_id"),
                                    expected,
                                    debit,
                                    rs.getString("currency"),
                                    issue,
                                    null,
                                    null,
                                    splitEntryNos(rs.getString("entry_nos")),
                                    rs.getTimestamp("settled_at").toInstant());
                })
                .list();

        List<ConsoleViews.LedgerIntegrityFinding> findings = new ArrayList<>();
        scanned.stream().filter(Objects::nonNull).forEach(findings::add);
        findings.addAll(settlementReversalFindings(merchantId, limit));
        findings.addAll(settledWithDiffFindings(merchantId, limit));
        return new LedgerScan(findings, checked);
    }

    /**
     * 已出账但期间还有未闭合对账差异（ADR 0098）：出账闸门（ADR 0097）只管出账那一刻，
     * 之后补跑对账、渠道流水晚到冒出来的差异没有任何地方会提，钱却已经在商户手里。
     *
     * <p>只看 {@code SETTLED}：{@code REVERSED} 的钱已冲回，再报是长期消不掉的噪音；
     * {@code DRAFT}/{@code CONFIRMED} 还没动钱，闸门会拦。区间与币种口径和闸门一字不差——
     * 两处不一致会出现「闸门放行的批次被巡检报出来」，运营会先怀疑工具再怀疑账。</p>
     *
     * <p>差异数用 {@code LATERAL} 现算：它是时点数据，落进批次表立刻过期。</p>
     */
    private List<ConsoleViews.LedgerIntegrityFinding> settledWithDiffFindings(String merchantId, int limit) {
        StringBuilder where = new StringBuilder(" WHERE sb.status = 'SETTLED'");
        Map<String, Object> params = new LinkedHashMap<>();
        if (merchantId != null) {
            // 尾随空格不能省：下面拼的是文本块，开头换行会被剥离，粘起来就成了 merchantIdGROUP
            where.append(" AND sb.merchant_id = :merchantId ");
            params.put("merchantId", merchantId);
        }
        params.put("limit", limit);

        return jdbc.sql(
                        """
                        SELECT sb.id AS order_id, sb.merchant_id, sb.currency, sb.settled_at,
                               sb.paid_minor - sb.refunded_minor AS expected_minor,
                               COALESCE(SUM(jl.amount_minor) FILTER (WHERE jl.direction = 'DEBIT'), 0) AS debit_total,
                               d.open_tickets, d.diff_types,
                               -- 这一行背后只有批次的那张出账凭证，聚合成一列与其它支保持同形（ADR 0131）
                               STRING_AGG(DISTINCT je.entry_no, ',' ORDER BY je.entry_no) AS entry_nos
                        FROM settlement_batch sb
                        JOIN LATERAL (
                            SELECT count(*) AS open_tickets,
                                   string_agg(DISTINCT t.diff_type, ',' ORDER BY t.diff_type) AS diff_types
                            FROM recon_diff_ticket t
                            JOIN recon_item i ON i.id = t.recon_item_id
                            JOIN recon_batch b ON b.id = t.batch_id
                            WHERE t.status = 'OPEN'
                              AND i.merchant_id = sb.merchant_id
                              AND (i.currency IS NULL OR i.currency = sb.currency)
                              AND b.biz_date >= sb.period_start AND b.biz_date < sb.period_end
                        ) d ON d.open_tickets > 0
                        LEFT JOIN journal_entry je ON je.entry_no = sb.journal_entry_no
                        LEFT JOIN journal_line jl ON jl.entry_no = je.entry_no
                        """
                                + where
                                + """
                        GROUP BY sb.id, sb.merchant_id, sb.currency, sb.settled_at,
                                 sb.paid_minor, sb.refunded_minor, d.open_tickets, d.diff_types
                        ORDER BY sb.settled_at DESC
                        LIMIT :limit""")
                .params(params)
                .query((rs, rowNum) -> new ConsoleViews.LedgerIntegrityFinding(
                        "SETTLEMENT",
                        rs.getString("order_id"),
                        rs.getString("merchant_id"),
                        rs.getLong("expected_minor"),
                        rs.getLong("debit_total"),
                        rs.getString("currency"),
                        LedgerIntegrityIssue.SETTLED_WITH_DIFFS.name(),
                        rs.getInt("open_tickets") + " 条未闭合差异（" + rs.getString("diff_types") + "）",
                        // 结算没有人工补账路径，不存在「同一批被记两次」（ADR 0130 决策 4）
                        null,
                        splitEntryNos(rs.getString("entry_nos")),
                        rs.getTimestamp("settled_at").toInstant()))
                .list();
    }

    /**
     * 冲红凭证与批次净额的比对（ADR 0095）：反向凭证同样是动钱的凭证，金额被漏记、写错都要报出来。
     *
     * <p>没有反向凭证的 {@code REVERSED} 批次（净额为零，本来就没有凭证可反向）不进扫描——
     * 「按规矩没凭证」不该报成「凭证缺失」。</p>
     */
    private List<ConsoleViews.LedgerIntegrityFinding> settlementReversalFindings(String merchantId, int limit) {
        StringBuilder where = new StringBuilder(" WHERE sb.status = 'REVERSED' AND sb.reversal_entry_no IS NOT NULL ");
        Map<String, Object> params = new LinkedHashMap<>();
        if (merchantId != null) {
            where.append(" AND sb.merchant_id = :merchantId ");
            params.put("merchantId", merchantId);
        }
        params.put("limit", limit);

        List<ConsoleViews.LedgerIntegrityFinding> scanned = jdbc.sql(
                        """
                        SELECT sb.id AS order_id, sb.merchant_id,
                               sb.paid_minor - sb.refunded_minor AS expected_minor,
                               sb.currency, sb.reversed_at, sb.reversal_entry_no,
                               je.entry_no,
                               COALESCE(SUM(jl.amount_minor) FILTER (WHERE jl.direction = 'DEBIT'), 0) AS debit_total,
                               COALESCE(SUM(jl.amount_minor) FILTER (WHERE jl.direction = 'CREDIT'), 0) AS credit_total,
                               STRING_AGG(DISTINCT je.entry_no, ',' ORDER BY je.entry_no) AS entry_nos
                        FROM settlement_batch sb
                        LEFT JOIN journal_entry je ON je.entry_no = sb.reversal_entry_no
                        LEFT JOIN journal_line jl ON jl.entry_no = je.entry_no
                        """
                                + where
                                + """
                        GROUP BY sb.id, sb.merchant_id, sb.paid_minor, sb.refunded_minor, sb.currency, sb.reversed_at,
                                 sb.reversal_entry_no, je.entry_no
                        ORDER BY sb.reversed_at DESC
                        LIMIT :limit""")
                .params(params)
                .query((rs, rowNum) -> {
                    long expected = rs.getLong("expected_minor");
                    long debit = rs.getLong("debit_total");
                    long credit = rs.getLong("credit_total");
                    boolean present = rs.getString("entry_no") != null;
                    String issue = ledgerIssue(present, debit, credit, expected);
                    return issue == null
                            ? null
                            : new ConsoleViews.LedgerIntegrityFinding(
                                    "SETTLEMENT",
                                    rs.getString("order_id"),
                                    rs.getString("merchant_id"),
                                    expected,
                                    debit,
                                    rs.getString("currency"),
                                    issue,
                                    null,
                                    null,
                                    splitEntryNos(rs.getString("entry_nos")),
                                    rs.getTimestamp("reversed_at").toInstant());
                })
                .list();
        return scanned.stream().filter(Objects::nonNull).toList();
    }

    /**
     * 孤儿凭证（ADR 0089、0129）：与前两条链方向相反——从 {@code journal_entry} 出发，用凭证号前缀剥出单号，
     * {@code LEFT JOIN} 业务单，业务单不存在即孤儿（钱记了，单没了）。
     *
     * <p>六支：支付、退款、结算出账、结算冲红（ADR 0095）、人工补账与业务红冲（ADR 0129）。
     * 人工补账支的单号取 {@code subject_no}，不能用 {@code substring} 剥凭证号——重新补账的 {@code #n}
     * 后缀会剥出 {@code PO-1#2} 这种假单号，join 必然落空；并按单归集，同一单多张凭证只报一行。
     * 红冲支只判「原凭证在不在」，不继承原凭证的孤儿判定，否则同一件事会报两行。
     *
     * <p>前缀偏移量由 {@link PaymentPosting} / {@link SettlementPosting} 的常量算出后用 {@code formatted}
     * 填进 SQL：它是代码常量不是用户输入，
     * 而把偏移量做成绑定参数会让 PostgreSQL 在 {@code substring} 位置推断不出参数类型。**不要用字符串
     * {@code +} 拼接**——text block 会吃掉行尾空格，{@code FROM } 与数字粘成 {@code FROM8} 直接语法错。
     *
     * <p>凭证没有 {@code merchant_id}，孤儿无法归属到任何商户：传入商户时直接返回空，
     * 绝不把全平台的孤儿塞进某个商户的视图（ADR 0089 决策 4）。
     */
    private LedgerScan orphanEntryFindings(String merchantId, int limit) {
        if (merchantId != null) {
            return new LedgerScan(List.of(), 0);
        }
        String payPrefix = PaymentPosting.PAYMENT_ENTRY_PREFIX;
        String refundPrefix = PaymentPosting.REFUND_ENTRY_PREFIX;
        String settlePrefix = SettlementPosting.PAYOUT_ENTRY_PREFIX;
        int payOffset = payPrefix.length() + 1;
        int refundOffset = refundPrefix.length() + 1;
        int settleOffset = settlePrefix.length() + 1;
        int unsettleOffset = SettlementPosting.REVERSAL_ENTRY_PREFIX.length() + 1;
        int manualOffset = PaymentPosting.MANUAL_ENTRY_PREFIX.length() + 1;
        int reversalOffset = PaymentPosting.REVERSAL_ENTRY_PREFIX.length() + 1;
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("payLike", payPrefix + "%");
        params.put("refundLike", refundPrefix + "%");
        params.put("limit", limit);

        params.put("settleLike", SettlementPosting.PAYOUT_ENTRY_PREFIX + "%");
        params.put("unsettleLike", SettlementPosting.REVERSAL_ENTRY_PREFIX + "%");
        params.put("manualLike", PaymentPosting.MANUAL_ENTRY_PREFIX + "%");
        params.put("reversalLike", PaymentPosting.REVERSAL_ENTRY_PREFIX + "%");

        // extra 是人工补账与业务红冲（ADR 0129）：它们同样是孤儿扫描看过的凭证，
        // 漏计会让 checkedEntries 少报，巡检页显示「扫了 N 张」而实际扫得更多
        record EntryCount(int pay, int refund, int settle, int extra) {}
        EntryCount checked = jdbc.sql(
                        """
                        SELECT COUNT(*) FILTER (WHERE entry_no LIKE :payLike) AS pay_count,
                               COUNT(*) FILTER (WHERE entry_no LIKE :refundLike) AS refund_count,
                               COUNT(*) FILTER (WHERE entry_no LIKE :settleLike OR entry_no LIKE :unsettleLike)
                                   AS settle_count,
                               COUNT(*) FILTER (WHERE entry_no LIKE :manualLike OR entry_no LIKE :reversalLike)
                                   AS extra_count
                        FROM journal_entry""")
                .params(params)
                .query((rs, rowNum) -> new EntryCount(
                        rs.getInt("pay_count"),
                        rs.getInt("refund_count"),
                        rs.getInt("settle_count"),
                        rs.getInt("extra_count")))
                .single();

        List<ConsoleViews.LedgerIntegrityFinding> findings = jdbc.sql(
                        """
                        SELECT orphan.order_type, orphan.order_id, orphan.debit_total, orphan.currency,
                               orphan.created_at, orphan.entry_nos
                        FROM (
                            SELECT 'PAYMENT' AS order_type,
                                   substring(je.entry_no FROM %1$d) AS order_id,
                                   COALESCE(SUM(jl.amount_minor) FILTER (WHERE jl.direction = 'DEBIT'), 0) AS debit_total,
                                   MIN(jl.currency) AS currency,
                                   je.created_at,
                                   STRING_AGG(DISTINCT je.entry_no, ',' ORDER BY je.entry_no) AS entry_nos
                            FROM journal_entry je
                            LEFT JOIN journal_line jl ON jl.entry_no = je.entry_no
                            LEFT JOIN payment_order po ON po.id = substring(je.entry_no FROM %1$d)
                            WHERE je.entry_no LIKE :payLike AND po.id IS NULL
                            GROUP BY je.entry_no, je.created_at
                            UNION ALL
                            SELECT 'REFUND' AS order_type,
                                   substring(je.entry_no FROM %2$d) AS order_id,
                                   COALESCE(SUM(jl.amount_minor) FILTER (WHERE jl.direction = 'DEBIT'), 0) AS debit_total,
                                   MIN(jl.currency) AS currency,
                                   je.created_at,
                                   STRING_AGG(DISTINCT je.entry_no, ',' ORDER BY je.entry_no) AS entry_nos
                            FROM journal_entry je
                            LEFT JOIN journal_line jl ON jl.entry_no = je.entry_no
                            LEFT JOIN refund_order ro ON ro.id = substring(je.entry_no FROM %2$d)
                            WHERE je.entry_no LIKE :refundLike AND ro.id IS NULL
                            GROUP BY je.entry_no, je.created_at
                            UNION ALL
                            -- 结算出账（ADR 0132）：批次号优先读 subject_no，列空时回退剥凭证号
                            SELECT 'SETTLEMENT' AS order_type,
                                   COALESCE(je.subject_no, substring(je.entry_no FROM %3$d)) AS order_id,
                                   COALESCE(SUM(jl.amount_minor) FILTER (WHERE jl.direction = 'DEBIT'), 0) AS debit_total,
                                   MIN(jl.currency) AS currency,
                                   je.created_at,
                                   STRING_AGG(DISTINCT je.entry_no, ',' ORDER BY je.entry_no) AS entry_nos
                            FROM journal_entry je
                            LEFT JOIN journal_line jl ON jl.entry_no = je.entry_no
                            LEFT JOIN settlement_batch sb
                                   ON sb.id = COALESCE(je.subject_no, substring(je.entry_no FROM %3$d))
                            WHERE je.entry_no LIKE :settleLike AND sb.id IS NULL
                            GROUP BY je.entry_no, je.created_at
                            UNION ALL
                            -- 冲红凭证（ADR 0095）：批次要认领这张凭证才算数，否则「有人手工塞了一张冲红」
                            -- 或「批次被删」都会留下一条没人解释的反向分录
                            SELECT 'SETTLEMENT' AS order_type,
                                   COALESCE(je.subject_no, substring(je.entry_no FROM %4$d)) AS order_id,
                                   COALESCE(SUM(jl.amount_minor) FILTER (WHERE jl.direction = 'DEBIT'), 0) AS debit_total,
                                   MIN(jl.currency) AS currency,
                                   je.created_at,
                                   STRING_AGG(DISTINCT je.entry_no, ',' ORDER BY je.entry_no) AS entry_nos
                            FROM journal_entry je
                            LEFT JOIN journal_line jl ON jl.entry_no = je.entry_no
                            LEFT JOIN settlement_batch sb
                                   ON sb.id = COALESCE(je.subject_no, substring(je.entry_no FROM %4$d))
                                  AND sb.reversal_entry_no = je.entry_no
                            WHERE je.entry_no LIKE :unsettleLike AND sb.id IS NULL
                            GROUP BY je.entry_no, je.created_at
                            UNION ALL
                            -- 人工补账凭证（ADR 0129）：单号取 subject_no，不能用 substring 剥凭证号——
                            -- 重新补账的 #n 后缀会让剥出单号变成 PO-1#2，join 必然落空、全部误报
                            SELECT 'MANUAL' AS order_type,
                                   COALESCE(je.subject_no, split_part(substring(je.entry_no FROM %5$d), '#', 1))
                                       AS order_id,
                                   COALESCE(SUM(jl.amount_minor) FILTER (WHERE jl.direction = 'DEBIT'), 0) AS debit_total,
                                   MIN(jl.currency) AS currency,
                                   MAX(je.created_at) AS created_at,
                                   -- 同一单多张补账凭证合成一行后，页面靠这一列还原「到底是哪几张」（ADR 0131）
                                   STRING_AGG(DISTINCT je.entry_no, ',' ORDER BY je.entry_no) AS entry_nos
                            FROM journal_entry je
                            LEFT JOIN journal_line jl ON jl.entry_no = je.entry_no
                            LEFT JOIN payment_order po
                                   ON po.id = COALESCE(je.subject_no, split_part(substring(je.entry_no FROM %5$d), '#', 1))
                            LEFT JOIN refund_order ro
                                   ON ro.id = COALESCE(je.subject_no, split_part(substring(je.entry_no FROM %5$d), '#', 1))
                            WHERE je.entry_no LIKE :manualLike AND po.id IS NULL AND ro.id IS NULL
                            -- 按单归集：同一单的三张补账凭证只报一行，处置动作只有一个
                            GROUP BY COALESCE(je.subject_no, split_part(substring(je.entry_no FROM %5$d), '#', 1))
                            UNION ALL
                            -- 无源红冲（ADR 0129）：红冲凭证号就是 JE-REVERSAL-<原凭证号>，原凭证不存在即孤儿。
                            -- 不继承原凭证的孤儿判定——原凭证若是孤儿，上面几支已经报过，再报一次是同一件事两行
                            SELECT 'REVERSAL' AS order_type,
                                   substring(je.entry_no FROM %6$d) AS order_id,
                                   COALESCE(SUM(jl.amount_minor) FILTER (WHERE jl.direction = 'DEBIT'), 0) AS debit_total,
                                   MIN(jl.currency) AS currency,
                                   je.created_at,
                                   STRING_AGG(DISTINCT je.entry_no, ',' ORDER BY je.entry_no) AS entry_nos
                            FROM journal_entry je
                            LEFT JOIN journal_line jl ON jl.entry_no = je.entry_no
                            LEFT JOIN journal_entry orig ON orig.entry_no = substring(je.entry_no FROM %6$d)
                            WHERE je.entry_no LIKE :reversalLike AND orig.entry_no IS NULL
                            GROUP BY je.entry_no, je.created_at
                        ) orphan
                        ORDER BY orphan.created_at DESC
                        LIMIT :limit"""
                                .formatted(
                                        payOffset,
                                        refundOffset,
                                        settleOffset,
                                        unsettleOffset,
                                        manualOffset,
                                        reversalOffset))
                .params(params)
                .query((rs, rowNum) -> new ConsoleViews.LedgerIntegrityFinding(
                        rs.getString("order_type"),
                        rs.getString("order_id"),
                        // 凭证没有商户，孤儿无法归属；应记金额为 0 表示「单据不存在」，
                        // 与 MISSING_ENTRY 的「应记 N / 借方 0」方向相反（ADR 0089 决策 6）
                        null,
                        0L,
                        rs.getLong("debit_total"),
                        rs.getString("currency"),
                        LedgerIntegrityIssue.ORPHAN_ENTRY.name(),
                        null,
                        // 孤儿连单都没有，谈不上「哪张重复」（ADR 0130 决策 5）
                        null,
                        splitEntryNos(rs.getString("entry_nos")),
                        rs.getTimestamp("created_at").toInstant()))
                .list();
        return new LedgerScan(findings, checked.pay() + checked.refund() + checked.settle() + checked.extra());
    }

    /**
     * 批量取凭证明细（ADR 0131）：巡检行展开时用，最多 {@link #MAX_ENTRY_LOOKUP} 张。
     *
     * <p>一次查完而不是逐张查：巡检一行通常涉及 2–3 张凭证，逐张会打成一串串行往返。
     * 分录按 {@code journal_line.id} 排序，同一张凭证内保持写入顺序（借在前、贷在后）。</p>
     *
     * <p>{@code reversible} 在这里算而不是交给前端：红冲接口只收人工凭证（ADR 0124 决策 1），
     * 同一条规则写两遍必然漂移。</p>
     */
    public ConsoleViews.LedgerEntryLookupView findLedgerEntries(List<String> entryNos) {
        if (entryNos.isEmpty()) {
            return new ConsoleViews.LedgerEntryLookupView(List.of());
        }
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("entryNos", entryNos);
        params.put("reversalPrefix", PaymentPosting.REVERSAL_ENTRY_PREFIX);

        Map<String, EntryAcc> accs = new LinkedHashMap<>();
        jdbc.sql(
                        """
                        SELECT je.entry_no, je.subject_no, je.occurred_at,
                               jl.account_code, jl.direction, jl.amount_minor, jl.currency,
                               EXISTS (SELECT 1 FROM journal_entry r
                                       WHERE r.entry_no = :reversalPrefix || je.entry_no) AS reversed
                        FROM journal_entry je
                        LEFT JOIN journal_line jl ON jl.entry_no = je.entry_no
                        WHERE je.entry_no IN (:entryNos)
                        ORDER BY je.entry_no, jl.id""")
                .params(params)
                .query((rs, rowNum) -> {
                    String entryNo = rs.getString("entry_no");
                    EntryAcc acc = accs.get(entryNo);
                    if (acc == null) {
                        acc = new EntryAcc(
                                entryNo,
                                rs.getString("subject_no"),
                                rs.getTimestamp("occurred_at").toInstant(),
                                rs.getBoolean("reversed"));
                        accs.put(entryNo, acc);
                    }
                    String accountCode = rs.getString("account_code");
                    if (accountCode != null) {
                        acc.add(new ConsoleViews.LedgerEntryLine(
                                accountCode,
                                accountName(accountCode),
                                rs.getString("direction"),
                                rs.getLong("amount_minor"),
                                rs.getString("currency")));
                    }
                    return entryNo;
                })
                .list();

        List<ConsoleViews.LedgerEntryDetail> details = new ArrayList<>();
        for (EntryAcc acc : accs.values()) {
            details.add(acc.toView());
        }
        return new ConsoleViews.LedgerEntryLookupView(List.copyOf(details));
    }

    /** 逐行累积一张凭证的头信息与分录，最后一次性折成不可变视图。 */
    private static final class EntryAcc {

        private final String entryNo;
        private final String subjectNo;
        private final Instant occurredAt;
        private final boolean reversed;
        private final List<ConsoleViews.LedgerEntryLine> lines = new ArrayList<>();

        private EntryAcc(String entryNo, String subjectNo, Instant occurredAt, boolean reversed) {
            this.entryNo = entryNo;
            this.subjectNo = subjectNo;
            this.occurredAt = occurredAt;
            this.reversed = reversed;
        }

        private void add(ConsoleViews.LedgerEntryLine line) {
            lines.add(line);
        }

        private ConsoleViews.LedgerEntryDetail toView() {
            long debit = lines.stream()
                    .filter(line -> "DEBIT".equals(line.direction()))
                    .mapToLong(ConsoleViews.LedgerEntryLine::amountMinor)
                    .sum();
            long credit = lines.stream()
                    .filter(line -> "CREDIT".equals(line.direction()))
                    .mapToLong(ConsoleViews.LedgerEntryLine::amountMinor)
                    .sum();
            String currency = lines.stream()
                    .map(ConsoleViews.LedgerEntryLine::currency)
                    .filter(Objects::nonNull)
                    .findFirst()
                    .orElse(null);
            return new ConsoleViews.LedgerEntryDetail(
                    entryNo,
                    subjectNo,
                    debit,
                    credit,
                    currency,
                    occurredAt,
                    reversed,
                    entryNo.startsWith(PaymentPosting.MANUAL_ENTRY_PREFIX) && !reversed,
                    List.copyOf(lines));
        }
    }

    /**
     * 三类差异的判定顺序（ADR 0063）：缺失 → 不平 → 金额不符；借方合计对齐「渠道应收 1101」，
     * 支付与退款两个方向都以借方金额等于单据金额为准。
     */
    /**
     * 巡检 SQL 用 {@code STRING_AGG} 带出的凭证号列表（ADR 0131）：无凭证时为空列表而不是 null，
     * 前端不用再区分「空数组」与「字段缺失」两种空态。
     */
    private static List<String> splitEntryNos(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        return List.of(raw.split(","));
    }

    private static String ledgerIssue(boolean entryPresent, long debit, long credit, long expected) {
        // 结算链没有人工补账路径，两条链的净额都按 0 传：重复入账不可能命中（ADR 0130 决策 4）
        return ledgerIssue(entryPresent, debit, credit, 0L, 0L, debit, false, expected);
    }

    /**
     * 逐笔链的完整判定顺序（ADR 0125 决策 3、ADR 0130 决策 3）：
     * 缺凭证 → 借贷不平 → 已红冲 → 重复入账 → 净额不符。
     *
     * <p>{@code netDebit} 是「本位凭证借方合计 − 红冲凭证借方合计」：红冲把原凭证的借方翻成贷方，
     * 减掉的那部分正是被抵掉的额度，剩下的才是这张单在账上留的净额。红冲后净额为 0 但借贷仍相等，
     * 因此必须先判 {@code REVERSED_ENTRY}，否则会落成金额不符，把人从「重新补账」导向「改数」。</p>
     *
     * <p>{@code autoNet} / {@code manualNet} 是自动凭证链与人工补账链各自的净额：两条链各自恰好等于
     * 单据金额，说明同一笔钱被独立记了两次（{@code DUPLICATE_ENTRY}）。它必须排在金额不符之前——
     * 双记的 {@code netDebit} 是 2 倍，先比金额就永远落不到重复上，处置动作也会从「红冲多余的」
     * 误导向「改数」。任一侧不等额说明是补多/补少，仍归金额不符（ADR 0130 决策 2）。</p>
     */
    private static String ledgerIssue(
            boolean entryPresent,
            long debit,
            long credit,
            long autoNet,
            long manualNet,
            long netDebit,
            boolean reversed,
            long expected) {
        if (!entryPresent) {
            return LedgerIntegrityIssue.MISSING_ENTRY.name();
        }
        if (debit != credit) {
            return LedgerIntegrityIssue.UNBALANCED_ENTRY.name();
        }
        if (reversed && netDebit == 0) {
            return LedgerIntegrityIssue.REVERSED_ENTRY.name();
        }
        if (expected > 0 && autoNet == expected && manualNet == expected) {
            return LedgerIntegrityIssue.DUPLICATE_ENTRY.name();
        }
        if (netDebit != expected) {
            return LedgerIntegrityIssue.AMOUNT_MISMATCH.name();
        }
        return null;
    }

    /**
     * 订阅详情：主表按租户过滤，命中后再取支付方式、账单统计与最近记录（ADR 0045）。
     * 子查询不再重复租户条件——主表命中即已证明归属，未命中返回空由控制器转 404。
     */
    public Optional<ConsoleViews.SubscriptionDetailView> findSubscriptionDetail(
            String subscriptionId, String merchantId) {
        StringBuilder where = new StringBuilder(" WHERE s.id = :id");
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("id", subscriptionId);
        if (merchantId != null) {
            where.append(" AND s.merchant_id = :merchantId");
            params.put("merchantId", merchantId);
        }

        Optional<ConsoleViews.SubscriptionRow> subscription = jdbc.sql(
                        """
                        SELECT s.id, s.merchant_id, s.customer_id, s.plan_code, s.amount_minor, s.currency,
                               s.status, s.current_period_start, s.current_period_end, s.trial_end,
                               s.period_unit, s.period_length, s.period_anchor_day,
                               s.pending_plan_code, s.pending_amount_minor,
                               s.cancel_at_period_end, s.paused_at, s.created_at, s.updated_at
                        FROM subscription s"""
                                + where)
                .params(params)
                .query((rs, rowNum) -> new ConsoleViews.SubscriptionRow(
                        rs.getString("id"),
                        rs.getString("merchant_id"),
                        rs.getString("customer_id"),
                        rs.getString("plan_code"),
                        rs.getLong("amount_minor"),
                        rs.getString("currency"),
                        rs.getString("status"),
                        rs.getTimestamp("current_period_start").toInstant(),
                        rs.getTimestamp("current_period_end").toInstant(),
                        rs.getTimestamp("trial_end").toInstant(),
                        rs.getString("period_unit"),
                        rs.getObject("period_length", Integer.class),
                        rs.getObject("period_anchor_day", Integer.class),
                        rs.getString("pending_plan_code"),
                        rs.getObject("pending_amount_minor", Long.class),
                        rs.getBoolean("cancel_at_period_end"),
                        rs.getTimestamp("paused_at") == null
                                ? null
                                : rs.getTimestamp("paused_at").toInstant(),
                        rs.getTimestamp("created_at").toInstant(),
                        rs.getTimestamp("updated_at").toInstant()))
                .optional();
        if (subscription.isEmpty()) {
            return Optional.empty();
        }
        ConsoleViews.SubscriptionRow row = subscription.get();

        Optional<ConsoleViews.PaymentMethodSummary> paymentMethod = jdbc.sql(
                        """
                        SELECT id, provider, brand, last4, exp_month, exp_year, status, created_at
                        FROM subscription_payment_method
                        WHERE subscription_id = :id AND status = 'ACTIVE'
                        ORDER BY created_at DESC, id DESC LIMIT 1
                        """)
                .param("id", subscriptionId)
                .query((rs, rowNum) -> new ConsoleViews.PaymentMethodSummary(
                        rs.getString("id"),
                        rs.getString("provider"),
                        rs.getString("brand"),
                        rs.getString("last4"),
                        rs.getObject("exp_month", Integer.class),
                        rs.getObject("exp_year", Integer.class),
                        rs.getString("status"),
                        rs.getTimestamp("created_at").toInstant()))
                .optional();

        ConsoleViews.BillingStats stats = jdbc.sql(
                        """
                        SELECT COUNT(*) AS total,
                               COUNT(*) FILTER (WHERE status = 'OPEN') AS open_count,
                               COUNT(*) FILTER (WHERE status = 'PAID') AS paid_count,
                               COUNT(*) FILTER (WHERE status = 'VOID') AS void_count
                        FROM invoice WHERE subscription_id = :id
                        """)
                .param("id", subscriptionId)
                .query((rs, rowNum) -> new ConsoleViews.BillingStats(
                        rs.getLong("total"),
                        rs.getLong("open_count"),
                        rs.getLong("paid_count"),
                        rs.getLong("void_count"),
                        failedAttempts(subscriptionId)))
                .single();

        List<ConsoleViews.InvoiceRow> recentInvoices = jdbc.sql(
                        """
                        SELECT i.id, i.subscription_id, i.invoice_kind, i.amount_minor, i.currency, i.status,
                               i.period_start, i.period_end, i.due_at, i.paid_at, i.payment_order_id, i.created_at
                        FROM invoice i
                        WHERE i.subscription_id = :id
                        ORDER BY i.period_start DESC, i.id DESC LIMIT :limit
                        """)
                .param("id", subscriptionId)
                .param("limit", DETAIL_RECENT_LIMIT)
                .query((rs, rowNum) -> new ConsoleViews.InvoiceRow(
                        rs.getString("id"),
                        rs.getString("subscription_id"),
                        rs.getString("invoice_kind"),
                        row.customerId(),
                        row.merchantId(),
                        rs.getLong("amount_minor"),
                        rs.getString("currency"),
                        rs.getString("status"),
                        rs.getTimestamp("period_start").toInstant(),
                        rs.getTimestamp("period_end").toInstant(),
                        rs.getTimestamp("due_at").toInstant(),
                        rs.getTimestamp("paid_at") == null
                                ? null
                                : rs.getTimestamp("paid_at").toInstant(),
                        rs.getString("payment_order_id"),
                        rs.getTimestamp("created_at").toInstant()))
                .list();

        List<ConsoleViews.ChargeAttemptRow> recentAttempts = jdbc.sql(CHARGE_ATTEMPT_COLUMNS
                        + CHARGE_ATTEMPT_FROM
                        + " WHERE i.subscription_id = :id"
                        + " ORDER BY po.created_at DESC, po.id DESC LIMIT :limit")
                .param("id", subscriptionId)
                .param("limit", DETAIL_RECENT_LIMIT)
                .query((rs, rowNum) -> mapChargeAttempt(rs))
                .list();

        return Optional.of(new ConsoleViews.SubscriptionDetailView(
                row.id(),
                row.merchantId(),
                row.customerId(),
                row.planCode(),
                row.amountMinor(),
                row.currency(),
                row.status(),
                row.currentPeriodStart(),
                row.currentPeriodEnd(),
                row.trialEnd(),
                row.periodUnit(),
                row.periodLength(),
                row.periodAnchorDay(),
                row.pendingPlanCode(),
                row.pendingAmountMinor(),
                row.pendingPlanCode() == null ? null : row.currentPeriodEnd(),
                row.cancelAtPeriodEnd(),
                row.pausedAt(),
                row.createdAt(),
                row.updatedAt(),
                paymentMethod.orElse(null),
                stats,
                recentInvoices,
                recentAttempts));
    }

    /** 账单详情：主表 join 订阅并按租户过滤，命中后取该账单全部扣款尝试（正序）。 */
    public Optional<ConsoleViews.InvoiceDetailView> findInvoiceDetail(String invoiceId, String merchantId) {
        StringBuilder where = new StringBuilder(" WHERE i.id = :id");
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("id", invoiceId);
        if (merchantId != null) {
            where.append(" AND s.merchant_id = :merchantId");
            params.put("merchantId", merchantId);
        }

        Optional<ConsoleViews.InvoiceDetailView> found = jdbc.sql(
                        """
                        SELECT i.id, i.subscription_id, i.invoice_kind, i.amount_minor, i.currency, i.status,
                               i.period_start, i.period_end, i.due_at, i.issued_at, i.paid_at,
                               i.payment_order_id, i.void_reason, i.created_at, i.updated_at,
                               s.customer_id, s.merchant_id, s.plan_code, s.status AS sub_status,
                               s.amount_minor AS sub_amount_minor, s.currency AS sub_currency,
                               s.current_period_start AS sub_period_start,
                               s.current_period_end AS sub_period_end,
                               s.cancel_at_period_end
                        FROM invoice i
                        JOIN subscription s ON s.id = i.subscription_id"""
                                + where)
                .params(params)
                .query((rs, rowNum) -> new ConsoleViews.InvoiceDetailView(
                        rs.getString("id"),
                        rs.getString("subscription_id"),
                        rs.getString("invoice_kind"),
                        rs.getString("customer_id"),
                        rs.getString("merchant_id"),
                        rs.getLong("amount_minor"),
                        rs.getString("currency"),
                        rs.getString("status"),
                        rs.getTimestamp("period_start").toInstant(),
                        rs.getTimestamp("period_end").toInstant(),
                        rs.getTimestamp("due_at").toInstant(),
                        rs.getTimestamp("issued_at") == null
                                ? null
                                : rs.getTimestamp("issued_at").toInstant(),
                        rs.getTimestamp("paid_at") == null
                                ? null
                                : rs.getTimestamp("paid_at").toInstant(),
                        rs.getString("payment_order_id"),
                        rs.getString("void_reason"),
                        rs.getTimestamp("created_at").toInstant(),
                        rs.getTimestamp("updated_at").toInstant(),
                        new ConsoleViews.SubscriptionBrief(
                                rs.getString("subscription_id"),
                                rs.getString("plan_code"),
                                rs.getString("sub_status"),
                                rs.getString("customer_id"),
                                rs.getString("merchant_id"),
                                rs.getLong("sub_amount_minor"),
                                rs.getString("sub_currency"),
                                rs.getTimestamp("sub_period_start").toInstant(),
                                rs.getTimestamp("sub_period_end").toInstant(),
                                rs.getBoolean("cancel_at_period_end")),
                        List.of()))
                .optional();
        if (found.isEmpty()) {
            return Optional.empty();
        }
        ConsoleViews.InvoiceDetailView detail = found.get();

        List<ConsoleViews.ChargeAttemptRow> attempts = jdbc.sql(CHARGE_ATTEMPT_COLUMNS
                        + CHARGE_ATTEMPT_FROM
                        + " WHERE po.invoice_id = :id"
                        + " ORDER BY po.created_at, po.id")
                .param("id", invoiceId)
                .query((rs, rowNum) -> mapChargeAttempt(rs))
                .list();

        return Optional.of(detail.withChargeAttempts(attempts));
    }

    private long failedAttempts(String subscriptionId) {
        return jdbc.sql(
                        """
                        SELECT COUNT(*)
                        FROM payment_order po
                        JOIN invoice i ON i.id = po.invoice_id
                        WHERE i.subscription_id = :id AND po.status = 'FAILED'
                        """)
                .param("id", subscriptionId)
                .query(Long.class)
                .single();
    }

    /** 详情页关联片段的服务端上限：够看清情况，需要全量再去列表页过滤。 */
    static final int DETAIL_RECENT_LIMIT = 5;

    /** 把投影里的四个标量交给解析器折叠成一个原因（ADR 0060）。 */
    private String stallReason(ResultSet rs) throws SQLException {
        return stallReasonResolver.resolve(
                rs.getString("invoice_status"),
                rs.getString("subscription_status"),
                rs.getInt("failed_attempts"),
                rs.getInt("in_flight_attempts"),
                rs.getBoolean("has_payment_method"));
    }

    private ConsoleViews.ChargeAttemptRow mapChargeAttempt(ResultSet rs) throws SQLException {
        return new ConsoleViews.ChargeAttemptRow(
                rs.getString("id"),
                rs.getString("invoice_id"),
                rs.getString("subscription_id"),
                rs.getString("subscription_status"),
                rs.getString("customer_id"),
                rs.getInt("attempt_no"),
                rs.getLong("amount_minor"),
                rs.getString("currency"),
                rs.getString("provider"),
                rs.getString("status"),
                rs.getString("channel_trade_no"),
                rs.getString("failure_reason"),
                stallReason(rs),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant(),
                mapReview(rs));
    }

    /** 订阅分页列表：merchantId 为 null 表示全平台，status / customerId 为 null 表示不过滤。 */
    public ConsoleViews.PageResponse<ConsoleViews.SubscriptionRow> listSubscriptions(
            String status, String customerId, String merchantId, int page, int size) {
        StringBuilder where = new StringBuilder(" WHERE 1 = 1");
        Map<String, Object> params = new LinkedHashMap<>();
        if (merchantId != null) {
            where.append(" AND s.merchant_id = :merchantId");
            params.put("merchantId", merchantId);
        }
        if (status != null) {
            where.append(" AND s.status = :status");
            params.put("status", status);
        }
        if (customerId != null) {
            where.append(" AND s.customer_id = :customerId");
            params.put("customerId", customerId);
        }

        String fromClause = " FROM subscription s";
        long total = jdbc.sql("SELECT COUNT(*)" + fromClause + where)
                .params(params)
                .query(Long.class)
                .single();

        params.put("limit", size);
        params.put("offset", (long) page * size);
        List<ConsoleViews.SubscriptionRow> items = jdbc.sql(
                        """
                        SELECT s.id, s.merchant_id, s.customer_id, s.plan_code, s.amount_minor, s.currency,
                               s.status, s.current_period_start, s.current_period_end, s.trial_end,
                               s.period_unit, s.period_length, s.period_anchor_day,
                               s.pending_plan_code, s.pending_amount_minor,
                               s.cancel_at_period_end, s.paused_at, s.created_at, s.updated_at
                        """
                                + fromClause
                                + where
                                + " ORDER BY s.created_at DESC, s.id DESC LIMIT :limit OFFSET :offset")
                .params(params)
                .query((rs, rowNum) -> new ConsoleViews.SubscriptionRow(
                        rs.getString("id"),
                        rs.getString("merchant_id"),
                        rs.getString("customer_id"),
                        rs.getString("plan_code"),
                        rs.getLong("amount_minor"),
                        rs.getString("currency"),
                        rs.getString("status"),
                        rs.getTimestamp("current_period_start").toInstant(),
                        rs.getTimestamp("current_period_end").toInstant(),
                        rs.getTimestamp("trial_end").toInstant(),
                        rs.getString("period_unit"),
                        rs.getObject("period_length", Integer.class),
                        rs.getObject("period_anchor_day", Integer.class),
                        rs.getString("pending_plan_code"),
                        rs.getObject("pending_amount_minor", Long.class),
                        rs.getBoolean("cancel_at_period_end"),
                        rs.getTimestamp("paused_at") == null
                                ? null
                                : rs.getTimestamp("paused_at").toInstant(),
                        rs.getTimestamp("created_at").toInstant(),
                        rs.getTimestamp("updated_at").toInstant()))
                .list();

        return new ConsoleViews.PageResponse<>(items, total, page, size);
    }

    /** 套餐分页列表：商户用户按登录商户切片，管理员可传 merchantId 收窄。 */
    public ConsoleViews.PageResponse<ConsoleViews.PlanRow> listPlans(
            String status, String merchantId, int page, int size) {
        StringBuilder where = new StringBuilder(" WHERE 1 = 1");
        Map<String, Object> params = new LinkedHashMap<>();
        if (merchantId != null) {
            where.append(" AND merchant_id = :merchantId");
            params.put("merchantId", merchantId);
        }
        if (status != null) {
            where.append(" AND status = :status");
            params.put("status", status);
        }

        String fromClause = " FROM plan";
        long total = jdbc.sql("SELECT COUNT(*)" + fromClause + where)
                .params(params)
                .query(Long.class)
                .single();

        params.put("limit", size);
        params.put("offset", (long) page * size);
        List<ConsoleViews.PlanRow> items = jdbc.sql(
                        """
                        SELECT id, merchant_id, code, name, amount_minor, currency,
                               period_unit, period_length, trial_days, status, created_at, updated_at
                        """
                                + fromClause
                                + where
                                + " ORDER BY created_at DESC, id DESC LIMIT :limit OFFSET :offset")
                .params(params)
                .query((rs, rowNum) -> new ConsoleViews.PlanRow(
                        rs.getString("id"),
                        rs.getString("merchant_id"),
                        rs.getString("code"),
                        rs.getString("name"),
                        rs.getLong("amount_minor"),
                        rs.getString("currency"),
                        rs.getString("period_unit"),
                        rs.getInt("period_length"),
                        rs.getInt("trial_days"),
                        rs.getString("status"),
                        rs.getTimestamp("created_at").toInstant(),
                        rs.getTimestamp("updated_at").toInstant()))
                .list();

        return new ConsoleViews.PageResponse<>(items, total, page, size);
    }

    /** 账单分页列表：商户与客户沿订阅继承；subscriptionId / status 为 null 表示不过滤。 */
    public ConsoleViews.PageResponse<ConsoleViews.InvoiceRow> listInvoices(
            String status, String subscriptionId, String merchantId, String kind, int page, int size) {
        StringBuilder where = new StringBuilder(" WHERE 1 = 1");
        Map<String, Object> params = new LinkedHashMap<>();
        if (merchantId != null) {
            where.append(" AND s.merchant_id = :merchantId");
            params.put("merchantId", merchantId);
        }
        if (status != null) {
            where.append(" AND i.status = :status");
            params.put("status", status);
        }
        if (subscriptionId != null) {
            where.append(" AND i.subscription_id = :subscriptionId");
            params.put("subscriptionId", subscriptionId);
        }
        if (kind != null) {
            where.append(" AND i.invoice_kind = :kind");
            params.put("kind", kind);
        }

        String fromClause =
                """
                FROM invoice i
                JOIN subscription s ON s.id = i.subscription_id
                """;
        long total = jdbc.sql("SELECT COUNT(*)" + fromClause + where)
                .params(params)
                .query(Long.class)
                .single();

        params.put("limit", size);
        params.put("offset", (long) page * size);
        List<ConsoleViews.InvoiceRow> items = jdbc.sql(
                        """
                        SELECT i.id, i.subscription_id, i.invoice_kind, s.customer_id, s.merchant_id,
                               i.amount_minor, i.currency, i.status, i.period_start, i.period_end,
                               i.due_at, i.paid_at, i.payment_order_id, i.created_at
                        """
                                + fromClause
                                + where
                                + " ORDER BY i.period_start DESC, i.id DESC LIMIT :limit OFFSET :offset")
                .params(params)
                .query((rs, rowNum) -> new ConsoleViews.InvoiceRow(
                        rs.getString("id"),
                        rs.getString("subscription_id"),
                        rs.getString("invoice_kind"),
                        rs.getString("customer_id"),
                        rs.getString("merchant_id"),
                        rs.getLong("amount_minor"),
                        rs.getString("currency"),
                        rs.getString("status"),
                        rs.getTimestamp("period_start").toInstant(),
                        rs.getTimestamp("period_end").toInstant(),
                        rs.getTimestamp("due_at").toInstant(),
                        rs.getTimestamp("paid_at") == null
                                ? null
                                : rs.getTimestamp("paid_at").toInstant(),
                        rs.getString("payment_order_id"),
                        rs.getTimestamp("created_at").toInstant()))
                .list();

        return new ConsoleViews.PageResponse<>(items, total, page, size);
    }

    /**
     * 账单金额概览：一条 {@code GROUP BY status, invoice_kind} 的交叉表，再折叠成按状态与按类型两个分桶
     * （ADR 0056）。过滤条件只收 {@code subscriptionId} / {@code merchantId} / {@code kind}：状态本身是
     * 分桶维度，按状态过滤后 {@code byStatus} 只会剩一个桶。
     */
    public ConsoleViews.InvoiceSummaryView invoiceSummary(String subscriptionId, String merchantId, String kind) {
        StringBuilder where = new StringBuilder(" WHERE 1 = 1");
        Map<String, Object> params = new LinkedHashMap<>();
        if (merchantId != null) {
            where.append(" AND s.merchant_id = :merchantId");
            params.put("merchantId", merchantId);
        }
        if (subscriptionId != null) {
            where.append(" AND i.subscription_id = :subscriptionId");
            params.put("subscriptionId", subscriptionId);
        }
        if (kind != null) {
            where.append(" AND i.invoice_kind = :kind");
            params.put("kind", kind);
        }

        record Cell(String status, String kind, long count, long amount) {}
        List<Cell> cells = jdbc.sql(
                        """
                        SELECT i.status, i.invoice_kind, COUNT(*) AS cnt,
                               COALESCE(SUM(i.amount_minor), 0) AS total
                        FROM invoice i
                        JOIN subscription s ON s.id = i.subscription_id
                        """
                                + where
                                + " GROUP BY i.status, i.invoice_kind")
                .params(params)
                .query((rs, rowNum) -> new Cell(
                        rs.getString("status"), rs.getString("invoice_kind"), rs.getLong("cnt"), rs.getLong("total")))
                .list();

        Map<String, long[]> byStatus = new LinkedHashMap<>();
        Map<String, long[]> byKind = new LinkedHashMap<>();
        long totalCount = 0;
        long totalAmount = 0;
        for (Cell cell : cells) {
            totalCount += cell.count();
            totalAmount += cell.amount();
            accumulate(byStatus, cell.status(), cell.count(), cell.amount());
            accumulate(byKind, cell.kind(), cell.count(), cell.amount());
        }
        return new ConsoleViews.InvoiceSummaryView(totalCount, totalAmount, buckets(byStatus), buckets(byKind));
    }

    private static void accumulate(Map<String, long[]> target, String key, long count, long amount) {
        long[] slot = target.computeIfAbsent(key, ignored -> new long[2]);
        slot[0] += count;
        slot[1] += amount;
    }

    private static List<ConsoleViews.InvoiceSummaryBucket> buckets(Map<String, long[]> source) {
        List<ConsoleViews.InvoiceSummaryBucket> result = new ArrayList<>();
        source.forEach((key, slot) -> result.add(new ConsoleViews.InvoiceSummaryBucket(key, slot[0], slot[1])));
        return result;
    }

    /** 投递积压概览：按状态计数并给出最老待投递事件时间；merchantId 为 null 表示全平台。 */
    public ConsoleViews.WebhookDeliverySummary webhookDeliverySummary(String merchantId) {
        StringBuilder where = new StringBuilder(" WHERE 1 = 1");
        Map<String, Object> params = new LinkedHashMap<>();
        if (merchantId != null) {
            where.append(" AND merchant_id = :merchantId");
            params.put("merchantId", merchantId);
        }
        return jdbc.sql(
                        """
                        SELECT COUNT(*) FILTER (WHERE status = 'PENDING') AS pending,
                               COUNT(*) FILTER (WHERE status = 'SENDING') AS sending,
                               COUNT(*) FILTER (WHERE status = 'SENT') AS sent,
                               COUNT(*) FILTER (WHERE status = 'DEAD') AS dead,
                               MIN(created_at) FILTER (WHERE status = 'PENDING') AS oldest_pending
                        FROM outbox_event"""
                                + where)
                .params(params)
                .query((rs, rowNum) -> {
                    Timestamp oldest = rs.getTimestamp("oldest_pending");
                    return new ConsoleViews.WebhookDeliverySummary(
                            rs.getLong("pending"),
                            rs.getLong("sending"),
                            rs.getLong("sent"),
                            rs.getLong("dead"),
                            oldest == null ? null : oldest.toInstant(),
                            false);
                })
                .single();
    }

    /**
     * 运营总览（ADR 0077 / 0115）：七个区块复用一个入口，全部是既有口径的复用，不定义第二套统计。
     *
     * <p>「今日」按 {@code zone} 的本地日算半开区间 {@code [from, to)}，由调用方传注入 Clock 推出的时间点；
     * 支付按 {@code created_at}、退款按 {@code refund_order.created_at}，金额只累加成功。
     *
     * @param parked 三类悬置的截止时间（ADR 0115），由调用方按配置算出，仓储不读配置
     */
    public ConsoleViews.ConsoleOverviewView overview(
            String merchantId, Instant asOf, ZoneId zone, ParkedWindows parked, Instant manualSince) {
        LocalDate bizDate = asOf.atZone(zone).toLocalDate();
        Instant from = bizDate.atStartOfDay(zone).toInstant();
        Instant to = bizDate.plusDays(1).atStartOfDay(zone).toInstant();

        Map<String, Object> params = new LinkedHashMap<>();
        params.put("from", Timestamp.from(from));
        params.put("to", Timestamp.from(to));
        if (merchantId != null) {
            params.put("merchantId", merchantId);
        }
        String paymentScope = merchantId == null ? "" : " AND merchant_id = :merchantId";
        String refundScope = merchantId == null ? "" : " AND po.merchant_id = :merchantId";

        ConsoleViews.OverviewOrderStats payments = jdbc.sql(
                        """
                        SELECT COUNT(*) AS total,
                               COUNT(*) FILTER (WHERE status = 'SUCCEEDED') AS succeeded,
                               COUNT(*) FILTER (WHERE status = 'FAILED') AS failed,
                               COALESCE(SUM(amount_minor) FILTER (WHERE status = 'SUCCEEDED'), 0) AS amount
                        FROM payment_order
                        WHERE created_at >= :from AND created_at < :to"""
                                + paymentScope)
                .params(params)
                .query((rs, rowNum) -> new ConsoleViews.OverviewOrderStats(
                        rs.getLong("total"), rs.getLong("succeeded"), rs.getLong("failed"), rs.getLong("amount")))
                .single();

        // 退款单没有 merchant_id，商户切片经所属支付单 join
        ConsoleViews.OverviewOrderStats refunds = jdbc.sql(
                        """
                        SELECT COUNT(*) AS total,
                               COUNT(*) FILTER (WHERE ro.status = 'SUCCEEDED') AS succeeded,
                               COUNT(*) FILTER (WHERE ro.status = 'FAILED') AS failed,
                               COALESCE(SUM(ro.amount_minor) FILTER (WHERE ro.status = 'SUCCEEDED'), 0) AS amount
                        FROM refund_order ro
                        JOIN payment_order po ON po.id = ro.payment_order_id
                        WHERE ro.created_at >= :from AND ro.created_at < :to"""
                                + refundScope)
                .params(params)
                .query((rs, rowNum) -> new ConsoleViews.OverviewOrderStats(
                        rs.getLong("total"), rs.getLong("succeeded"), rs.getLong("failed"), rs.getLong("amount")))
                .single();

        // 积压只数 OPEN；最老等待与账龄端点同口径（null 表示没有待处理）
        record ReconRow(long openTickets, Timestamp oldest) {}
        ReconRow recon = jdbc.sql(
                        """
                        SELECT COUNT(*) AS open_tickets, MIN(t.created_at) AS oldest
                        FROM recon_diff_ticket t
                        JOIN recon_item i ON i.id = t.recon_item_id
                        WHERE t.status = 'OPEN'"""
                                + (merchantId == null ? "" : " AND i.merchant_id = :merchantId")
                                + "\n")
                .params(params)
                .query((rs, rowNum) -> new ReconRow(rs.getLong("open_tickets"), rs.getTimestamp("oldest")))
                .single();
        Long oldestSeconds = recon.oldest() == null
                ? null
                : Math.max(0, asOf.getEpochSecond() - recon.oldest().toInstant().getEpochSecond());

        // 巡检只扫最近 50 条：首页要的是「有没有差异」，不是全量审计
        ConsoleViews.LedgerIntegrityView ledgerView = ledgerIntegrity(merchantId, OVERVIEW_LEDGER_LIMIT);
        ConsoleViews.WebhookDeliverySummary webhookView = webhookDeliverySummary(merchantId);
        ConsoleViews.ChargeStallSummaryView chargeView = summarizeChargeStalls(merchantId);
        ConsoleViews.OverviewParkedStats parkedStats = countParked(merchantId, parked);
        ConsoleViews.OverviewManualActions manualActions = countManualActions(merchantId, manualSince);

        return new ConsoleViews.ConsoleOverviewView(
                asOf,
                bizDate,
                payments,
                refunds,
                new ConsoleViews.OverviewReconStats(recon.openTickets(), oldestSeconds),
                new ConsoleViews.OverviewLedgerStats(
                        ledgerView.checkedPayments(), ledgerView.checkedRefunds(), ledgerView.totalFindings()),
                new ConsoleViews.OverviewWebhookStats(webhookView.pending(), webhookView.dead()),
                new ConsoleViews.OverviewChargeStats(chargeView.stalledInvoices(), chargeView.stalledAmountMinor()),
                parkedStats,
                manualActions);
    }

    /**
     * 三类悬置的截止时间（ADR 0115）：由控制器按配置算出，仓储只当输入用。
     *
     * @param paymentStalledBefore 普通支付「安静够久」的界限（`now - recover.after-hours`）
     * @param paymentWindowFloor   普通支付「自动机制已放弃」的界限（`now - recover.window-days`）
     * @param chargeParkedBefore   扣款未知「重放窗口已过」的界限（`now - charge.resolve-window-seconds`）
     * @param refundStuckBefore    退款「等太久」的界限（`now - refund.processing-timeout-seconds`）
     */
    public record ParkedWindows(
            Instant paymentStalledBefore,
            Instant paymentWindowFloor,
            Instant chargeParkedBefore,
            Instant refundStuckBefore) {}

    /**
     * 三类悬置计数（ADR 0115）：只数自动机制已经交不动的那部分，窗口内的一律不计。
     *
     * <p>支付侧复用 {@link #appendStalled}，与 {@code PaymentRecoverJob} 候选查询、
     * 支付列表 {@code stalled=true} 三处逐字一致——否则总览与列表会互相打脸。</p>
     *
     * <p>扣款侧不复用 {@code PaymentOrderRepository.countUnknownChargesBefore}：那个方法给 job 用、
     * 没有商户维度，为控制台加切片参数会污染它的调用面，所以这里写同条件的独立计数。</p>
     *
     * <p>退款侧按 {@code created_at} 而非 {@code updated_at}：补偿任务会不断刷新后者，
     * 用它会永远数不到；{@code created_at} 对应运营关心的「这笔退款客户已经等了多久」。</p>
     */
    private ConsoleViews.OverviewParkedStats countParked(String merchantId, ParkedWindows parked) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("windowFloor", Timestamp.from(parked.paymentWindowFloor()));
        params.put("stalledBefore", Timestamp.from(parked.paymentStalledBefore()));
        params.put("chargeParkedBefore", Timestamp.from(parked.chargeParkedBefore()));
        params.put("refundStuckBefore", Timestamp.from(parked.refundStuckBefore()));
        if (merchantId != null) {
            params.put("merchantId", merchantId);
        }
        String paymentScope = merchantId == null ? "" : " AND po.merchant_id = :merchantId";

        StringBuilder paymentWhere = new StringBuilder(" WHERE 1 = 1" + paymentScope);
        appendStalled(paymentWhere, "po.");
        String paymentBase = " FROM payment_order po" + paymentWhere + " AND po.updated_at <= :windowFloor";
        long payments = countOf(paymentBase + UNREVIEWED_PAYMENT, params);
        long reviewedPayments = countOf(paymentBase + REVIEWED_PAYMENT, params);

        String chargeBase = " FROM payment_order po"
                + " WHERE po.invoice_id IS NOT NULL"
                + " AND po.status = 'PAYING'"
                + " AND po.updated_at <= :chargeParkedBefore"
                + paymentScope;
        long charges = countOf(chargeBase + UNREVIEWED_PAYMENT, params);
        long reviewedCharges = countOf(chargeBase + REVIEWED_PAYMENT, params);

        // 退款单没有 merchant_id，归属沿来源支付单继承；按 created_at 而非 updated_at（补偿任务会刷新后者）
        String refundBase = " FROM refund_order ro"
                + " JOIN payment_order po ON po.id = ro.payment_order_id"
                + " WHERE ro.status = 'PROCESSING'"
                + " AND ro.created_at <= :refundStuckBefore"
                + paymentScope;
        long refunds = countOf(refundBase + UNREVIEWED_REFUND, params);
        long reviewedRefunds = countOf(refundBase + REVIEWED_REFUND, params);

        return new ConsoleViews.OverviewParkedStats(
                payments, charges, refunds, reviewedPayments, reviewedCharges, reviewedRefunds);
    }

    /** 概览里用到的单值计数；{@code fromWhere} 以 {@code FROM} 开头，谓词由调用方拼好。 */
    private long countOf(String fromWhere, Map<String, Object> params) {
        return jdbc.sql("SELECT COUNT(*)" + fromWhere)
                .params(params)
                .query(Long.class)
                .single();
    }

    /**
     * 三类手动介入的窗口内统计（ADR 0118）：数据来自审计表，不另建表也不加计数器。
     *
     * <p>「仍未收敛」按**当前状态**判定（已人工结案的单不算，ADR 0119），不叠时间阈值——那层阈值是
     * 「自动机制该不该接手」的界限，
     * 这里问的是「动过之后有没有从原状态走出去」。代价是掺入刚点完、渠道还没回话的单，这是刻意接受的：
     * 总览是当下快照，不判因果。</p>
     *
     * <p>商户切片不取 {@code audit_log.merchant_id}（管理员操作时它是空串），而是 join 目标单据取真实归属，
     * 这样平台替商户动过的手在商户视角里也看得见。</p>
     */
    private ConsoleViews.OverviewManualActions countManualActions(String merchantId, Instant since) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("since", Timestamp.from(since));
        // 动作名取自 AuditAction（ADR 0173）：SQL 里写裸字面量时，枚举改名编译不报、统计会恒 0
        params.put("payRecoverAction", AuditAction.PAYMENT_RECOVER.name());
        params.put("chargeRecoverAction", AuditAction.CHARGE_RECOVER.name());
        params.put("refundReplayAction", AuditAction.REFUND_REPLAY.name());
        if (merchantId != null) {
            params.put("merchantId", merchantId);
        }
        String paymentScope = merchantId == null ? "" : " AND po.merchant_id = :merchantId";
        String refundScope = merchantId == null ? "" : " AND po.merchant_id = :merchantId";

        ConsoleViews.ManualActionStat paymentRecover = jdbc.sql(
                        """
                        SELECT COUNT(*) AS attempts,
                               COUNT(DISTINCT a.target_id) AS orders,
                               COUNT(DISTINCT a.target_id) FILTER (WHERE po.status = 'PAYING'
                                   AND NOT EXISTS (SELECT 1 FROM manual_review mr
                                                   WHERE mr.target_type = 'PAYMENT' AND mr.target_id = po.id
                                                     AND mr.revoked_at IS NULL)) AS still_stuck
                        FROM audit_log a
                        JOIN payment_order po ON po.id = a.target_id
                        WHERE a.action = :payRecoverAction
                          AND a.created_at >= :since
                          AND po.invoice_id IS NULL"""
                                + paymentScope)
                .params(params)
                .query((rs, rowNum) -> new ConsoleViews.ManualActionStat(
                        rs.getLong("attempts"), rs.getLong("orders"), rs.getLong("still_stuck")))
                .single();

        ConsoleViews.ManualActionStat chargeRecover = jdbc.sql(
                        """
                        SELECT COUNT(*) AS attempts,
                               COUNT(DISTINCT a.target_id) AS orders,
                               COUNT(DISTINCT a.target_id) FILTER (WHERE po.status = 'PAYING'
                                   AND NOT EXISTS (SELECT 1 FROM manual_review mr
                                                   WHERE mr.target_type = 'PAYMENT' AND mr.target_id = po.id
                                                     AND mr.revoked_at IS NULL)) AS still_stuck
                        FROM audit_log a
                        JOIN payment_order po ON po.id = a.target_id
                        WHERE a.action = :chargeRecoverAction
                          AND a.created_at >= :since
                          AND po.invoice_id IS NOT NULL"""
                                + paymentScope)
                .params(params)
                .query((rs, rowNum) -> new ConsoleViews.ManualActionStat(
                        rs.getLong("attempts"), rs.getLong("orders"), rs.getLong("still_stuck")))
                .single();

        ConsoleViews.ManualActionStat refundReplay = jdbc.sql(
                        """
                        SELECT COUNT(*) AS attempts,
                               COUNT(DISTINCT a.target_id) AS orders,
                               COUNT(DISTINCT a.target_id) FILTER (WHERE ro.status = 'PROCESSING'
                                   AND NOT EXISTS (SELECT 1 FROM manual_review mr
                                                   WHERE mr.target_type = 'REFUND' AND mr.target_id = ro.id
                                                     AND mr.revoked_at IS NULL)) AS still_stuck
                        FROM audit_log a
                        JOIN refund_order ro ON ro.id = a.target_id
                        JOIN payment_order po ON po.id = ro.payment_order_id
                        WHERE a.action = :refundReplayAction
                          AND a.created_at >= :since"""
                                + refundScope)
                .params(params)
                .query((rs, rowNum) -> new ConsoleViews.ManualActionStat(
                        rs.getLong("attempts"), rs.getLong("orders"), rs.getLong("still_stuck")))
                .single();

        return new ConsoleViews.OverviewManualActions(paymentRecover, chargeRecover, refundReplay);
    }

    /** 概览里账本巡检的扫描上限（ADR 0077）：首页只看「最近有没有对不上的」，不做全量。 */
    private static final int OVERVIEW_LEDGER_LIMIT = 50;

    /** 渠道流水按业务日区间查询，provider 为空表示不区分渠道。 */
    public ConsoleViews.PageResponse<ConsoleViews.ChannelStatementRow> listChannelStatements(
            Instant fromInclusive, Instant toExclusive, String provider, int page, int size) {
        StringBuilder where = new StringBuilder(" WHERE occurred_at >= :fromInclusive AND occurred_at < :toExclusive");
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("fromInclusive", Timestamp.from(fromInclusive));
        params.put("toExclusive", Timestamp.from(toExclusive));
        if (provider != null) {
            where.append(" AND provider = :provider");
            params.put("provider", provider);
        }

        long total = jdbc.sql("SELECT COUNT(*) FROM channel_statement" + where)
                .params(params)
                .query(Long.class)
                .single();

        params.put("limit", size);
        params.put("offset", (long) page * size);
        List<ConsoleViews.ChannelStatementRow> items = jdbc.sql(
                        "SELECT id, provider, kind, biz_no, amount_minor, currency, status, "
                                + "occurred_at, created_at FROM channel_statement" + where
                                + " ORDER BY occurred_at DESC, id DESC LIMIT :limit OFFSET :offset")
                .params(params)
                .query((rs, rowNum) -> new ConsoleViews.ChannelStatementRow(
                        rs.getLong("id"),
                        rs.getString("provider"),
                        rs.getString("kind"),
                        rs.getString("biz_no"),
                        rs.getLong("amount_minor"),
                        rs.getString("currency"),
                        rs.getString("status"),
                        rs.getTimestamp("occurred_at").toInstant(),
                        rs.getTimestamp("created_at").toInstant()))
                .list();

        return new ConsoleViews.PageResponse<>(items, total, page, size);
    }

    private static ConsoleViews.ReconBatchRow mapReconBatch(ResultSet rs) throws SQLException {
        var completedAt = rs.getTimestamp("completed_at");
        return new ConsoleViews.ReconBatchRow(
                rs.getString("id"),
                rs.getDate("biz_date").toLocalDate(),
                rs.getString("provider"),
                rs.getString("status"),
                rs.getInt("total_count"),
                rs.getInt("matched_count"),
                rs.getInt("diff_count"),
                rs.getTimestamp("created_at").toInstant(),
                completedAt == null ? null : completedAt.toInstant());
    }

    /**
     * 联表带出的结案标记（ADR 0119）；没有生效标记时为 {@code null}。
     *
     * <p>所有带 {@link #REVIEW_COLUMNS} 的查询都走这里，列名以 {@code review_} 前缀区分，
     * 不与单据本体的 {@code note} / {@code actor} 之类撞名。</p>
     */
    private ConsoleViews.ManualReviewSummary mapReview(ResultSet rs) throws SQLException {
        String id = rs.getString("review_id");
        if (id == null) {
            return null;
        }
        return new ConsoleViews.ManualReviewSummary(
                id,
                rs.getString("review_target_type"),
                rs.getString("review_target_id"),
                rs.getString("review_conclusion"),
                rs.getString("review_note"),
                rs.getString("review_actor"),
                rs.getTimestamp("review_created_at").toInstant());
    }

    private ConsoleViews.PaymentRow mapPayment(ResultSet rs) throws SQLException {
        return new ConsoleViews.PaymentRow(
                rs.getString("id"),
                rs.getString("merchant_id"),
                rs.getString("merchant_order_no"),
                rs.getLong("amount_minor"),
                rs.getString("currency"),
                rs.getString("status"),
                rs.getString("provider"),
                rs.getString("channel_trade_no"),
                rs.getLong("refunded_minor"),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant(),
                mapReview(rs));
    }

    /** 退款行映射：与 {@link #REFUND_COLUMNS} 一一对应，列表与支付详情共用（ADR 0066）。 */
    private ConsoleViews.RefundRow mapRefund(ResultSet rs) throws SQLException {
        return new ConsoleViews.RefundRow(
                rs.getString("id"),
                rs.getString("payment_order_id"),
                rs.getString("merchant_id"),
                rs.getString("merchant_order_no"),
                rs.getLong("amount_minor"),
                rs.getString("currency"),
                rs.getString("status"),
                rs.getString("channel_refund_no"),
                rs.getString("failure_reason"),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant(),
                mapReview(rs));
    }
    /**
     * 列表页每一行的组内版本（ADR 0111）。
     *
     * <p>过滤条件、排序与 {@code SettlementMonthStatementRepository.list} 逐项一致（含 limit），
     * 所以两批行的集合严格相同，按 id 对齐即可；版本号本身在整组内计算，不受 limit 截断影响。</p>
     */
    public Map<String, MonthStatementVersion> monthStatementVersions(
            String merchantId, String month, String currency, int limit) {
        StringBuilder sql = new StringBuilder("SELECT s.id")
                .append(MONTH_STATEMENT_VERSION_COLUMNS)
                .append(" FROM settlement_month_statement s WHERE 1 = 1");
        Map<String, Object> params = new LinkedHashMap<>();
        if (merchantId != null) {
            sql.append(" AND s.merchant_id = :merchantId");
            params.put("merchantId", merchantId);
        }
        if (month != null) {
            sql.append(" AND s.month = :month");
            params.put("month", month);
        }
        if (currency != null) {
            sql.append(" AND s.currency = :currency");
            params.put("currency", currency);
        }
        sql.append(" ORDER BY s.generated_at DESC, s.id DESC LIMIT :limit");
        params.put("limit", limit);
        Map<String, MonthStatementVersion> marks = new LinkedHashMap<>();
        jdbc.sql(sql.toString())
                .params(params)
                .query((rs, rowNum) -> Map.entry(
                        rs.getString("id"),
                        new MonthStatementVersion(rs.getInt("version_no"), rs.getInt("version_count"))))
                .list()
                .forEach(entry -> marks.put(entry.getKey(), entry.getValue()));
        return marks;
    }

    /** 单份单据的组内版本：详情页同样要能说出「这是第几版」，否则只有列表能看等于没人能看。 */
    public MonthStatementVersion monthStatementVersion(String statementId) {
        return jdbc.sql("SELECT s.id" + MONTH_STATEMENT_VERSION_COLUMNS
                        + " FROM settlement_month_statement s WHERE s.id = :id")
                .param("id", statementId)
                .query((rs, rowNum) -> new MonthStatementVersion(rs.getInt("version_no"), rs.getInt("version_count")))
                .optional()
                .orElse(new MonthStatementVersion(1, 1));
    }

    /** 组内版本：{@code versionNo} 从 1 起算，{@code versionCount == 1} 说明这组只有这一份。 */
    public record MonthStatementVersion(int versionNo, int versionCount) {}
}
