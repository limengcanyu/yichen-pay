package io.github.rock.yichen.pay.app.console;

import io.github.rock.yichen.pay.app.reconciliation.ChannelStatementImportService;
import io.github.rock.yichen.pay.app.reconciliation.ReconciliationService;
import io.github.rock.yichen.pay.app.support.QueryRanges;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** 控制台对账：批次查询与触发、渠道流水、差错工单与明细导出。 */
@RestController
@RequestMapping("/api/console")
public class ConsoleReconciliationController {

    private final ConsoleQueryRepository queryRepository;
    private final ReconciliationService reconciliationService;
    private final ChannelStatementImportService statementImportService;
    private final ConsoleAuditRecorder auditRecorder;
    private final Clock clock;
    /** 批量处理工单的条数上限（ADR 0073）：一页最多 100 条，200 留余量。 */
    private static final int MAX_BATCH_TICKETS = 200;

    /** 工单处理说明上限，与 `recon_diff_ticket.remark`（VARCHAR 512）留余量对应。 */
    private static final int MAX_TICKET_REMARK = 200;

    /** 控制台对账展示与 CSV 导出的业务日时区。 */
    private final ZoneId reconciliationZone;

    public ConsoleReconciliationController(
            ConsoleQueryRepository queryRepository,
            ReconciliationService reconciliationService,
            ChannelStatementImportService statementImportService,
            ConsoleAuditRecorder auditRecorder,
            Clock clock,
            @Value("${yichen.reconciliation.zone:Asia/Shanghai}") String reconciliationZone) {
        this.queryRepository = queryRepository;
        this.reconciliationService = reconciliationService;
        this.statementImportService = statementImportService;
        this.auditRecorder = auditRecorder;
        this.clock = clock;
        this.reconciliationZone = ZoneId.of(reconciliationZone);
    }

    /**
     * 对账批次分页；{@code bizDate} 精确到单个业务日（ADR 0071），给趋势端点做下钻用，不是区间。
     */
    @GetMapping("/reconciliation/batches")
    public ConsoleViews.PageResponse<ConsoleViews.ReconBatchRow> listReconciliationBatches(
            @AuthenticationPrincipal ConsoleUser user,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate bizDate,
            @RequestParam(required = false) String provider,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return queryRepository.listReconBatches(
                ConsoleSupport.tenantScope(user),
                bizDate,
                ConsoleSupport.blankToNull(provider),
                ConsoleSupport.page(page),
                ConsoleSupport.pageSize(size));
    }

    /**
     * 对账差异按业务日趋势（ADR 0070）：空日补 0、区间连续，按 {@code biz_date} 归日而不是创建时间。
     *
     * <p>{@code openTickets} 是当前快照——历史日的工单后来处理掉就不再计入，处置过程看审计日志。
     */
    @GetMapping("/reconciliation/daily")
    public ConsoleViews.ReconciliationDailyView reconciliationDaily(
            @AuthenticationPrincipal ConsoleUser user,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String merchantId) {
        LocalDate end = to != null ? to : LocalDate.now(reconciliationZone);
        LocalDate start = from != null ? from : end.minusDays(ConsoleSupport.DEFAULT_TREND_DAYS - 1L);
        ConsoleSupport.requireOrderedDays(start, end);
        if (ChronoUnit.DAYS.between(start, end) + 1 > ConsoleSupport.MAX_TREND_DAYS) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "区间最多 " + ConsoleSupport.MAX_TREND_DAYS + " 天");
        }

        String scope = ConsoleSupport.tenantScope(user);
        String merchantFilter = scope != null ? scope : ConsoleSupport.blankToNull(merchantId);

        // 空日补 0：连续两天零差异和完全没有这两批是两件事，横轴不能被有数据的天压扁
        Map<LocalDate, ConsoleViews.ReconciliationDailyRow> byDate = new LinkedHashMap<>();
        for (LocalDate day = start; !day.isAfter(end); day = day.plusDays(1)) {
            byDate.put(day, new ConsoleViews.ReconciliationDailyRow(day, 0, 0, 0, 0, 0, 0, 0));
        }
        for (ConsoleViews.ReconciliationDailyRow row :
                queryRepository.reconciliationDaily(start, end, merchantFilter)) {
            byDate.put(row.date(), row);
        }

        return new ConsoleViews.ReconciliationDailyView(start, end, new ArrayList<>(byDate.values()));
    }

    /**
     * 差异工单跨批次分页（ADR 0072）：{@code OPEN} 优先排序，商户视角只看本商户明细的工单。
     *
     * <p>路由是静态段，必须能被单独匹配；同前缀的动态路由 {@code /reconciliation/batches/{id}} 不冲突，
     * 但前端 `reconciliation/:batchId` 那条要排在 `reconciliation/tickets` 之后（见 ADR 0072 第 5 条）。
     */
    @GetMapping("/reconciliation/tickets")
    public ConsoleViews.PageResponse<ConsoleViews.ReconTicketRow> listReconciliationTickets(
            @AuthenticationPrincipal ConsoleUser user,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String diffType,
            @RequestParam(required = false) String resolvedBy,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return queryRepository.listReconTickets(
                ConsoleSupport.tenantScope(user),
                ConsoleSupport.blankToNull(status),
                ConsoleSupport.blankToNull(diffType),
                ConsoleSupport.blankToNull(resolvedBy),
                ConsoleSupport.page(page),
                ConsoleSupport.pageSize(size));
    }

    @GetMapping("/reconciliation/batches/{batchId}")
    public ReconciliationService.BatchDetail getReconciliationBatch(
            @AuthenticationPrincipal ConsoleUser user, @PathVariable("batchId") String batchId) {
        return reconciliationService.queryBatch(batchId, ConsoleSupport.tenantScope(user));
    }

    /** 平台管理员手动触发指定业务日对账；同一业务日重复触发返回已有批次。 */
    @PostMapping("/reconciliation/batches")
    public ReconciliationService.BatchSummary reconcileReconciliationBatch(
            @RequestParam("bizDate") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate bizDate,
            Authentication authentication) {
        ReconciliationService.BatchSummary summary = reconciliationService.reconcile(bizDate);
        auditRecorder.record(
                authentication, AuditAction.RECON_BATCH_TRIGGER, "RECON_BATCH", summary.id(), "", "bizDate=" + bizDate);
        return summary;
    }

    /** 平台管理员查看指定业务日的渠道流水，provider 为空表示全部渠道。 */
    @GetMapping("/reconciliation/statements")
    public ConsoleViews.PageResponse<ConsoleViews.ChannelStatementRow> listChannelStatements(
            @RequestParam("bizDate") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate bizDate,
            @RequestParam(required = false) String provider,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        Instant from = bizDate.atStartOfDay(reconciliationZone).toInstant();
        Instant to = bizDate.plusDays(1).atStartOfDay(reconciliationZone).toInstant();
        return queryRepository.listChannelStatements(
                from,
                to,
                ConsoleSupport.blankToNull(provider),
                ConsoleSupport.page(page),
                ConsoleSupport.pageSize(size));
    }

    /** 平台管理员导入渠道流水，以 (provider, kind, bizNo) 幂等。 */
    @PostMapping("/reconciliation/statements")
    public ChannelStatementImportService.ImportResult importChannelStatements(
            @RequestParam(required = false) String provider,
            @RequestBody List<ChannelStatementImportService.StatementInput> statements,
            Authentication authentication) {
        ChannelStatementImportService.ImportResult result =
                statementImportService.importStatements(provider, statements);
        auditRecorder.record(
                authentication,
                AuditAction.RECON_STATEMENT_IMPORT,
                "CHANNEL_STATEMENT",
                provider == null ? "" : provider,
                "",
                "imported=" + result.imported() + ",skipped=" + result.skipped());
        return result;
    }

    /**
     * 平台管理员重跑批次：删除旧批次后按同一业务日复算，用于补录流水后闭合差异。
     *
     * <p>响应带「重跑前后的差异对比」（ADR 0079）：闭合、新开、类型变化与未变的计数必须能对上两个总数。
     */
    @PostMapping("/reconciliation/batches/{batchId}/rerun")
    public ReconciliationService.RerunResult rerunReconciliationBatch(
            @PathVariable("batchId") String batchId, Authentication authentication) {
        ReconciliationService.RerunResult result = reconciliationService.rerunBatch(batchId, authentication.getName());
        ReconciliationService.RerunComparison comparison = result.comparison();
        auditRecorder.record(
                authentication,
                AuditAction.RECON_BATCH_RERUN,
                "RECON_BATCH",
                batchId,
                "",
                "newBatchId=" + result.batch().id()
                        + ",closed=" + comparison.closed().size()
                        + ",opened=" + comparison.opened().size()
                        + ",changed=" + comparison.changed().size()
                        + ",unchanged=" + comparison.unchangedCount());
        return result;
    }

    /**
     * 重跑历史（ADR 0080）：按业务日列出每次重跑的计数与操作人，倒序。
     *
     * <p>只存计数不存明细；批次号是历史值，可能已被后续重跑删除。
     */
    @GetMapping("/reconciliation/rerun-logs")
    public List<ReconciliationService.RerunLog> listRerunLogs(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate bizDate,
            @RequestParam(defaultValue = "20") int limit) {
        return reconciliationService.rerunLogs(bizDate, QueryRanges.requireRange("limit", limit, 1, 200));
    }

    /** 平台管理员处理差错工单；已处理的工单重复提交不会再次变更。 */
    @PostMapping("/reconciliation/tickets/{ticketId}/resolve")
    public ReconciliationService.ReconTicket resolveReconciliationTicket(
            @PathVariable("ticketId") String ticketId,
            @RequestBody ConsoleViews.ResolveTicketRequest request,
            Authentication authentication) {
        ReconciliationService.ReconTicket ticket =
                reconciliationService.resolveTicket(ticketId, request.remark(), authentication.getName());
        auditRecorder.record(
                authentication,
                AuditAction.RECON_TICKET_RESOLVE,
                "RECON_TICKET",
                ticketId,
                "",
                request.remark() == null ? "" : request.remark());
        return ticket;
    }

    /**
     * 工单账龄与积压（ADR 0074）：只读快照，四档固定全量返回（0 也在），商户只看本商户切片。
     *
     * <p>账龄基准用注入的 {@code Clock} 而不是 SQL 的 {@code now()}：测试要能构造「压了 10 天」的数据并
     * 精确断言每一档，实现与用例共用同一个时间点。
     */
    @GetMapping("/reconciliation/tickets/aging")
    public ConsoleViews.ReconTicketAgingView reconTicketAging(@AuthenticationPrincipal ConsoleUser user) {
        return queryRepository.reconTicketAging(ConsoleSupport.tenantScope(user), clock.instant());
    }

    /**
     * 工单详情（ADR 0075）：工单本体 + 原始批次摘要 + 审计时间线，一次取齐。
     *
     * <p>路由与精确匹配的 {@code /reconciliation/tickets/aging} 共存：PathPattern 按具体性排序，
     * {@code aging} 永远先命中，不会落到这里当 ticketId。越权与不存在统一 404（同 ADR 0038）。
     */
    @GetMapping("/reconciliation/tickets/{ticketId}")
    public ConsoleViews.ReconTicketDetail reconTicketDetail(
            @AuthenticationPrincipal ConsoleUser user, @PathVariable("ticketId") String ticketId) {
        return queryRepository
                .findReconTicketDetail(ticketId, ConsoleSupport.tenantScope(user))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "工单不存在"));
    }

    /**
     * 批量处理差错工单（ADR 0073）：逐条独立、部分成功，返回 resolved / skipped / missing 三段 id。
     *
     * <p>备注必填（1..200 字）：一次关掉几十条差异，没有依据事后无法解释。已处理的计 skipped（幂等），
     * 不存在的计 missing（不区分「越权」与「不存在」，同 ADR 0038）。每条真正处理的工单各写一条审计。
     */
    @PostMapping("/reconciliation/tickets/resolve")
    public ReconciliationService.BatchResolveResult resolveReconciliationTickets(
            @RequestBody ConsoleViews.ResolveTicketsRequest request, Authentication authentication) {
        List<String> ids = request.ticketIds() == null
                ? List.of()
                : request.ticketIds().stream()
                        .filter(Objects::nonNull)
                        .map(String::trim)
                        .filter(id -> !id.isEmpty())
                        .distinct()
                        .toList();
        if (ids.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "至少选择一张工单");
        }
        if (ids.size() > MAX_BATCH_TICKETS) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "一次最多处理 " + MAX_BATCH_TICKETS + " 张工单");
        }
        String remark = request.remark() == null ? "" : request.remark().trim();
        if (remark.isEmpty() || remark.length() > MAX_TICKET_REMARK) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "处理说明必填，且不超过 " + MAX_TICKET_REMARK + " 字");
        }

        ReconciliationService.BatchResolveResult result =
                reconciliationService.resolveTickets(ids, remark, authentication.getName());
        // 按工单逐条留痕：拿工单号能查到谁在什么时候关的；skipped / missing 没有状态变更，不写审计
        for (String ticketId : result.resolved()) {
            auditRecorder.record(
                    authentication, AuditAction.RECON_TICKET_RESOLVE, "RECON_TICKET", ticketId, "", "batch:" + remark);
        }
        return result;
    }

    /** 导出批次明细 CSV，按登录用户租户范围切片；带 BOM 便于 Excel 识别 UTF-8。 */
    @GetMapping("/reconciliation/batches/{batchId}/items.csv")
    public ResponseEntity<byte[]> exportReconciliationItems(
            @AuthenticationPrincipal ConsoleUser user, @PathVariable("batchId") String batchId) {
        ReconciliationService.BatchDetail detail =
                reconciliationService.queryBatch(batchId, ConsoleSupport.tenantScope(user));
        String filename = "reconciliation-" + batchId + ".csv";
        return ResponseEntity.ok()
                .header(
                        HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment()
                                .filename(filename, StandardCharsets.UTF_8)
                                .build()
                                .toString())
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .body(toCsv(detail.items()).getBytes(StandardCharsets.UTF_8));
    }

    private static String toCsv(List<ReconciliationService.ReconItem> items) {
        StringBuilder csv = new StringBuilder("\uFEFF");
        csv.append("类型,渠道交易号,商户号,本地金额(分),渠道金额(分),币种,本地状态,渠道状态,差异类型\n");
        for (ReconciliationService.ReconItem item : items) {
            csv.append(csvCell(item.kind()))
                    .append(',')
                    .append(csvCell(item.bizNo()))
                    .append(',')
                    .append(csvCell(item.merchantId()))
                    .append(',')
                    .append(csvCell(
                            item.localAmountMinor() == null
                                    ? null
                                    : item.localAmountMinor().toString()))
                    .append(',')
                    .append(csvCell(
                            item.channelAmountMinor() == null
                                    ? null
                                    : item.channelAmountMinor().toString()))
                    .append(',')
                    .append(csvCell(item.currency()))
                    .append(',')
                    .append(csvCell(item.localStatus()))
                    .append(',')
                    .append(csvCell(item.channelStatus()))
                    .append(',')
                    .append(csvCell(item.diffType()))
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
