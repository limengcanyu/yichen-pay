package io.github.rock.yichen.pay.app.infrastructure.persistence;

import io.github.rock.yichen.pay.core.port.ChannelStatementPort.ChannelStatementRecord;
import io.github.rock.yichen.pay.core.port.ChannelStatementPort.Kind;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 渠道资金流水仓储。以 (provider, kind, biz_no) 唯一，重复导入按幂等跳过。
 */
@Repository
public class JdbcChannelStatementRepository {

    private final JdbcClient jdbc;

    public JdbcChannelStatementRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** 批量写入流水，返回实际新增条数；重复流水由唯一约束跳过。 */
    public int insertAll(String provider, List<ChannelStatementRecord> records) {
        int inserted = 0;
        for (ChannelStatementRecord record : records) {
            inserted += jdbc.sql(
                            """
                            INSERT INTO channel_statement (
                                provider, kind, biz_no, amount_minor, currency, status, occurred_at)
                            VALUES (
                                :provider, :kind, :bizNo, :amountMinor, :currency, :status, :occurredAt)
                            ON CONFLICT (provider, kind, biz_no) DO NOTHING
                            """)
                    .param("provider", provider)
                    .param("kind", record.kind().name())
                    .param("bizNo", record.bizNo())
                    .param("amountMinor", record.amountMinor())
                    .param("currency", record.currency())
                    .param("status", record.status())
                    .param("occurredAt", Timestamp.from(record.occurredAt()))
                    .update();
        }
        return inserted;
    }

    /** 查询 [fromInclusive, toExclusive) 内的渠道流水。 */
    public List<ChannelStatementRecord> findBetween(String provider, Instant fromInclusive, Instant toExclusive) {
        return jdbc.sql(
                        """
                        SELECT kind, biz_no, amount_minor, currency, status, occurred_at
                        FROM channel_statement
                        WHERE provider = :provider
                          AND occurred_at >= :fromInclusive AND occurred_at < :toExclusive
                        ORDER BY occurred_at, biz_no
                        """)
                .param("provider", provider)
                .param("fromInclusive", Timestamp.from(fromInclusive))
                .param("toExclusive", Timestamp.from(toExclusive))
                .query((rs, rowNum) -> new ChannelStatementRecord(
                        Kind.valueOf(rs.getString("kind")),
                        rs.getString("biz_no"),
                        rs.getLong("amount_minor"),
                        rs.getString("currency"),
                        rs.getString("status"),
                        rs.getTimestamp("occurred_at").toInstant()))
                .list();
    }

    /** 清空指定渠道的流水，供演示与测试重置使用。 */
    public int deleteAll(String provider) {
        return jdbc.sql("DELETE FROM channel_statement WHERE provider = :provider")
                .param("provider", provider)
                .update();
    }
}
