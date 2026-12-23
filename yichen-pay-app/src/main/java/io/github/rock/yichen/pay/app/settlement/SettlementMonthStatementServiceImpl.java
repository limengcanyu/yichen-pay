package io.github.rock.yichen.pay.app.settlement;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.TreeSet;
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
        SettlementMonthStatement statement = requireStatement(statementId, scopeMerchantId);
        return new SettlementMonthStatement.Detail(statement, statements.items(statement.id()));
    }

    /**
     * 漂移自检（ADR 0105）：快照五项与当期重算逐项对照。
     *
     * <p>重算走的是月报同一段归月 SQL，区间取快照里的两个日期而不是从 {@code month} 重新推——
     * 单据写的是哪一天，就不该被重新解释；时区用当前配置，改了配置产生的偏移是真实差异、应该被看见。</p>
     */
    @Override
    public SettlementMonthStatement.Drift drift(String statementId, String scopeMerchantId) {
        SettlementMonthStatement statement = requireStatement(statementId, scopeMerchantId);
        List<SettlementMonthlyQuery.Bucket> totals = monthlyQuery
                .report(statement.monthStart(), statement.monthEndExclusive(), zone, statement.merchantId(), 0)
                .totals();
        return compare(statement, totals);
    }

    /**
     * 单份比对（ADR 0105）：快照的六项与当期重算的同币种一桶逐项对照。
     *
     * <p>单份自检与整月体检（ADR 0107）共用这一份实现——同一件事不留第二条口径。
     * {@code totals} 由调用方提供，体检因此能对同一商户的多版本单只算一次。</p>
     */
    private SettlementMonthStatement.Drift compare(
            SettlementMonthStatement statement, List<SettlementMonthlyQuery.Bucket> totals) {
        SettlementMonthStatement.DriftTotals stored = new SettlementMonthStatement.DriftTotals(
                statement.settledCount(),
                statement.settledMinor(),
                statement.reversedCount(),
                statement.reversedMinor(),
                statement.netMinor(),
                statement.eventCount());

        SettlementMonthlyQuery.Bucket bucket = totals.stream()
                .filter(item -> statement.currency().equals(item.currency()))
                .findFirst()
                .orElse(null);
        if (bucket == null) {
            // 当期这个月对这家什么都不剩（批次作废或净额归零）——不是「差一点」，是「没有了」
            return new SettlementMonthStatement.Drift(
                    statement.id(),
                    statement.merchantId(),
                    statement.month(),
                    statement.currency(),
                    "GONE",
                    stored,
                    null,
                    List.of());
        }

        SettlementMonthStatement.DriftTotals current = new SettlementMonthStatement.DriftTotals(
                bucket.settledCount(),
                bucket.settledMinor(),
                bucket.reversedCount(),
                bucket.reversedMinor(),
                bucket.netMinor(),
                bucket.settledCount() + bucket.reversedCount());

        List<SettlementMonthStatement.DriftField> fields = new ArrayList<>();
        // 五个都报：netMinor 虽是派生量，但运营第一眼看的就是它
        diff(fields, "settledCount", stored.settledCount(), current.settledCount());
        diff(fields, "settledMinor", stored.settledMinor(), current.settledMinor());
        diff(fields, "reversedCount", stored.reversedCount(), current.reversedCount());
        diff(fields, "reversedMinor", stored.reversedMinor(), current.reversedMinor());
        diff(fields, "netMinor", stored.netMinor(), current.netMinor());
        // eventCount 单列：能抓到「合计没变但事件行换过」的情况
        diff(fields, "eventCount", stored.eventCount(), current.eventCount());

        return new SettlementMonthStatement.Drift(
                statement.id(),
                statement.merchantId(),
                statement.month(),
                statement.currency(),
                fields.isEmpty() ? "MATCH" : "DRIFT",
                stored,
                current,
                fields);
    }

    @Override
    public SettlementMonthStatement.DriftScan driftScan(
            String currency, YearMonth month, String merchantId, int limit) {
        String targetCurrency = requireText(currency, "币种不能为空").toUpperCase(Locale.ROOT);
        if (month == null) {
            throw new IllegalArgumentException("月份不能为空");
        }
        if (limit < 1 || limit > MAX_LIST_LIMIT) {
            throw new IllegalArgumentException("limit 必须在 1.." + MAX_LIST_LIMIT + " 之间");
        }
        String only = blankToNull(merchantId);

        // 只扫已出的单：该出没出是 coverage 的事（ADR 0107 决策 2）
        List<SettlementMonthStatement> issued = statements.list(only, month.toString(), targetCurrency, limit);
        boolean truncated = issued.size() >= limit;

        // 重算按「商户 + 区间」聚合、与单据版本无关：同一户的多版本单共享一次（ADR 0107 决策 3）
        Map<List<String>, List<SettlementMonthlyQuery.Bucket>> recalculated = new HashMap<>();
        int matched = 0;
        int drifted = 0;
        int gone = 0;
        List<SettlementMonthStatement.DriftScanRow> rows = new ArrayList<>();
        for (SettlementMonthStatement statement : issued) {
            List<SettlementMonthlyQuery.Bucket> totals = recalculated.computeIfAbsent(
                    List.of(
                            statement.merchantId(),
                            statement.monthStart().toString(),
                            statement.monthEndExclusive().toString()),
                    key -> monthlyQuery
                            .report(
                                    statement.monthStart(),
                                    statement.monthEndExclusive(),
                                    zone,
                                    statement.merchantId(),
                                    0)
                            .totals());
            SettlementMonthStatement.Drift drift = compare(statement, totals);
            if ("MATCH".equals(drift.status())) {
                matched++;
            } else if ("GONE".equals(drift.status())) {
                gone++;
                rows.add(scanRow(drift));
            } else {
                drifted++;
                rows.add(scanRow(drift));
            }
        }
        // 异常优先：整批没了比数字变了更急（ADR 0107 决策 5）
        rows.sort(Comparator.comparingInt((SettlementMonthStatement.DriftScanRow row) -> scanRank(row.status()))
                .thenComparing(SettlementMonthStatement.DriftScanRow::merchantId)
                .thenComparing(SettlementMonthStatement.DriftScanRow::statementId));
        return new SettlementMonthStatement.DriftScan(
                month.toString(), targetCurrency, issued.size(), matched, drifted, gone, truncated, rows);
    }

    private static SettlementMonthStatement.DriftScanRow scanRow(SettlementMonthStatement.Drift drift) {
        return new SettlementMonthStatement.DriftScanRow(
                drift.statementId(),
                drift.merchantId(),
                drift.month(),
                drift.currency(),
                drift.status(),
                drift.stored(),
                drift.current(),
                drift.fields());
    }

    private static int scanRank(String status) {
        return "GONE".equals(status) ? 0 : 1;
    }

    private static void diff(List<SettlementMonthStatement.DriftField> fields, String name, long stored, long current) {
        if (stored != current) {
            fields.add(new SettlementMonthStatement.DriftField(name, stored, current));
        }
    }

    private SettlementMonthStatement requireStatement(String statementId, String scopeMerchantId) {
        SettlementMonthStatement statement = statements
                .findById(requireText(statementId, "单据号不能为空"))
                .orElseThrow(() -> new NoSuchElementException("月度对账单不存在: " + statementId));
        if (scopeMerchantId != null && !scopeMerchantId.equals(statement.merchantId())) {
            throw new NoSuchElementException("月度对账单不存在: " + statementId);
        }
        return statement;
    }

    @Override
    public SettlementMonthStatement.Coverage coverage(String currency, YearMonth month, String merchantId, int limit) {
        String targetCurrency = requireText(currency, "币种不能为空").toUpperCase(Locale.ROOT);
        if (month == null) {
            throw new IllegalArgumentException("月份不能为空");
        }
        if (limit < 1 || limit > MAX_LIST_LIMIT) {
            throw new IllegalArgumentException("limit 必须在 1.." + MAX_LIST_LIMIT + " 之间");
        }
        String only = blankToNull(merchantId);
        LocalDate monthStart = month.atDay(1);
        LocalDate monthEndExclusive = month.plusMonths(1).atDay(1);

        // 两边都取现成查询：应当出的（月报归月 SQL）与已出的（单据列表），本方法只做对齐
        List<String> activity =
                monthlyQuery.merchantIdsWithActivity(monthStart, monthEndExclusive, zone, targetCurrency, limit);
        List<SettlementMonthStatement> issued = statements.list(only, month.toString(), targetCurrency, limit);
        boolean truncated = activity.size() >= limit || issued.size() >= limit;

        Set<String> expected = new TreeSet<>();
        for (String id : activity) {
            if (only == null || only.equals(id)) {
                expected.add(id);
            }
        }
        Map<String, List<SettlementMonthStatement>> byMerchant = new HashMap<>();
        for (SettlementMonthStatement statement : issued) {
            byMerchant
                    .computeIfAbsent(statement.merchantId(), key -> new ArrayList<>())
                    .add(statement);
        }

        Set<String> merchants = new TreeSet<>(expected);
        merchants.addAll(byMerchant.keySet());

        List<SettlementMonthStatement.CoverageRow> rows = new ArrayList<>(merchants.size());
        int covered = 0;
        int missing = 0;
        int multiVersion = 0;
        int extra = 0;
        for (String id : merchants) {
            List<SettlementMonthStatement> own = byMerchant.getOrDefault(id, List.of());
            boolean isExpected = expected.contains(id);
            SettlementMonthStatement latest = own.isEmpty() ? null : own.get(0);
            String status;
            if (isExpected) {
                if (own.isEmpty()) {
                    status = "MISSING";
                    missing++;
                } else if (own.size() > 1) {
                    status = "MULTI_VERSION";
                    multiVersion++;
                } else {
                    status = "COVERED";
                    covered++;
                }
            } else {
                // 没有净额大于 0 的批次却有单：冲红补发出来的净零/负单，数是对的但要看得见
                status = "EXTRA";
                extra++;
            }
            rows.add(new SettlementMonthStatement.CoverageRow(
                    id,
                    isExpected,
                    own.size(),
                    latest == null ? null : latest.id(),
                    latest == null ? null : latest.netMinor(),
                    latest == null ? null : latest.generatedAt(),
                    status));
        }
        // 异常优先：打开这张表第一屏就该是待办
        rows.sort(Comparator.comparingInt((SettlementMonthStatement.CoverageRow row) -> rank(row.status()))
                .thenComparing(SettlementMonthStatement.CoverageRow::merchantId));
        return new SettlementMonthStatement.Coverage(
                month.toString(),
                targetCurrency,
                expected.size(),
                covered,
                missing,
                multiVersion,
                extra,
                truncated,
                rows);
    }

    private static int rank(String status) {
        return switch (status) {
            case "MISSING" -> 0;
            case "MULTI_VERSION" -> 1;
            case "EXTRA" -> 2;
            default -> 3;
        };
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
