package io.github.rock.yichen.pay.app.settlement;

import java.util.List;
import java.util.Optional;

/**
 * 结算对账单仓储（ADR 0096）。
 *
 * <p>刻意只有 {@code insert} 与查询：对账单是只增不改的快照，不提供 update / delete——
 * 「发出去的那份数」一旦能被改写，快照就没意义了。</p>
 */
public interface SettlementStatementRepository {

    /** 同事务写入头与明细；{@code items} 的 {@code lineNo} 必须从 1 连续递增。 */
    void insert(SettlementStatement statement, List<SettlementStatement.Item> items);

    Optional<SettlementStatement> findById(String statementId);

    /** 某批次的全部对账单，生成时间倒序。 */
    List<SettlementStatement> listByBatch(String batchId, int limit);

    List<SettlementStatement.Item> items(String statementId);
}
