package io.github.rock.yichen.pay.app.infrastructure.persistence;

import io.github.rock.yichen.pay.app.settlement.SettlementDiffGate;
import java.sql.Date;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 出账前对账差异计数（ADR 0097）。
 *
 * <p>一条聚合 SQL 数完，不做 N 次查询：批次出账是低频动作，但这条 SQL 在运营连着核几个批次时会重复跑，
 * 分组计数能顺带把「是哪几类差异」直接给到报文里。</p>
 */
@Repository
public class JdbcSettlementDiffGate implements SettlementDiffGate {

    private final JdbcClient jdbc;

    public JdbcSettlementDiffGate(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public OpenDiffs openDiffs(String merchantId, String currency, LocalDate from, LocalDate to) {
        // 币种为 null 的明细也算：早期对账数据可能没记币种，漏掉它等于给差异开后门
        Map<String, Integer> byType = new LinkedHashMap<>();
        jdbc.sql(
                        """
                        SELECT t.diff_type, count(*) AS ticket_count
                        FROM recon_diff_ticket t
                        JOIN recon_item i ON i.id = t.recon_item_id
                        JOIN recon_batch b ON b.id = t.batch_id
                        WHERE t.status = 'OPEN'
                          AND i.merchant_id = :merchantId
                          AND (i.currency IS NULL OR i.currency = :currency)
                          AND b.biz_date >= :from AND b.biz_date < :to
                        GROUP BY t.diff_type
                        ORDER BY t.diff_type
                        """)
                .param("merchantId", merchantId)
                .param("currency", currency)
                .param("from", Date.valueOf(from))
                .param("to", Date.valueOf(to))
                .query(rs -> {
                    byType.put(rs.getString("diff_type"), rs.getInt("ticket_count"));
                });
        int total = byType.values().stream().mapToInt(Integer::intValue).sum();
        return new OpenDiffs(total, byType);
    }
}
