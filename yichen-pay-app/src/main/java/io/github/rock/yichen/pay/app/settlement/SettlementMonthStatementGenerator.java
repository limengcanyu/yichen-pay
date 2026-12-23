package io.github.rock.yichen.pay.app.settlement;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.NoSuchElementException;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 单份月度对账单的生成内核（ADR 0100、0101）。
 *
 * <p>单独成类只为一件事：<b>批量出单要对每个商户各开一个事务</b>。放在
 * {@link SettlementMonthStatementServiceImpl} 里由批量方法自调用会绕过 Spring 代理，
 * 变成"整批一个事务"——一家失败就全回滚，与 ADR 0101「部分成功」直接冲突。</p>
 *
 * <p>口径全部来自 {@link SettlementMonthlyQuery}：与月报、批次对账单同一段 SQL。</p>
 */
@Service
public class SettlementMonthStatementGenerator {

    /** 生成时一次取全的事件上限：一个月一个商户的事件量级在百以内，取一千足够且不至于失控。 */
    static final int EVENT_SCAN_LIMIT = 1000;

    private final SettlementMonthlyQuery monthlyQuery;
    private final SettlementMonthStatementRepository statements;
    private final Clock clock;
    private final ZoneId zone;

    public SettlementMonthStatementGenerator(
            SettlementMonthlyQuery monthlyQuery,
            SettlementMonthStatementRepository statements,
            Clock clock,
            @Value("${yichen.reconciliation.zone:Asia/Shanghai}") String zone) {
        this.monthlyQuery = monthlyQuery;
        this.statements = statements;
        this.clock = clock;
        this.zone = ZoneId.of(zone);
    }

    /**
     * 一户一份。
     *
     * @param created {@code true} 表示本轮真的插了一条；{@code false} 表示命中指纹、返回的是既有单据
     */
    public record Outcome(SettlementMonthStatement.Detail detail, boolean created) {}

    /**
     * 为「商户 + 币种 + 月份」生成一份：内容没变返回既有那份，没有资金流则抛
     * {@link SettlementRejectedException}。
     */
    @Transactional
    public Outcome generate(
            String merchantId, String currency, YearMonth month, String generatedBy, String scopeMerchantId) {
        String targetMerchant = requireText(merchantId, "商户号不能为空");
        if (scopeMerchantId != null && !scopeMerchantId.equals(targetMerchant)) {
            // 越权与不存在统一 404：不让人靠 403 探出别的商户存不存在
            throw new NoSuchElementException("商户不存在: " + targetMerchant);
        }
        String targetCurrency = requireText(currency, "币种不能为空").toUpperCase(Locale.ROOT);
        if (month == null) {
            throw new IllegalArgumentException("月份不能为空");
        }

        LocalDate from = month.atDay(1);
        LocalDate to = month.plusMonths(1).atDay(1);
        SettlementMonthlyQuery.Report report = monthlyQuery.report(from, to, zone, targetMerchant, EVENT_SCAN_LIMIT);
        SettlementMonthlyQuery.Bucket bucket = report.totals().stream()
                .filter(item -> item.currency().equalsIgnoreCase(targetCurrency))
                .findFirst()
                // 没有资金流就不出单：空单对商户没有信息量，只会让人以为"结算了但金额是 0"（ADR 0100 决策 3）
                .orElseThrow(() -> new SettlementRejectedException(
                        "商户 " + targetMerchant + " 在 " + month + " 没有 " + targetCurrency + " 的结算资金，不能出月度对账单"));

        SettlementMonthStatement existing = statements
                .findByFingerprint(
                        targetMerchant,
                        report.month(),
                        bucket.currency(),
                        bucket.settledCount() + bucket.reversedCount(),
                        bucket.settledMinor(),
                        bucket.reversedMinor())
                .orElse(null);
        if (existing != null) {
            // 内容没变就返回既有那份：手抖点两次不该在商户那里变成两份凭证（ADR 0100 决策 4）
            return new Outcome(new SettlementMonthStatement.Detail(existing, statements.items(existing.id())), false);
        }

        List<SettlementMonthlyQuery.Event> events = report.events().stream()
                .filter(event -> event.currency().equalsIgnoreCase(targetCurrency))
                // 明细顺序必须稳定：同一份内容两次生成不该出现两种排法
                .sorted(Comparator.comparing(SettlementMonthlyQuery.Event::occurredAt)
                        .thenComparing(SettlementMonthlyQuery.Event::batchId)
                        .thenComparing(SettlementMonthlyQuery.Event::direction))
                .toList();
        List<SettlementMonthStatement.Item> items = new ArrayList<>(events.size());
        int lineNo = 1;
        for (SettlementMonthlyQuery.Event event : events) {
            items.add(new SettlementMonthStatement.Item(
                    lineNo++,
                    event.direction(),
                    event.batchId(),
                    event.batchStatus(),
                    event.currency(),
                    event.periodStart(),
                    event.periodEnd(),
                    event.netMinor(),
                    event.journalEntryNo(),
                    event.reversalEntryNo(),
                    event.occurredAt()));
        }

        Instant now = clock.instant();
        SettlementMonthStatement statement = new SettlementMonthStatement(
                nextId(),
                targetMerchant,
                bucket.currency(),
                report.month(),
                report.monthStart(),
                report.monthEndExclusive(),
                bucket.settledCount(),
                bucket.settledMinor(),
                bucket.reversedCount(),
                bucket.reversedMinor(),
                bucket.netMinor(),
                items.size(),
                now,
                generatedBy == null || generatedBy.isBlank() ? "unknown" : generatedBy.trim());
        statements.insert(statement, items);
        return new Outcome(new SettlementMonthStatement.Detail(statement, items), true);
    }

    /** 单据号：{@code MS-} 前缀 + 8 位随机串，与 {@code SS-} 同思路，不把业务含义压进主键。 */
    private static String nextId() {
        String suffix =
                UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase(Locale.ROOT);
        return "MS-" + suffix;
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field);
        }
        return value.trim();
    }
}
