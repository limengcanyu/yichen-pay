package io.github.rock.yichen.pay.app.settlement;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.NoSuchElementException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * 月度对账单用例实现（ADR 0100、0101）。
 *
 * <p>与批次对账单（ADR 0096）同一件事：<b>拍快照</b>。区别只是取数口径——这里复用月报的
 * {@link SettlementMonthlyQuery}，所以"月报看到的数"和"发出去的单据"永远一致。</p>
 *
 * <p>单份生成落在 {@link SettlementMonthStatementGenerator}（每户一个事务）；本类只做切片、校验与批量编排。
 * 批量不做第二套口径判断：逐户调用的就是同一个生成内核，指纹幂等与空月拒绝的语义完全一致。</p>
 */
@Service
public class SettlementMonthStatementServiceImpl implements SettlementMonthStatementService {

    /** 单据列表上限：月度对账单是偶发动作，几十份已经异常。 */
    static final int MAX_LIST_LIMIT = 200;

    /** 批量一次最多处理 500 户（ADR 0101 决策 5）：再多就不是运营动作，而是批处理任务。 */
    static final int MAX_BATCH_MERCHANTS = 500;

    private final SettlementMonthlyQuery monthlyQuery;
    private final SettlementMonthStatementRepository statements;
    private final SettlementMonthStatementGenerator generator;
    private final ZoneId zone;

    public SettlementMonthStatementServiceImpl(
            SettlementMonthlyQuery monthlyQuery,
            SettlementMonthStatementRepository statements,
            SettlementMonthStatementGenerator generator,
            @Value("${yichen.reconciliation.zone:Asia/Shanghai}") String zone) {
        this.monthlyQuery = monthlyQuery;
        this.statements = statements;
        this.generator = generator;
        this.zone = ZoneId.of(zone);
    }

    @Override
    public SettlementMonthStatement.Detail generate(
            String merchantId, String currency, YearMonth month, String generatedBy, String scopeMerchantId) {
        return generator
                .generate(merchantId, currency, month, generatedBy, scopeMerchantId)
                .detail();
    }

    @Override
    public SettlementMonthStatement.Batch generateBatch(
            String currency, YearMonth month, List<String> merchantIds, String generatedBy, int limit) {
        String targetCurrency = requireText(currency, "币种不能为空").toUpperCase(Locale.ROOT);
        if (month == null) {
            throw new IllegalArgumentException("月份不能为空");
        }
        if (limit < 1 || limit > MAX_BATCH_MERCHANTS) {
            throw new IllegalArgumentException("limit 必须在 1.." + MAX_BATCH_MERCHANTS + " 之间");
        }

        List<String> targets = resolveTargets(targetCurrency, month, merchantIds, limit);
        List<SettlementMonthStatement.BatchItem> items = new ArrayList<>(targets.size());
        int created = 0;
        int reused = 0;
        int skipped = 0;
        int failed = 0;
        for (String merchantId : targets) {
            try {
                SettlementMonthStatementGenerator.Outcome outcome =
                        generator.generate(merchantId, targetCurrency, month, generatedBy, null);
                SettlementMonthStatement statement = outcome.detail().statement();
                if (outcome.created()) {
                    created++;
                    items.add(new SettlementMonthStatement.BatchItem(
                            merchantId, "CREATED", statement.id(), statement.netMinor(), null));
                } else {
                    reused++;
                    items.add(new SettlementMonthStatement.BatchItem(
                            merchantId, "REUSED", statement.id(), statement.netMinor(), "内容未变，返回既有单据"));
                }
            } catch (SettlementRejectedException e) {
                // 没有资金流不是错误：枚举模式会自然带上「只有冲红」或「净额为 0」的商户
                skipped++;
                items.add(new SettlementMonthStatement.BatchItem(merchantId, "SKIPPED", null, null, e.getMessage()));
            } catch (RuntimeException e) {
                // 单户失败不中断整批：月末能出的先出，剩下的运营看着逐户结论补（ADR 0101 决策 3）
                failed++;
                items.add(new SettlementMonthStatement.BatchItem(
                        merchantId, "FAILED", null, null, e.getClass().getSimpleName() + ": " + e.getMessage()));
            }
        }
        return new SettlementMonthStatement.Batch(
                month.toString(), targetCurrency, targets.size(), created, reused, skipped, failed, List.copyOf(items));
    }

    /**
     * 出单对象：显式列表去重保序，省略则按归月规则枚举。
     *
     * <p>不存在性校验在控制器做（与单份生成同一处），这里只保证列表干净且不超上限。</p>
     */
    private List<String> resolveTargets(String currency, YearMonth month, List<String> merchantIds, int limit) {
        if (merchantIds == null || merchantIds.isEmpty()) {
            LocalDate from = month.atDay(1);
            LocalDate to = month.plusMonths(1).atDay(1);
            return monthlyQuery.merchantIdsWithActivity(from, to, zone, currency, limit);
        }
        LinkedHashSet<String> distinct = new LinkedHashSet<>();
        for (String merchantId : merchantIds) {
            if (merchantId != null && !merchantId.isBlank()) {
                distinct.add(merchantId.trim());
            }
        }
        if (distinct.isEmpty()) {
            throw new IllegalArgumentException("商户号不能全部为空");
        }
        if (distinct.size() > MAX_BATCH_MERCHANTS) {
            throw new IllegalArgumentException("一次最多为 " + MAX_BATCH_MERCHANTS + " 个商户出单");
        }
        return List.copyOf(distinct);
    }

    @Override
    public List<SettlementMonthStatement> list(
            String merchantId, String month, String currency, String scopeMerchantId, int limit) {
        if (limit < 1 || limit > MAX_LIST_LIMIT) {
            throw new IllegalArgumentException("limit 必须在 1.." + MAX_LIST_LIMIT + " 之间");
        }
        String effectiveMerchant = scopeMerchantId != null ? scopeMerchantId : blankToNull(merchantId);
        String effectiveCurrency = blankToNull(currency);
        return statements.list(
                effectiveMerchant,
                blankToNull(month),
                effectiveCurrency == null ? null : effectiveCurrency.toUpperCase(Locale.ROOT),
                limit);
    }

    @Override
    public SettlementMonthStatement.Detail detail(String statementId, String scopeMerchantId) {
        SettlementMonthStatement statement = statements
                .findById(requireText(statementId, "单据号不能为空"))
                .orElseThrow(() -> new NoSuchElementException("月度对账单不存在: " + statementId));
        if (scopeMerchantId != null && !scopeMerchantId.equals(statement.merchantId())) {
            throw new NoSuchElementException("月度对账单不存在: " + statementId);
        }
        return new SettlementMonthStatement.Detail(statement, statements.items(statement.id()));
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field);
        }
        return value.trim();
    }
}
