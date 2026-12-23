package io.github.rock.yichen.pay.app.console;

import io.github.rock.yichen.pay.app.settlement.SettlementMonthStatement;
import io.github.rock.yichen.pay.app.settlement.SettlementMonthStatementService;
import java.nio.charset.StandardCharsets;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.NoSuchElementException;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 月度对账单（ADR 0100）：把月报冻结成发给商户的那一份。
 *
 * <p>路径刻意分成两组：生成与列表挂在 {@code /settlements/monthly/statements}（字面量段，
 * 不会与 {@code /settlements/{batchId}} 抢模式），详情与导出挂在 {@code /month-statements/**}
 * （不与批次对账单的 {@code /statements/{statementId}} 抢模式）。</p>
 *
 * <p>全部端点 {@code authenticated} 并按 {@code tenantScope} 切片，越权与不存在统一 404；
 * 管理员必须显式传 {@code merchantId}——一张对账单只写一个商户的账，猜一个商户比报错更危险。
 * 生成写审计 {@code SETTLEMENT_MONTH_STATEMENT}。</p>
 */
@RestController
@RequestMapping("/api/console")
public class ConsoleSettlementMonthStatementController {

    private static final int DEFAULT_LIMIT = 20;

    /** 批量枚举上限默认值：与 ADR 0101 的 500 户上限一致，运营通常只出几十户。 */
    private static final int DEFAULT_BATCH_LIMIT = 500;

    private final SettlementMonthStatementService statements;
    private final ConsoleQueryRepository queryRepository;
    private final ConsoleAdminRepository adminRepository;
    private final ConsoleAuditRecorder auditRecorder;

    public ConsoleSettlementMonthStatementController(
            SettlementMonthStatementService statements,
            ConsoleQueryRepository queryRepository,
            ConsoleAdminRepository adminRepository,
            ConsoleAuditRecorder auditRecorder) {
        this.statements = statements;
        this.queryRepository = queryRepository;
        this.adminRepository = adminRepository;
        this.auditRecorder = auditRecorder;
    }

    /** 生成月度对账单：内容没变时返回既有那一份（幂等），数字变了才补发新的一份。 */
    @PostMapping("/settlements/monthly/statements")
    @ResponseStatus(HttpStatus.CREATED)
    public ConsoleViews.SettlementMonthStatementDetailView generate(
            @AuthenticationPrincipal ConsoleUser user,
            Authentication authentication,
            @RequestBody ConsoleViews.GenerateMonthStatementRequest request) {
        String scope = ConsoleSupport.tenantScope(user);
        String merchantId = scope != null ? scope : blankToNull(request.merchantId());
        if (merchantId == null) {
            // 管理员不指定商户时无法出单：月度对账单不是「全平台汇总」
            throw new IllegalArgumentException("商户号不能为空");
        }
        if (!adminRepository.merchantExists(merchantId)) {
            throw new NoSuchElementException("商户不存在: " + merchantId);
        }
        SettlementMonthStatement.Detail created = statements.generate(
                merchantId,
                request.currency(),
                parseMonth(request.month()),
                authentication == null ? null : authentication.getName(),
                scope);
        SettlementMonthStatement statement = created.statement();
        auditRecorder.record(
                authentication,
                "SETTLEMENT_MONTH_STATEMENT",
                "SETTLEMENT_MONTH_STATEMENT",
                statement.id(),
                statement.merchantId(),
                "生成月度对账单 " + statement.id() + "，" + statement.month() + " " + statement.currency() + " 净额 "
                        + statement.netMinor() + "，事件 " + statement.eventCount() + " 条");
        return toDetail(created);
    }

    /**
     * 批量出单（ADR 0101）：只给平台管理员——批量一定是跨商户的。
     *
     * <p>不传 {@code merchantIds} 就是「这个月该币种有资金流的全部商户」，枚举口径与月报同一段 SQL。
     * 逐户四态（新建 / 复用 / 跳过 / 失败），整批不因某一家失败而失败；显式列表要求每个商户都存在，
     * 有一户不存在就整体 404（与单份生成一致）。审计记一条批次，detail 写五个计数。</p>
     */
    @PostMapping("/settlements/monthly/statements/batch")
    @ResponseStatus(HttpStatus.CREATED)
    public ConsoleViews.SettlementMonthStatementBatchView generateBatch(
            @AuthenticationPrincipal ConsoleUser user,
            Authentication authentication,
            @RequestBody ConsoleViews.GenerateMonthStatementBatchRequest request) {
        String scope = ConsoleSupport.tenantScope(user);
        if (scope != null) {
            // 批量出单是运营动作：商户用户自己那份走单份生成（ADR 0101 决策 4）
            throw new AccessDeniedException("批量出单仅平台管理员可用");
        }
        YearMonth month = parseMonth(request.month());
        List<String> merchantIds = request.merchantIds() == null ? List.of() : request.merchantIds();
        for (String merchantId : merchantIds) {
            if (merchantId != null && !merchantId.isBlank() && !adminRepository.merchantExists(merchantId.trim())) {
                throw new NoSuchElementException("商户不存在: " + merchantId.trim());
            }
        }
        int limit = request.limit() == null ? DEFAULT_BATCH_LIMIT : request.limit();
        SettlementMonthStatement.Batch batch = statements.generateBatch(
                request.currency(),
                month,
                merchantIds,
                authentication == null ? null : authentication.getName(),
                limit);
        auditRecorder.record(
                authentication,
                "SETTLEMENT_MONTH_STATEMENT_BATCH",
                "SETTLEMENT_MONTH_STATEMENT_BATCH",
                batch.month() + "/" + batch.currency(),
                null,
                "批量生成月度对账单 " + batch.month() + " " + batch.currency() + "：受理 " + batch.requested() + " 户，新建 "
                        + batch.created() + "，复用 " + batch.reused() + "，跳过 " + batch.skipped() + "，失败 "
                        + batch.failed());
        return toBatchView(batch);
    }

    /** 历史单据：默认按登录商户切片，可按月份与币种收窄，生成时间倒序。 */
    @GetMapping("/settlements/monthly/statements")
    public List<ConsoleViews.SettlementMonthStatementView> list(
            @AuthenticationPrincipal ConsoleUser user,
            @RequestParam(required = false) String merchantId,
            @RequestParam(required = false) String month,
            @RequestParam(required = false) String currency,
            @RequestParam(defaultValue = "20") int limit) {
        String scope = ConsoleSupport.tenantScope(user);
        String effectiveMerchant = scope != null ? scope : blankToNull(merchantId);
        if (effectiveMerchant != null && !adminRepository.merchantExists(effectiveMerchant)) {
            throw new NoSuchElementException("商户不存在: " + effectiveMerchant);
        }
        return statements
                .list(
                        merchantId,
                        month == null ? null : parseMonth(month).toString(),
                        currency,
                        scope,
                        limit <= 0 ? DEFAULT_LIMIT : limit)
                .stream()
                .map(this::toView)
                .toList();
    }

    /** 单据详情：快照头 + 事件行。 */
    @GetMapping("/month-statements/{statementId}")
    public ConsoleViews.SettlementMonthStatementDetailView detail(
            @AuthenticationPrincipal ConsoleUser user, @PathVariable String statementId) {
        return toDetail(statements.detail(statementId, ConsoleSupport.tenantScope(user)));
    }

    /** 导出 CSV：一行一条事件，元信息逐行冗余，任何一行都能独立解释自己（同 ADR 0096 决策 3）。 */
    @GetMapping("/month-statements/{statementId}/export.csv")
    public ResponseEntity<byte[]> exportCsv(
            @AuthenticationPrincipal ConsoleUser user, @PathVariable String statementId) {
        SettlementMonthStatement.Detail detail = statements.detail(statementId, ConsoleSupport.tenantScope(user));
        String filename = "settlement-month-statement-" + statementId + ".csv";
        return ResponseEntity.ok()
                .header(
                        HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment()
                                .filename(filename, StandardCharsets.UTF_8)
                                .build()
                                .toString())
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .body(toCsv(detail).getBytes(StandardCharsets.UTF_8));
    }

    private static String toCsv(SettlementMonthStatement.Detail detail) {
        SettlementMonthStatement statement = detail.statement();
        StringBuilder csv = new StringBuilder("\uFEFF");
        csv.append("单据号,商户号,月份,币种,方向,批次号,批次状态,结算期间起,结算期间止,金额(分),出账凭证号,冲红凭证号,发生时间\n");
        for (SettlementMonthStatement.Item item : detail.items()) {
            csv.append(csvCell(statement.id()))
                    .append(',')
                    .append(csvCell(statement.merchantId()))
                    .append(',')
                    .append(csvCell(statement.month()))
                    .append(',')
                    .append(csvCell(statement.currency()))
                    .append(',')
                    .append(csvCell(item.direction()))
                    .append(',')
                    .append(csvCell(item.batchId()))
                    .append(',')
                    .append(csvCell(item.batchStatus()))
                    .append(',')
                    .append(csvCell(item.periodStart().toString()))
                    .append(',')
                    .append(csvCell(item.periodEnd().toString()))
                    .append(',')
                    .append(item.netMinor())
                    .append(',')
                    .append(csvCell(item.journalEntryNo()))
                    .append(',')
                    .append(csvCell(item.reversalEntryNo()))
                    .append(',')
                    .append(csvCell(item.occurredAt().toString()))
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

    /** 月份参数：{@code YYYY-MM}；生成时必填，列表里可省略。 */
    private static YearMonth parseMonth(String month) {
        if (month == null || month.isBlank()) {
            throw new IllegalArgumentException("月份不能为空，格式应为 YYYY-MM");
        }
        try {
            return YearMonth.parse(month.trim());
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("月份格式应为 YYYY-MM: " + month);
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static ConsoleViews.SettlementMonthStatementBatchView toBatchView(SettlementMonthStatement.Batch batch) {
        return new ConsoleViews.SettlementMonthStatementBatchView(
                batch.month(),
                batch.currency(),
                batch.requested(),
                batch.created(),
                batch.reused(),
                batch.skipped(),
                batch.failed(),
                batch.items().stream()
                        .map(item -> new ConsoleViews.SettlementMonthStatementBatchItem(
                                item.merchantId(), item.status(), item.statementId(), item.netMinor(), item.message()))
                        .toList());
    }

    private ConsoleViews.SettlementMonthStatementDetailView toDetail(SettlementMonthStatement.Detail detail) {
        return new ConsoleViews.SettlementMonthStatementDetailView(
                toView(detail.statement()),
                detail.items().stream()
                        .map(item -> new ConsoleViews.SettlementMonthStatementItemRow(
                                item.lineNo(),
                                item.direction(),
                                item.batchId(),
                                item.batchStatus(),
                                item.currency(),
                                item.periodStart(),
                                item.periodEnd(),
                                item.netMinor(),
                                item.journalEntryNo(),
                                item.reversalEntryNo(),
                                item.occurredAt()))
                        .toList());
    }

    private ConsoleViews.SettlementMonthStatementView toView(SettlementMonthStatement statement) {
        return new ConsoleViews.SettlementMonthStatementView(
                statement.id(),
                statement.merchantId(),
                queryRepository.merchantName(statement.merchantId()).orElse(null),
                statement.currency(),
                statement.month(),
                statement.monthStart(),
                statement.monthEndExclusive(),
                statement.settledCount(),
                statement.settledMinor(),
                statement.reversedCount(),
                statement.reversedMinor(),
                statement.netMinor(),
                statement.eventCount(),
                statement.generatedAt(),
                statement.generatedBy());
    }
}
