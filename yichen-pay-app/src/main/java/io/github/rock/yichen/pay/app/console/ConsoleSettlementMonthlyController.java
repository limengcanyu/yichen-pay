package io.github.rock.yichen.pay.app.console;

import io.github.rock.yichen.pay.app.settlement.SettlementMonthlyQuery;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.NoSuchElementException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 结算月报（ADR 0099）：跨批次按资金发生时间归月。
 *
 * <p>这是查询不是凭证，所以不落快照：同一月份的数字会随批次冲红变化，这恰好反映钱真的退回去了。
 * 手工生成的文档（发给商户的凭证）走对账单快照（ADR 0096）。</p>
 *
 * <p>路径 {@code /settlements/monthly} 与 {@code /settlements/{batchId}} 同层，靠 Spring 的
 * 「字面量优先于路径变量」取胜——不要把月报改成 {@code /settlements/{month}} 这种形式，
 * 那会和批次详情抢同一个模式。</p>
 */
@RestController
@RequestMapping("/api/console")
public class ConsoleSettlementMonthlyController {

    private static final int DEFAULT_LIMIT = 200;
    private static final int MAX_LIMIT = 1000;

    private final SettlementMonthlyQuery monthlyQuery;
    private final ConsoleAdminRepository adminRepository;
    private final ZoneId zone;

    public ConsoleSettlementMonthlyController(
            SettlementMonthlyQuery monthlyQuery,
            ConsoleAdminRepository adminRepository,
            @Value("${yichen.reconciliation.zone:Asia/Shanghai}") String zone) {
        this.monthlyQuery = monthlyQuery;
        this.adminRepository = adminRepository;
        this.zone = ZoneId.of(zone);
    }

    /** 某月的结算月报：按币种汇总 + 当月事件流（出账与冲红各自归月）。 */
    @GetMapping("/settlements/monthly")
    public ConsoleViews.SettlementMonthlyView monthly(
            @AuthenticationPrincipal ConsoleUser user,
            @RequestParam(required = false) String month,
            @RequestParam(required = false) String merchantId,
            @RequestParam(defaultValue = "200") int limit) {
        String scope = ConsoleSupport.tenantScope(user);
        String effectiveMerchant = scope != null ? scope : blankToNull(merchantId);
        if (effectiveMerchant != null && !adminRepository.merchantExists(effectiveMerchant)) {
            throw new NoSuchElementException("商户不存在: " + effectiveMerchant);
        }
        YearMonth target = parseMonth(month);
        return report(target, effectiveMerchant, clamp(limit));
    }

    /** 导出 CSV：一行一条事件，元信息逐行冗余，任何一行都能独立解释自己（同 ADR 0096 决策 3）。 */
    @GetMapping("/settlements/monthly/export.csv")
    public ResponseEntity<byte[]> exportCsv(
            @AuthenticationPrincipal ConsoleUser user,
            @RequestParam(required = false) String month,
            @RequestParam(required = false) String merchantId) {
        String scope = ConsoleSupport.tenantScope(user);
        String effectiveMerchant = scope != null ? scope : blankToNull(merchantId);
        if (effectiveMerchant != null && !adminRepository.merchantExists(effectiveMerchant)) {
            throw new NoSuchElementException("商户不存在: " + effectiveMerchant);
        }
        YearMonth target = parseMonth(month);
        ConsoleViews.SettlementMonthlyView view = report(target, effectiveMerchant, MAX_LIMIT);
        String filename = "settlement-monthly-" + view.month()
                + (effectiveMerchant == null ? "-all" : "-" + effectiveMerchant) + ".csv";
        return ResponseEntity.ok()
                .header(
                        HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment()
                                .filename(filename, StandardCharsets.UTF_8)
                                .build()
                                .toString())
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .body(toCsv(view).getBytes(StandardCharsets.UTF_8));
    }

    private ConsoleViews.SettlementMonthlyView report(YearMonth target, String merchantId, int limit) {
        LocalDate from = target.atDay(1);
        LocalDate to = target.plusMonths(1).atDay(1);
        return toView(monthlyQuery.report(from, to, zone, merchantId, limit));
    }

    /** 领域查询结果映射成控制台视图：字段一一对应，不做二次计算。 */
    private static ConsoleViews.SettlementMonthlyView toView(SettlementMonthlyQuery.Report report) {
        return new ConsoleViews.SettlementMonthlyView(
                report.month(),
                report.monthStart(),
                report.monthEndExclusive(),
                report.totals().stream()
                        .map(bucket -> new ConsoleViews.SettlementMonthlyBucket(
                                bucket.currency(),
                                bucket.settledCount(),
                                bucket.settledMinor(),
                                bucket.reversedCount(),
                                bucket.reversedMinor(),
                                bucket.netMinor()))
                        .toList(),
                report.events().stream()
                        .map(event -> new ConsoleViews.SettlementMonthlyEvent(
                                event.batchId(),
                                event.merchantId(),
                                event.merchantName(),
                                event.currency(),
                                event.periodStart(),
                                event.periodEnd(),
                                event.netMinor(),
                                event.direction(),
                                event.batchStatus(),
                                event.journalEntryNo(),
                                event.reversalEntryNo(),
                                event.occurredAt()))
                        .toList());
    }

    /**
     * 月份参数：{@code YYYY-MM}，缺省取当前月。
     *
     * <p>「当前月」按 {@code yichen.reconciliation.zone} 判：用 UTC 判会在每月最后一天
     * 上海时间 08:00 之后打开页面就看到下个月的空月报。</p>
     */
    private YearMonth parseMonth(String month) {
        if (month == null || month.isBlank()) {
            return YearMonth.now(zone);
        }
        try {
            return YearMonth.parse(month.trim());
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("月份格式应为 YYYY-MM: " + month);
        }
    }

    private static int clamp(int limit) {
        if (limit <= 0) {
            return DEFAULT_LIMIT;
        }
        return Math.min(limit, MAX_LIMIT);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private static String toCsv(ConsoleViews.SettlementMonthlyView view) {
        StringBuilder csv = new StringBuilder("\uFEFF");
        csv.append("月份,商户号,商户名,币种,期间起,期间止,方向,金额(分),批次状态,出账凭证号,冲红凭证号,批次号,发生时间\n");
        for (ConsoleViews.SettlementMonthlyEvent event : view.events()) {
            csv.append(csvCell(view.month()))
                    .append(',')
                    .append(csvCell(event.merchantId()))
                    .append(',')
                    .append(csvCell(event.merchantName()))
                    .append(',')
                    .append(csvCell(event.currency()))
                    .append(',')
                    .append(csvCell(event.periodStart().toString()))
                    .append(',')
                    .append(csvCell(event.periodEnd().toString()))
                    .append(',')
                    .append(csvCell(event.direction()))
                    .append(',')
                    .append(event.netMinor())
                    .append(',')
                    .append(csvCell(event.batchStatus()))
                    .append(',')
                    .append(csvCell(event.journalEntryNo()))
                    .append(',')
                    .append(csvCell(event.reversalEntryNo()))
                    .append(',')
                    .append(csvCell(event.batchId()))
                    .append(',')
                    .append(csvCell(event.occurredAt().toString()))
                    .append('\n');
        }
        return csv.toString();
    }

    private static String csvCell(String value) {
        if (value == null) {
            return "";
        }
        if (value.indexOf(',') >= 0
                || value.indexOf('"') >= 0
                || value.indexOf('\n') >= 0
                || value.indexOf('\r') >= 0) {
            return '"' + value.replace("\"", "\"\"") + '"';
        }
        return value;
    }
}
