package io.github.rock.yichen.pay.app.console;

import io.github.rock.yichen.pay.app.ManualReviewConclusions;
import io.github.rock.yichen.pay.ledger.PaymentPosting;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * 人工结案标记的读写（ADR 0119）。
 *
 * <p>这张表只服务控制台：不动单据状态、不进账本、不对外暴露开放 API，所以不进 {@code core.port}。
 * 三条悬置跑道的计数与列表都靠它区分「还需要人处理」和「人已经核过了」。</p>
 *
 * <p>只增不改的边界在撤销：撤销写 {@code revoked_at} 三列，历史行保留，同一张单撤销后可再结案
 * （{@code uk_manual_review_active} 保证同时只有一条生效）。</p>
 */
@Component
public class ManualReviewRepository {

    private static final String COLUMNS =
            """
            SELECT id, target_type, target_id, conclusion, note, actor, created_at
            """;

    private final JdbcClient jdbc;

    public ManualReviewRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** 落一条结案标记，返回主键；同一张单已有生效标记时抛 {@link IllegalStateException}。 */
    public long insert(
            String targetType, String targetId, String conclusion, String note, String actor, Instant createdAt) {
        Long id = jdbc.sql(
                        """
                        INSERT INTO manual_review (target_type, target_id, conclusion, note, actor, created_at)
                        VALUES (:targetType, :targetId, :conclusion, :note, :actor, :createdAt)
                        RETURNING id
                        """)
                .param("targetType", targetType)
                .param("targetId", targetId)
                .param("conclusion", conclusion)
                .param("note", note)
                .param("actor", actor)
                .param("createdAt", Timestamp.from(createdAt))
                .query(Long.class)
                .single();
        return id == null ? 0 : id;
    }

    /** 某张单当前生效的结案标记。 */
    public Optional<ConsoleViews.ManualReviewSummary> findActive(String targetType, String targetId) {
        return jdbc.sql(
                        COLUMNS
                                + """
                        FROM manual_review
                        WHERE target_type = :targetType AND target_id = :targetId AND revoked_at IS NULL
                        """)
                .param("targetType", targetType)
                .param("targetId", targetId)
                .query((rs, rowNum) -> map(rs))
                .optional();
    }

    /**
     * 一批单据里哪些已有生效结案，键为 {@code target_id}。
     *
     * <p>列表页靠它一次取齐，避免逐行查造成 N+1；空集合直接返回空 Map，不发 SQL。</p>
     */
    public Map<String, ConsoleViews.ManualReviewSummary> findActiveByTargets(
            String targetType, Collection<String> targetIds) {
        if (targetIds == null || targetIds.isEmpty()) {
            return Map.of();
        }
        return jdbc
                .sql(
                        COLUMNS
                                + """
                        FROM manual_review
                        WHERE target_type = :targetType AND target_id IN (:targetIds) AND revoked_at IS NULL
                        """)
                .param("targetType", targetType)
                .param("targetIds", targetIds)
                .query((rs, rowNum) -> Map.entry(rs.getString("target_id"), map(rs)))
                .list()
                .stream()
                .collect(java.util.stream.Collectors.toMap(
                        Map.Entry::getKey, Map.Entry::getValue, (left, right) -> left, LinkedHashMap::new));
    }

    /** 按主键取一条（含已撤销），撤销端点在归属校验前用它判断存在性。 */
    public Optional<Row> findById(long id) {
        return jdbc.sql(
                        """
                        SELECT id, target_type, target_id, conclusion, note, actor, created_at, revoked_at
                        FROM manual_review WHERE id = :id
                        """)
                .param("id", id)
                .query((rs, rowNum) -> new Row(
                        rs.getLong("id"),
                        rs.getString("target_type"),
                        rs.getString("target_id"),
                        rs.getString("conclusion"),
                        rs.getString("note"),
                        rs.getString("actor"),
                        rs.getTimestamp("created_at").toInstant(),
                        rs.getTimestamp("revoked_at") == null
                                ? null
                                : rs.getTimestamp("revoked_at").toInstant()))
                .optional();
    }

    /** 撤销一条生效标记；已撤销或不存在返回 {@code false}。 */
    public boolean revoke(long id, String actor, String reason, Instant at) {
        int rows = jdbc.sql(
                        """
                        UPDATE manual_review
                        SET revoked_at = :at, revoked_by = :actor, revoke_reason = :reason
                        WHERE id = :id AND revoked_at IS NULL
                        """)
                .param("at", Timestamp.from(at))
                .param("actor", actor)
                .param("reason", reason)
                .param("id", id)
                .update();
        return rows > 0;
    }

    /**
     * 台账的主体 join（ADR 0120）：结案记录左连两类单据，退款再往上一层取商户。
     *
     * <p>必须 {@code LEFT JOIN}：台账是历史视图，单据行缺失时行本身照常显示（后几个字段为空），
     * 不能因为某张单被清理就整页报错。</p>
     */
    private static final String LOG_FROM =
            """
            FROM manual_review mr
            LEFT JOIN payment_order po ON mr.target_type = 'PAYMENT' AND po.id = mr.target_id
            LEFT JOIN refund_order ro ON mr.target_type = 'REFUND' AND ro.id = mr.target_id
            LEFT JOIN payment_order rp ON rp.id = ro.payment_order_id
            LEFT JOIN journal_entry jp ON mr.target_type = 'PAYMENT'
                                      AND jp.entry_no = :payPrefix || mr.target_id
            LEFT JOIN journal_entry jr ON mr.target_type = 'REFUND'
                                      AND jr.entry_no = :refundPrefix || mr.target_id
            LEFT JOIN LATERAL (
                SELECT je.entry_no
                FROM journal_entry je
                WHERE je.subject_no = mr.target_id
                  AND je.entry_no LIKE :manualPrefix || '%'
                -- 同一张单可能补过多次（ADR 0128）：取最新一张，且按长度排才不会被 #10 < #9 骗到
                ORDER BY length(je.entry_no) DESC, je.entry_no DESC
                LIMIT 1
            ) jm ON true
            LEFT JOIN journal_entry jrp ON jrp.entry_no = :reversalPrefix || jp.entry_no
            LEFT JOIN journal_entry jrr ON jrr.entry_no = :reversalPrefix || jr.entry_no
            LEFT JOIN journal_entry jrm ON jrm.entry_no = :reversalPrefix || jm.entry_no
            """;

    /**
     * 这条结案在账上最新的那一张凭证：支付链 `JE-PAY-<单号>`、退款链 `JE-REFUND-<单号>`、
     * 人工补账 `JE-MANUAL-<单号>[#n]`（ADR 0122 / 0123 / 0128）。
     */
    private static final String LEDGER_ENTRY_NO = "COALESCE(jp.entry_no, jr.entry_no, jm.entry_no)";

    /** 这张凭证是否已被红冲（红冲不删原凭证，ADR 0124）。 */
    private static final String ENTRY_REVERSED = "CASE"
            + " WHEN jp.entry_no IS NOT NULL THEN jrp.entry_no IS NOT NULL"
            + " WHEN jr.entry_no IS NOT NULL THEN jrr.entry_no IS NOT NULL"
            + " WHEN jm.entry_no IS NOT NULL THEN jrm.entry_no IS NOT NULL"
            + " ELSE false END";

    /**
     * 账上是否还有**生效**（未被红冲）的凭证（ADR 0128）。
     *
     * <p>M81/ADR 0122 的口径是「有落点」，红冲之后原凭证仍在，于是台账会继续显示「已入账」，
     * 而补账入口已经允许重新补——界面与动作必须同一口径，否则又回到「喊你补、点了报冲突」。
     * 红冲之后这笔钱确实又不在账上了，必须回到缺口清单里。</p>
     */
    private static final String HAS_LEDGER_ENTRY =
            "(" + LEDGER_ENTRY_NO + " IS NOT NULL AND NOT " + ENTRY_REVERSED + ")";

    /** 单据是否仍停在对应跑道的未完成状态；支付 {@code PAYING}、退款 {@code PROCESSING}。 */
    private static final String STILL_STUCK = "COALESCE(po.status = 'PAYING', ro.status = 'PROCESSING', false)";

    /** 这条结案是否让单据退出后台自动重放：生效 + 终局结论（ADR 0121）。 */
    private static final String STOPS_RETRY = "(mr.revoked_at IS NULL AND mr.conclusion IN (:terminal))";

    private static final String LOG_COLUMNS =
            """
            SELECT mr.id, mr.target_type, mr.target_id, mr.conclusion, mr.note, mr.actor, mr.created_at,
                   mr.revoked_at, mr.revoked_by, mr.revoke_reason,
                   COALESCE(po.status, ro.status) AS order_status,
                   """
                    + STILL_STUCK
                    + """
                     AS still_stuck,
                   COALESCE(po.amount_minor, ro.amount_minor) AS amount_minor,
                   COALESCE(po.currency, ro.currency) AS currency,
                   COALESCE(po.merchant_id, rp.merchant_id) AS merchant_id,
                   """
                    + STOPS_RETRY
                    + """
                     AS stops_retry,
                   """
                    + HAS_LEDGER_ENTRY
                    + """
                     AS has_ledger_entry,
                   """
                    + LEDGER_ENTRY_NO
                    + """
                     AS ledger_entry_no,
                   """
                    + ENTRY_REVERSED
                    + """
                     AS entry_reversed
            """;

    /**
     * 结案台账分页（ADR 0120）：按结案记录组织，一行 = 一条记录 + 单据当前状态。
     *
     * @param query 过滤条件，全部可为 null（不筛）
     */
    public ConsoleViews.PageResponse<ConsoleViews.ManualReviewLogRow> list(LogQuery query, int page, int size) {
        Map<String, Object> params = new HashMap<>();
        String where = logWhere(query, params);
        // 计数也要走同一套 join：unbooked 过滤依赖 journal_entry 的左连
        params.put("payPrefix", PaymentPosting.PAYMENT_ENTRY_PREFIX);
        params.put("refundPrefix", PaymentPosting.REFUND_ENTRY_PREFIX);
        params.put("manualPrefix", PaymentPosting.MANUAL_ENTRY_PREFIX);
        params.put("reversalPrefix", PaymentPosting.REVERSAL_ENTRY_PREFIX);
        long total = jdbc.sql("SELECT COUNT(*) " + LOG_FROM + where)
                .params(params)
                .query(Long.class)
                .single();
        params.put("limit", size);
        params.put("offset", (long) page * size);
        // 只有投影用到终局结论集合；count 不需要，放在这里加，避免给计数语句塞多余参数
        params.put("terminal", ManualReviewConclusions.TERMINAL);
        List<ConsoleViews.ManualReviewLogRow> items = jdbc.sql(LOG_COLUMNS
                        + LOG_FROM
                        + where
                        + " ORDER BY mr.created_at DESC, mr.id DESC LIMIT :limit OFFSET :offset")
                .params(params)
                .query((rs, rowNum) -> mapLog(rs))
                .list();
        return new ConsoleViews.PageResponse<>(items, total, page, size);
    }

    /**
     * 台账汇总（ADR 0120）：一次聚合给四个数，不拆成四个请求。
     *
     * <p>{@code activeStuck} / {@code activeSettled} 只统计生效结案，且都要求单据行存在——
     * 单据缺失（极端情况）不算「已收敛」，否则会把清洗掉的历史记成结案兑现。</p>
     */
    public ConsoleViews.ManualReviewLogOverview overview(String merchantId) {
        Map<String, Object> params = new HashMap<>();
        LogQuery query = new LogQuery(null, null, null, null, null, merchantId);
        String where = logWhere(query, params);
        // 拼接处用普通字符串显式带空格：文本块会吃掉行尾空白，`AND ` + 表达式 会粘成 `ANDCAST(...)`
        String present = "(po.status IS NOT NULL OR ro.status IS NOT NULL)";
        // 同一套 join 里带两个凭证号前缀参数（ADR 0122）：汇总第五格要判断账上有没落点
        params.put("payPrefix", PaymentPosting.PAYMENT_ENTRY_PREFIX);
        params.put("refundPrefix", PaymentPosting.REFUND_ENTRY_PREFIX);
        params.put("manualPrefix", PaymentPosting.MANUAL_ENTRY_PREFIX);
        params.put("reversalPrefix", PaymentPosting.REVERSAL_ENTRY_PREFIX);
        String sql = "SELECT COUNT(*) FILTER (WHERE mr.revoked_at IS NULL) AS active,"
                + " COUNT(*) FILTER (WHERE mr.revoked_at IS NOT NULL) AS revoked,"
                + " COUNT(*) FILTER (WHERE mr.revoked_at IS NULL AND "
                + present
                + " AND "
                + STILL_STUCK
                + ") AS active_stuck,"
                + " COUNT(*) FILTER (WHERE mr.revoked_at IS NULL AND "
                + present
                + " AND NOT "
                + STILL_STUCK
                + ") AS active_settled,"
                + " COUNT(*) FILTER (WHERE mr.revoked_at IS NULL AND mr.conclusion = 'MANUAL_SETTLED' AND NOT "
                + HAS_LEDGER_ENTRY
                + ") AS settled_unbooked"
                + "\n"
                + LOG_FROM
                + where;
        return jdbc.sql(sql)
                .params(params)
                .query((rs, rowNum) -> new ConsoleViews.ManualReviewLogOverview(
                        rs.getLong("active"),
                        rs.getLong("revoked"),
                        rs.getLong("active_stuck"),
                        rs.getLong("active_settled"),
                        rs.getLong("settled_unbooked")))
                .single();
    }

    /**
     * 自动链（`JE-PAY-` / `JE-REFUND-`）是否已有凭证（ADR 0123 的前置条件）。
     *
     * <p>自动凭证天然唯一，精确匹配足够。两个前缀与同一个单号拼接（支付单号 `PO-`、退款单号 `RF-`
     * 天然不同），所以不需要 targetType。渠道后来回调成功了会写 `JE-PAY-`，那时再补账就是重复记账。</p>
     */
    public boolean hasAutoEntry(String targetId) {
        return Boolean.TRUE.equals(
                jdbc.sql("SELECT EXISTS (SELECT 1 FROM journal_entry je WHERE je.entry_no IN (:pay, :refund))")
                        .param("pay", PaymentPosting.PAYMENT_ENTRY_PREFIX + targetId)
                        .param("refund", PaymentPosting.REFUND_ENTRY_PREFIX + targetId)
                        .query(Boolean.class)
                        .single());
    }

    /**
     * 人工链是否还有**生效**（未被红冲）的补账凭证（ADR 0128）。
     *
     * <p>按 {@code subject_no} 取家族而不是拼凭证号：同一张单可能补过多次（{@code #2}、{@code #3}），
     * 精确匹配会漏掉后面的。全部被红冲时返回 {@code false}，补账入口据此允许重新补一张。</p>
     */
    public boolean hasLiveManualEntry(String targetId) {
        return Boolean.TRUE.equals(jdbc.sql(
                        """
                        SELECT EXISTS (
                            SELECT 1 FROM journal_entry je
                            WHERE je.subject_no = :targetId
                              AND je.entry_no LIKE :manualPrefix || '%'
                              AND NOT EXISTS (
                                  SELECT 1 FROM journal_entry r
                                  WHERE r.entry_no = :reversalPrefix || je.entry_no)
                        )
                        """)
                .param("targetId", targetId)
                .param("manualPrefix", PaymentPosting.MANUAL_ENTRY_PREFIX)
                .param("reversalPrefix", PaymentPosting.REVERSAL_ENTRY_PREFIX)
                .query(Boolean.class)
                .single());
    }

    private String logWhere(LogQuery query, Map<String, Object> params) {
        StringBuilder where = new StringBuilder(" WHERE 1 = 1");
        if (query.unbooked()) {
            // 只有 MANUAL_SETTLED 声称资金在系统外动过，只有它对「账上没有」敏感（ADR 0122）
            where.append(" AND mr.revoked_at IS NULL AND mr.conclusion = 'MANUAL_SETTLED'");
            where.append(" AND NOT ").append(HAS_LEDGER_ENTRY);
        }
        if (query.targetType() != null) {
            where.append(" AND mr.target_type = :targetType");
            params.put("targetType", query.targetType());
        }
        if (query.conclusion() != null) {
            where.append(" AND mr.conclusion = :conclusion");
            params.put("conclusion", query.conclusion());
        }
        if ("ACTIVE".equals(query.reviewStatus())) {
            where.append(" AND mr.revoked_at IS NULL");
        } else if ("REVOKED".equals(query.reviewStatus())) {
            where.append(" AND mr.revoked_at IS NOT NULL");
        }
        if (query.from() != null) {
            where.append(" AND mr.created_at >= :fromTs");
            params.put("fromTs", Timestamp.from(query.from()));
        }
        if (query.to() != null) {
            where.append(" AND mr.created_at < :toTs");
            params.put("toTs", Timestamp.from(query.to()));
        }
        if (query.merchantId() != null) {
            where.append(" AND COALESCE(po.merchant_id, rp.merchant_id) = :merchantId");
            params.put("merchantId", query.merchantId());
        }
        return where.toString();
    }

    private ConsoleViews.ManualReviewLogRow mapLog(ResultSet rs) throws SQLException {
        Timestamp revokedAt = rs.getTimestamp("revoked_at");
        Timestamp createdAt = rs.getTimestamp("created_at");
        Long amountMinor = rs.getObject("amount_minor", Long.class);
        return new ConsoleViews.ManualReviewLogRow(
                rs.getString("id"),
                rs.getString("target_type"),
                rs.getString("target_id"),
                rs.getString("conclusion"),
                rs.getString("note"),
                rs.getString("actor"),
                createdAt == null ? null : createdAt.toInstant(),
                revokedAt != null,
                revokedAt == null ? null : revokedAt.toInstant(),
                rs.getString("revoked_by"),
                rs.getString("revoke_reason"),
                rs.getString("order_status"),
                rs.getBoolean("still_stuck"),
                rs.getBoolean("stops_retry"),
                rs.getBoolean("has_ledger_entry"),
                rs.getString("ledger_entry_no"),
                rs.getBoolean("entry_reversed"),
                amountMinor,
                rs.getString("currency"),
                rs.getString("merchant_id"));
    }

    /**
     * 台账过滤条件（ADR 0120）。{@code reviewStatus} 只接受 {@code ACTIVE} / {@code REVOKED}，
     * 与单据状态无关——这个词在台账语境里专指「结案还有没有效」。
     */
    public record LogQuery(
            String targetType,
            String conclusion,
            String reviewStatus,
            Instant from,
            Instant to,
            String merchantId,
            /** 只看「线下已了结但账上无凭证」的行（ADR 0122）；本仓库其余构造点传 false。 */
            boolean unbooked) {

        /** 老调用方（不过滤账本留痕）的便捷构造。 */
        public LogQuery(
                String targetType,
                String conclusion,
                String reviewStatus,
                Instant from,
                Instant to,
                String merchantId) {
            this(targetType, conclusion, reviewStatus, from, to, merchantId, false);
        }
    }

    /** 台账读模型：比列表投影多带撤销信息，供撤销端点回显。 */
    public record Row(
            long id,
            String targetType,
            String targetId,
            String conclusion,
            String note,
            String actor,
            Instant createdAt,
            Instant revokedAt) {}

    private ConsoleViews.ManualReviewSummary map(ResultSet rs) throws SQLException {
        return new ConsoleViews.ManualReviewSummary(
                rs.getString("id"),
                rs.getString("target_type"),
                rs.getString("target_id"),
                rs.getString("conclusion"),
                rs.getString("note"),
                rs.getString("actor"),
                rs.getTimestamp("created_at").toInstant());
    }
}
