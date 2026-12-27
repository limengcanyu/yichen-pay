package io.github.rock.yichen.pay.app.console;

import io.github.rock.yichen.pay.app.settlement.SettlementMonthStatement;
import io.github.rock.yichen.pay.app.settlement.SettlementMonthStatementService;
import io.github.rock.yichen.pay.app.support.QueryRanges;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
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

    /** 批量枚举上限默认值：与 ADR 0101 的 500 户上限一致，运营通常只出几十户。 */
    private static final int DEFAULT_BATCH_LIMIT = 500;

    /**
     * 一次打包的份数上限（ADR 0102 决策 5）：包是给运营一次发出去的东西，
     * 几十份是常态，几百份说明筛选条件没给对。
     */
    private static final int MAX_BUNDLE_SIZE = 200;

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
        merchantId = ConsoleSupport.requireMerchant(adminRepository, merchantId);
        SettlementMonthStatement.Detail created = statements.generate(
                merchantId,
                request.currency(),
                parseMonth(request.month()),
                authentication == null ? null : authentication.getName(),
                scope);
        SettlementMonthStatement statement = created.statement();
        auditRecorder.record(
                authentication,
                AuditAction.SETTLEMENT_MONTH_STATEMENT,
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
        List<String> merchantIds = new ArrayList<>();
        for (String merchantId : request.merchantIds() == null ? List.<String>of() : request.merchantIds()) {
            // 空白项保持原样透传（由用例层决定口径），非空白项归一化并判存在（ADR 0193）
            merchantIds.add(
                    merchantId == null || merchantId.isBlank()
                            ? merchantId
                            : ConsoleSupport.requireMerchant(adminRepository, merchantId));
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
                AuditAction.SETTLEMENT_MONTH_STATEMENT_BATCH,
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
        if (effectiveMerchant != null) {
            effectiveMerchant = ConsoleSupport.requireMerchant(adminRepository, effectiveMerchant);
        }
        String effectiveMonth = month == null ? null : parseMonth(month).toString();
        String effectiveCurrency =
                blankToNull(currency) == null ? null : currency.trim().toUpperCase(Locale.ROOT);
        int effectiveLimit = QueryRanges.requireRange("limit", limit, 1, 200);
        // 版本号在整组内计算（ADR 0111）：过滤条件与排序必须和 list 完全一致，否则两批行对不上
        Map<String, ConsoleQueryRepository.MonthStatementVersion> versions = queryRepository.monthStatementVersions(
                effectiveMerchant, effectiveMonth, effectiveCurrency, effectiveLimit);
        return statements.list(merchantId, effectiveMonth, effectiveCurrency, scope, effectiveLimit).stream()
                .map(statement -> toView(
                        statement,
                        versions.getOrDefault(statement.id(), new ConsoleQueryRepository.MonthStatementVersion(1, 1))))
                .toList();
    }

    /** 单据详情：快照头 + 事件行。 */
    @GetMapping("/month-statements/{statementId}")
    public ConsoleViews.SettlementMonthStatementDetailView detail(
            @AuthenticationPrincipal ConsoleUser user, @PathVariable("statementId") String statementId) {
        return toDetail(statements.detail(statementId, ConsoleSupport.tenantScope(user)));
    }

    /**
     * 漂移自检（ADR 0105）：这份单当初的数，与「按当期数据重算」的数逐项对照。
     *
     * <p>月报是查询、对账单是快照，批次事后冲红会让两者分叉——这是快照的意义，不是缺陷。
     * 本端点只解释「差在哪」：三态 {@code MATCH} / {@code DRIFT} / {@code GONE}，差异清单只列不一致项。
     * 只读、不写审计、不修正快照；权限与单据详情一致（商户只看自己，越权 404）。</p>
     */
    @GetMapping("/month-statements/{statementId}/drift")
    public ConsoleViews.SettlementMonthStatementDriftView drift(
            @AuthenticationPrincipal ConsoleUser user, @PathVariable("statementId") String statementId) {
        return toDriftView(statements.drift(statementId, ConsoleSupport.tenantScope(user)));
    }

    /**
     * 整月漂移体检（ADR 0107）：这个月该币种已出的单逐份跑一遍自检，只留不一致的那些。
     *
     * <p>与出单覆盖同一道门：跨商户的运营动作，只给平台管理员（安全配置不加新规则，
     * 路径落在 {@code /api/console/**} 的 {@code authenticated()}，由这里按 403 拒绝）。
     * 只读、不写审计、不修正快照；{@code truncated} 表示当月单据数触到上限，收窄商户或换币种再看。</p>
     */
    @GetMapping("/settlements/monthly/statements/drift-scan")
    public ConsoleViews.SettlementMonthStatementDriftScanView driftScan(
            @AuthenticationPrincipal ConsoleUser user,
            @RequestParam String month,
            @RequestParam String currency,
            @RequestParam(required = false) String merchantId,
            @RequestParam(defaultValue = "200") int limit) {
        if (ConsoleSupport.tenantScope(user) != null) {
            throw new AccessDeniedException("整月漂移体检仅平台管理员可用");
        }
        SettlementMonthStatement.DriftScan scan = statements.driftScan(
                currency, parseMonth(month), blankToNull(merchantId), QueryRanges.requireRange("limit", limit, 1, 200));
        return new ConsoleViews.SettlementMonthStatementDriftScanView(
                scan.month(),
                scan.currency(),
                scan.scanned(),
                scan.matched(),
                scan.drifted(),
                scan.gone(),
                scan.truncated(),
                scan.rows().stream()
                        .map(ConsoleSettlementMonthStatementController::toDriftView)
                        .toList());
    }

    /** 单份自检的结论与体检的一行是同一种东西，共用一段映射（ADR 0107）。 */
    private static ConsoleViews.SettlementMonthStatementDriftView toDriftView(SettlementMonthStatement.Drift drift) {
        return driftView(
                drift.statementId(),
                drift.merchantId(),
                drift.month(),
                drift.currency(),
                drift.status(),
                drift.stored(),
                drift.current(),
                drift.fields());
    }

    private static ConsoleViews.SettlementMonthStatementDriftView toDriftView(
            SettlementMonthStatement.DriftScanRow row) {
        return driftView(
                row.statementId(),
                row.merchantId(),
                row.month(),
                row.currency(),
                row.status(),
                row.stored(),
                row.current(),
                row.fields());
    }

    private static ConsoleViews.SettlementMonthStatementDriftView driftView(
            String statementId,
            String merchantId,
            String month,
            String currency,
            String status,
            SettlementMonthStatement.DriftTotals stored,
            SettlementMonthStatement.DriftTotals current,
            List<SettlementMonthStatement.DriftField> fields) {
        return new ConsoleViews.SettlementMonthStatementDriftView(
                statementId,
                merchantId,
                month,
                currency,
                status,
                toDriftTotals(stored),
                current == null ? null : toDriftTotals(current),
                fields.stream()
                        .map(field -> new ConsoleViews.SettlementMonthStatementDriftField(
                                field.field(), field.stored(), field.current()))
                        .toList());
    }

    private static ConsoleViews.SettlementMonthStatementDriftTotals toDriftTotals(
            SettlementMonthStatement.DriftTotals totals) {
        return new ConsoleViews.SettlementMonthStatementDriftTotals(
                totals.settledCount(),
                totals.settledMinor(),
                totals.reversedCount(),
                totals.reversedMinor(),
                totals.netMinor(),
                totals.eventCount());
    }

    /**
     * 出单覆盖概览（ADR 0103）：这个月该出的单与已出的单并列，一行一商户。
     *
     * <p>只给平台管理员——这是「哪家还没出」的运营视图，天然跨商户，与批量出单同一道门。
     * 「该出」与「已出」都用现成查询对齐（月报归月 SQL + 单据列表），本端点不判断金额。
     * 空集返回 200 与全 0 计数：这个月确实没事，就是答案。只读，不写审计。</p>
     */
    @GetMapping("/settlements/monthly/statements/coverage")
    public ConsoleViews.SettlementMonthStatementCoverageView coverage(
            @AuthenticationPrincipal ConsoleUser user,
            @RequestParam String month,
            @RequestParam String currency,
            @RequestParam(required = false) String merchantId,
            @RequestParam(defaultValue = "200") int limit) {
        if (ConsoleSupport.tenantScope(user) != null) {
            throw new AccessDeniedException("出单覆盖仅平台管理员可用");
        }
        SettlementMonthStatement.Coverage coverage = statements.coverage(
                currency, parseMonth(month), blankToNull(merchantId), QueryRanges.requireRange("limit", limit, 1, 200));
        return new ConsoleViews.SettlementMonthStatementCoverageView(
                coverage.month(),
                coverage.currency(),
                coverage.expected(),
                coverage.covered(),
                coverage.missing(),
                coverage.multiVersion(),
                coverage.extra(),
                coverage.truncated(),
                coverage.rows().stream()
                        .map(row -> new ConsoleViews.SettlementMonthStatementCoverageRow(
                                row.merchantId(),
                                row.expected(),
                                row.statementCount(),
                                row.latestStatementId(),
                                row.latestNetMinor(),
                                row.latestGeneratedAt(),
                                row.status()))
                        .toList());
    }

    /**
     * 批量打包下载（ADR 0102）：一个 zip = 一份索引 + 每单一 CSV，供月末一次发给几十家商户。
     *
     * <p>同一商户同月同币种有多份历史单据时<b>只打最新一份</b>：一个包里出现同商户同期的两个数字就是事故，
     * 历史版本的差异回列表逐份下钻。币种必填不混币——索引里的金额没有币种前缀，混币的包算不了合计。
     * 空集 404（下到一个空包会让人以为成功），份数达到上限 400（说明筛选条件没给对）。
     * 一次动作取走 N 份对外单据，记一条审计。</p>
     */
    @GetMapping("/settlements/monthly/statements/export.zip")
    public ResponseEntity<byte[]> exportBundle(
            @AuthenticationPrincipal ConsoleUser user,
            Authentication authentication,
            @RequestParam String month,
            @RequestParam String currency,
            @RequestParam(required = false) String merchantId) {
        String scope = ConsoleSupport.tenantScope(user);
        YearMonth targetMonth = parseMonth(month);
        String targetCurrency = requireCurrency(currency);
        // 商户用户传别人的商户号也没用：归属取登录态，与列表同一套切片
        String effectiveMerchant = scope != null ? scope : blankToNull(merchantId);
        List<SettlementMonthStatement> rows =
                statements.list(effectiveMerchant, targetMonth.toString(), targetCurrency, scope, MAX_BUNDLE_SIZE);
        if (rows.isEmpty()) {
            throw new NoSuchElementException("该月该币种没有月度对账单: " + targetMonth + " " + targetCurrency);
        }
        // 一个商户只发最新一份：列表本来就是生成时间倒序，取首次出现即可
        Map<String, SettlementMonthStatement> latest = new LinkedHashMap<>();
        for (SettlementMonthStatement row : rows) {
            latest.putIfAbsent(row.merchantId(), row);
        }
        if (latest.size() >= MAX_BUNDLE_SIZE) {
            throw new IllegalArgumentException("一次最多打包 " + MAX_BUNDLE_SIZE + " 份对账单，请按商户收窄");
        }
        List<SettlementMonthStatement.Detail> details = latest.values().stream()
                .map(row -> statements.detail(row.id(), scope))
                .toList();
        byte[] bundle = toBundle(targetMonth, targetCurrency, details);
        auditRecorder.record(
                authentication,
                AuditAction.SETTLEMENT_MONTH_STATEMENT_EXPORT,
                // target_type 列是 VARCHAR(32)，这里放短类型；动作全名在 action 列，别两列都塞长串
                "MONTH_STATEMENT",
                targetMonth + "/" + targetCurrency,
                effectiveMerchant,
                "打包下载月度对账单 " + targetMonth + " " + targetCurrency + "：共 " + details.size() + " 份，范围 "
                        + (effectiveMerchant == null ? "全部商户" : "商户 " + effectiveMerchant));
        String filename = "settlement-month-statements-" + targetMonth + "-" + targetCurrency + ".zip";
        return ResponseEntity.ok()
                .header(
                        HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment()
                                .filename(filename, StandardCharsets.UTF_8)
                                .build()
                                .toString())
                .contentType(new MediaType("application", "zip"))
                .body(bundle);
    }

    /** 导出 CSV：一行一条事件，元信息逐行冗余，任何一行都能独立解释自己（同 ADR 0096 决策 3）。 */
    @GetMapping("/month-statements/{statementId}/export.csv")
    public ResponseEntity<byte[]> exportCsv(
            @AuthenticationPrincipal ConsoleUser user, @PathVariable("statementId") String statementId) {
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

    /**
     * 组装 zip：{@code index.csv} 先放，保证解压后第一眼看到的是「这一包是什么」。
     *
     * <p>单份 CSV 直接复用 {@link #toCsv}，包里的那份与单份下载逐字节一致。</p>
     */
    private static byte[] toBundle(YearMonth month, String currency, List<SettlementMonthStatement.Detail> details) {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream();
                ZipOutputStream zip = new ZipOutputStream(out, StandardCharsets.UTF_8)) {
            zip.putNextEntry(new ZipEntry("index.csv"));
            zip.write(toIndexCsv(month, currency, details).getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            for (SettlementMonthStatement.Detail detail : details) {
                zip.putNextEntry(new ZipEntry(bundleEntryName(detail.statement())));
                zip.write(toCsv(detail).getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
            zip.finish();
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException("打包月度对账单失败", e);
        }
    }

    /** 索引清单：一行一份单据，金额是最小货币单位，文件名与包内条目一致。 */
    private static String toIndexCsv(YearMonth month, String currency, List<SettlementMonthStatement.Detail> details) {
        StringBuilder csv = new StringBuilder("\uFEFF");
        csv.append("单据号,商户号,月份,币种,净额(分),事件数,生成时间,文件名\n");
        for (SettlementMonthStatement.Detail detail : details) {
            SettlementMonthStatement statement = detail.statement();
            csv.append(csvCell(statement.id()))
                    .append(',')
                    .append(csvCell(statement.merchantId()))
                    .append(',')
                    .append(csvCell(month.toString()))
                    .append(',')
                    .append(csvCell(currency))
                    .append(',')
                    .append(statement.netMinor())
                    .append(',')
                    .append(statement.eventCount())
                    .append(',')
                    .append(csvCell(statement.generatedAt().toString()))
                    .append(',')
                    .append(csvCell(bundleEntryName(statement)))
                    .append('\n');
        }
        return csv.toString();
    }

    /** 包内文件名：单据号打头，附商户号，运营一眼知道哪份给谁。 */
    private static String bundleEntryName(SettlementMonthStatement statement) {
        return statement.id() + "_" + statement.merchantId() + ".csv";
    }

    private static String requireCurrency(String currency) {
        if (currency == null || currency.isBlank()) {
            throw new IllegalArgumentException("币种不能为空");
        }
        return currency.trim().toUpperCase(Locale.ROOT);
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
        return toView(statement, queryRepository.monthStatementVersion(statement.id()));
    }

    private ConsoleViews.SettlementMonthStatementView toView(
            SettlementMonthStatement statement, ConsoleQueryRepository.MonthStatementVersion version) {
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
                statement.generatedBy(),
                version.versionNo(),
                version.versionCount());
    }
}
