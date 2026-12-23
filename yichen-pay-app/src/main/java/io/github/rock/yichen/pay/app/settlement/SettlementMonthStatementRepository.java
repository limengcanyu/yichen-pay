package io.github.rock.yichen.pay.app.settlement;

import java.util.List;
import java.util.Optional;

/**
 * 月度对账单仓储（ADR 0100）。
 *
 * <p>只有 {@code insert} 与查询：月度对账单是只增不改的快照，不提供 update / delete。
 * {@code findByFingerprint} 服务于幂等——事件数、出账合计、冲红合计三者相同即视为同一份内容。</p>
 */
public interface SettlementMonthStatementRepository {

    /** 同事务写入头与事件行；{@code items} 的 {@code lineNo} 必须从 1 连续递增。 */
    void insert(SettlementMonthStatement statement, List<SettlementMonthStatement.Item> items);

    Optional<SettlementMonthStatement> findById(String statementId);

    /** 同商户、同月、同币种下内容指纹相同的最新一份（幂等判据）。 */
    Optional<SettlementMonthStatement> findByFingerprint(
            String merchantId, String month, String currency, int eventCount, long settledMinor, long reversedMinor);

    /** 同商户、同月、同币种的历史单据，生成时间倒序。 */
    List<SettlementMonthStatement> list(String merchantId, String month, String currency, int limit);

    List<SettlementMonthStatement.Item> items(String statementId);
}
