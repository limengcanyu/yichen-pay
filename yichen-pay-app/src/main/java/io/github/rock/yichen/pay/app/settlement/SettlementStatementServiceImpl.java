package io.github.rock.yichen.pay.app.settlement;

import io.github.rock.yichen.pay.core.port.SettlementRepository;
import io.github.rock.yichen.pay.core.settlement.SettlementBatch;
import io.github.rock.yichen.pay.core.settlement.SettlementStatus;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 结算对账单用例实现（ADR 0096）。
 *
 * <p>核心是一件事：<b>拍快照</b>。批次头的金额、状态、凭证号与逐笔明细整份复制进对账单表，
 * 之后批次被冲红或同区间重新生成，都不会改动已发出的那份文件——商户手里的数必须一直对得上。</p>
 */
@Service
public class SettlementStatementServiceImpl implements SettlementStatementService {

    /** 可以出对账单的批次状态：认过的数才会发出去。 */
    private static final Set<SettlementStatus> STATEMENT_ALLOWED =
            Set.of(SettlementStatus.CONFIRMED, SettlementStatus.SETTLED, SettlementStatus.REVERSED);

    /** 单批次对账单列表上限：对账单是偶发动作，几十份已经异常。 */
    static final int MAX_LIST_LIMIT = 200;

    private final SettlementRepository batches;
    private final SettlementStatementRepository statements;
    private final Clock clock;

    public SettlementStatementServiceImpl(
            SettlementRepository batches, SettlementStatementRepository statements, Clock clock) {
        this.batches = batches;
        this.statements = statements;
        this.clock = clock;
    }

    @Override
    @Transactional
    public SettlementStatement.Detail generate(String batchId, String generatedBy, String scopeMerchantId) {
        SettlementBatch batch = requireBatch(batchId, scopeMerchantId);
        if (!STATEMENT_ALLOWED.contains(batch.status())) {
            // DRAFT 的金额还会变（生成时账本还在动），VOID 已作废：两种发出去都会打脸
            throw new SettlementRejectedException(
                    "只有已确认、已出账或已冲红的结算批次才能出对账单，当前状态: " + batch.status() + " (" + batch.id() + ")");
        }

        Instant now = clock.instant();
        List<SettlementBatch.Item> batchItems = batches.items(batch.id()).stream()
                // 明细顺序必须稳定：对账单要能被逐行核对，两次生成同批次不该出现两种排法
                .sorted(Comparator.comparing(SettlementBatch.Item::occurredAt)
                        .thenComparing(SettlementBatch.Item::entryNo))
                .toList();
        List<SettlementStatement.Item> items = new ArrayList<>(batchItems.size());
        int lineNo = 1;
        for (SettlementBatch.Item item : batchItems) {
            items.add(new SettlementStatement.Item(
                    lineNo++,
                    item.entryNo(),
                    item.kind().name(),
                    item.amountMinor(),
                    item.currency(),
                    item.occurredAt()));
        }

        SettlementStatement statement = new SettlementStatement(
                nextId(),
                batch.id(),
                batch.merchantId(),
                batch.currency(),
                batch.periodStart(),
                batch.periodEnd(),
                batch.paidMinor(),
                batch.refundedMinor(),
                batch.netMinor(),
                items.size(),
                batch.status().name(),
                batch.journalEntryNo(),
                batch.reversalEntryNo(),
                now,
                generatedBy == null || generatedBy.isBlank() ? "unknown" : generatedBy.trim());
        statements.insert(statement, items);
        return new SettlementStatement.Detail(statement, items);
    }

    @Override
    public List<SettlementStatement> list(String batchId, String scopeMerchantId, int limit) {
        if (limit < 1 || limit > MAX_LIST_LIMIT) {
            throw new IllegalArgumentException("limit 必须在 1.." + MAX_LIST_LIMIT + " 之间");
        }
        // 先校验批次归属：对账单列表挂在批次下，越权不该从「列表为空」透出任何信息
        SettlementBatch batch = requireBatch(batchId, scopeMerchantId);
        return statements.listByBatch(batch.id(), limit);
    }

    @Override
    public SettlementStatement.Detail detail(String statementId, String scopeMerchantId) {
        SettlementStatement statement = statements
                .findById(requireText(statementId, "对账单号不能为空"))
                .orElseThrow(() -> new NoSuchElementException("对账单不存在: " + statementId));
        if (scopeMerchantId != null && !scopeMerchantId.equals(statement.merchantId())) {
            throw new NoSuchElementException("对账单不存在: " + statementId);
        }
        return new SettlementStatement.Detail(statement, statements.items(statement.id()));
    }

    private SettlementBatch requireBatch(String batchId, String scopeMerchantId) {
        SettlementBatch batch = batches.findById(requireText(batchId, "批次号不能为空"))
                .orElseThrow(() -> new NoSuchElementException("结算批次不存在: " + batchId));
        if (scopeMerchantId != null && !scopeMerchantId.equals(batch.merchantId())) {
            throw new NoSuchElementException("结算批次不存在: " + batchId);
        }
        return batch;
    }

    /** 对账单号：{@code SS-} 前缀 + 8 位随机串，同 {@code STL-} 的思路不把业务含义压进主键。 */
    private String nextId() {
        String suffix =
                UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase(Locale.ROOT);
        return "SS-" + suffix;
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field);
        }
        return value.trim();
    }
}
