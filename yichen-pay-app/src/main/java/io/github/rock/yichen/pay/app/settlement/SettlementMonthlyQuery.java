package io.github.rock.yichen.pay.app.settlement;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 结算按月归集的唯一来源（ADR 0099、0100）。
 *
 * <p>「哪些事件属于这个月」只有这一处规则：出账计 {@code settled_at}、冲红计 {@code reversed_at}、
 * 只算净额大于 0 的批次、月份边界按 {@code yichen.reconciliation.zone} 换算。
 * 月报页面与月度对账单生成共用本类——两边各写一套 SQL，迟早会出现「月报说 380、对账单写 360」。</p>
 */
@Repository
public class SettlementMonthlyQuery {

    private final JdbcClient jdbc;

    public SettlementMonthlyQuery(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** 一个币种在当月的五个数：出账两列、冲红两列，净额由两者相减得到。 */
    public record Bucket(
            String currency,
            int settledCount,
            long settledMinor,
            int reversedCount,
            long reversedMinor,
            long netMinor) {}

    /** 一条资金事件：出账或冲红，金额恒为正，方向由 {@code direction} 表达。 */
    public record Event(
            String batchId,
            String merchantId,
            String merchantName,
            String currency,
            LocalDate periodStart,
            LocalDate periodEnd,
            long netMinor,
            String direction,
            String batchStatus,
            String journalEntryNo,
            String reversalEntryNo,
            Instant occurredAt) {}

    /** 一个月的汇总：按币种分桶 + 事件流（倒序，最多 {@code limit} 条）。 */
    public record Report(
            String month, LocalDate monthStart, LocalDate monthEndExclusive, List<Bucket> totals, List<Event> events) {}

    /**
     * 按月汇总。
     *
     * @param monthStart       当月 1 日（含）
     * @param monthEndExclusive 次月 1 日（不含）
     * @param zone             月份边界所用时区
     * @param merchantId       商户切片；{@code null} 为全平台
     * @param limit            事件流上限；{@code totals} 不受它影响
     */
    public Report report(LocalDate monthStart, LocalDate monthEndExclusive, ZoneId zone, String merchantId, int limit) {
        String where = where(merchantId);
        Map<String, Object> params = new LinkedHashMap<>();
        // Instant 不能直接绑定，JdbcClient 猜不出实例类型（ADR 0096 的坑）
        params.put("from", Timestamp.from(monthStart.atStartOfDay(zone).toInstant()));
        params.put("to", Timestamp.from(monthEndExclusive.atStartOfDay(zone).toInstant()));
        if (merchantId != null) {
            params.put("merchantId", merchantId);
        }

        List<Bucket> totals = jdbc.sql(
                        """
                        SELECT e.currency,
                               COUNT(*) FILTER (WHERE e.direction = 'SETTLE') AS settled_count,
                               COALESCE(SUM(e.net_minor) FILTER (WHERE e.direction = 'SETTLE'), 0) AS settled_minor,
                               COUNT(*) FILTER (WHERE e.direction = 'REVERSE') AS reversed_count,
                               COALESCE(SUM(e.net_minor) FILTER (WHERE e.direction = 'REVERSE'), 0) AS reversed_minor
                        FROM ("""
                                + union(where)
                                + """
                        ) e
                        GROUP BY e.currency
                        ORDER BY e.currency""")
                .params(params)
                .query((rs, rowNum) -> new Bucket(
                        rs.getString("currency"),
                        rs.getInt("settled_count"),
                        rs.getLong("settled_minor"),
                        rs.getInt("reversed_count"),
                        rs.getLong("reversed_minor"),
                        rs.getLong("settled_minor") - rs.getLong("reversed_minor")))
                .list();

        params.put("limit", limit);
        List<Event> events = jdbc.sql(
                        "SELECT e.* FROM (" + union(where) + ") e ORDER BY e.occurred_at DESC LIMIT :limit")
                .params(params)
                .query((rs, rowNum) -> new Event(
                        rs.getString("batch_id"),
                        rs.getString("merchant_id"),
                        rs.getString("merchant_name"),
                        rs.getString("currency"),
                        rs.getDate("period_start").toLocalDate(),
                        rs.getDate("period_end").toLocalDate(),
                        rs.getLong("net_minor"),
                        rs.getString("direction"),
                        rs.getString("status"),
                        rs.getString("journal_entry_no"),
                        rs.getString("reversal_entry_no"),
                        rs.getTimestamp("occurred_at").toInstant()))
                .list();

        return new Report(monthStart.toString().substring(0, 7), monthStart, monthEndExclusive, totals, events);
    }

    /**
     * 当月该币种「有资金流」的商户清单（ADR 0101）：批量出单的候选来源。
     *
     * <p>刻意复用同一段归月 SQL——批量出单能想到的商户，必须和月报里看得到的商户是同一批。
     * 只按 {@code merchant_id} 去重排序，不在这里判断「净额是否大于 0」：那是逐户出单时
     * {@code generate} 的职责，枚举阶段多做一层判断就会和单据口径出现两份规则。</p>
     */
    public List<String> merchantIdsWithActivity(
            LocalDate monthStart, LocalDate monthEndExclusive, ZoneId zone, String currency, int limit) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("from", Timestamp.from(monthStart.atStartOfDay(zone).toInstant()));
        params.put("to", Timestamp.from(monthEndExclusive.atStartOfDay(zone).toInstant()));
        params.put("currency", currency);
        params.put("limit", limit);
        return jdbc.sql("SELECT DISTINCT e.merchant_id FROM (" + union("") + ") e WHERE e.currency = :currency"
                        + " ORDER BY e.merchant_id LIMIT :limit")
                .params(params)
                .query(String.class)
                .list();
    }

    /**
     * 出账与冲红两条事件分支：列必须完全对齐才能 {@code UNION ALL}。
     *
     * <p>三条分支的拼接处都显式写 {@code \n}：文本块会剥掉开头换行，靠缩进拼接会得到
     * {@code 0UNION ALL}（本仓库在这个坑上翻过好几次，ADR 0098、0099 各踩了一次）。</p>
     */
    private static String union(String where) {
        String settle =
                """
                       SELECT sb.id AS batch_id, sb.merchant_id, m.name AS merchant_name, sb.currency,
                              sb.period_start, sb.period_end,
                              sb.paid_minor - sb.refunded_minor AS net_minor,
                              'SETTLE' AS direction, sb.status, sb.journal_entry_no, sb.reversal_entry_no,
                              sb.settled_at AS occurred_at
                       FROM settlement_batch sb
                       LEFT JOIN merchant m ON m.id = sb.merchant_id
                       WHERE sb.settled_at >= :from AND sb.settled_at < :to
                         AND sb.paid_minor - sb.refunded_minor > 0""";
        String reverse =
                """
                         UNION ALL
                         SELECT sb.id AS batch_id, sb.merchant_id, m.name AS merchant_name, sb.currency,
                                sb.period_start, sb.period_end,
                                sb.paid_minor - sb.refunded_minor AS net_minor,
                                'REVERSE' AS direction, sb.status, sb.journal_entry_no, sb.reversal_entry_no,
                                sb.reversed_at AS occurred_at
                         FROM settlement_batch sb
                         LEFT JOIN merchant m ON m.id = sb.merchant_id
                         WHERE sb.reversed_at >= :from AND sb.reversed_at < :to
                           AND sb.paid_minor - sb.refunded_minor > 0""";
        return settle + where + "\n" + reverse + where;
    }

    /** 商户切片的公共谓词。尾随空格不能省：拼在文本块后面会被吃掉，粘成 `merchantIdUNION`。 */
    private static String where(String merchantId) {
        return merchantId == null ? "" : " AND sb.merchant_id = :merchantId ";
    }
}
