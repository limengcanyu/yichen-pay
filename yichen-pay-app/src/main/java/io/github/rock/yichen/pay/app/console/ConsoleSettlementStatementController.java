package io.github.rock.yichen.pay.app.console;

import io.github.rock.yichen.pay.app.settlement.SettlementStatement;
import io.github.rock.yichen.pay.app.settlement.SettlementStatementService;
import io.github.rock.yichen.pay.app.support.QueryRanges;
import java.nio.charset.StandardCharsets;
import java.util.List;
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
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 结算对账单（ADR 0096）：给商户核对的那份数必须是快照。
 *
 * <p>全部端点 {@code authenticated} 并按 {@code tenantScope} 切片，越权与不存在统一 404：对账单是商户自己的账，
 * 不该要求平台管理员转发；它也不动钱，不需要出账那一档权限。生成写审计 {@code SETTLEMENT_STATEMENT}。</p>
 */
@RestController
@RequestMapping("/api/console")
public class ConsoleSettlementStatementController {

    private final SettlementStatementService statements;
    private final ConsoleQueryRepository queryRepository;
    private final ConsoleAuditRecorder auditRecorder;

    public ConsoleSettlementStatementController(
            SettlementStatementService statements,
            ConsoleQueryRepository queryRepository,
            ConsoleAuditRecorder auditRecorder) {
        this.statements = statements;
        this.queryRepository = queryRepository;
        this.auditRecorder = auditRecorder;
    }

    /** 生成对账单快照：把批次现状（含状态与凭证号）与逐笔明细整份复制下来。 */
    @PostMapping("/settlements/{batchId}/statements")
    @ResponseStatus(HttpStatus.CREATED)
    public ConsoleViews.SettlementStatementDetailView generate(
            @AuthenticationPrincipal ConsoleUser user,
            Authentication authentication,
            @PathVariable("batchId") String batchId) {
        SettlementStatement.Detail created = statements.generate(
                batchId, authentication == null ? null : authentication.getName(), ConsoleSupport.tenantScope(user));
        SettlementStatement statement = created.statement();
        auditRecorder.record(
                authentication,
                AuditAction.SETTLEMENT_STATEMENT,
                "SETTLEMENT_STATEMENT",
                statement.id(),
                statement.merchantId(),
                "生成结算对账单 " + statement.id() + "，批次 " + statement.batchId() + "，批次状态 " + statement.batchStatus() + "，净额 "
                        + statement.netMinor() + " " + statement.currency());
        return toDetail(created);
    }

    /** 某批次的全部对账单，生成时间倒序：一个批次可以补发多份。 */
    @GetMapping("/settlements/{batchId}/statements")
    public List<ConsoleViews.SettlementStatementView> list(
            @AuthenticationPrincipal ConsoleUser user,
            @PathVariable("batchId") String batchId,
            @RequestParam(defaultValue = "20") int limit) {
        return statements
                .list(batchId, ConsoleSupport.tenantScope(user), QueryRanges.requireRange("limit", limit, 1, 200))
                .stream()
                .map(this::toView)
                .toList();
    }

    /** 对账单详情：快照头 + 明细。 */
    @GetMapping("/statements/{statementId}")
    public ConsoleViews.SettlementStatementDetailView detail(
            @AuthenticationPrincipal ConsoleUser user, @PathVariable("statementId") String statementId) {
        return toDetail(statements.detail(statementId, ConsoleSupport.tenantScope(user)));
    }

    /** 导出 CSV：一行一条明细，元信息逐行冗余，任何一行都能独立解释自己（ADR 0096 决策 3）。 */
    @GetMapping("/statements/{statementId}/export.csv")
    public ResponseEntity<byte[]> exportCsv(
            @AuthenticationPrincipal ConsoleUser user, @PathVariable("statementId") String statementId) {
        SettlementStatement.Detail detail = statements.detail(statementId, ConsoleSupport.tenantScope(user));
        String filename = "settlement-statement-" + statementId + ".csv";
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

    private static String toCsv(SettlementStatement.Detail detail) {
        SettlementStatement statement = detail.statement();
        StringBuilder csv = new StringBuilder("\uFEFF");
        csv.append("对账单号,批次号,商户号,币种,期间起,期间止,批次状态,明细类型,凭证号,金额(分),发生时间\n");
        for (SettlementStatement.Item item : detail.items()) {
            csv.append(csvCell(statement.id()))
                    .append(',')
                    .append(csvCell(statement.batchId()))
                    .append(',')
                    .append(csvCell(statement.merchantId()))
                    .append(',')
                    .append(csvCell(statement.currency()))
                    .append(',')
                    .append(csvCell(statement.periodStart().toString()))
                    .append(',')
                    .append(csvCell(statement.periodEnd().toString()))
                    .append(',')
                    .append(csvCell(statement.batchStatus()))
                    .append(',')
                    .append(csvCell(item.kind()))
                    .append(',')
                    .append(csvCell(item.entryNo()))
                    .append(',')
                    .append(item.amountMinor())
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

    private ConsoleViews.SettlementStatementDetailView toDetail(SettlementStatement.Detail detail) {
        return new ConsoleViews.SettlementStatementDetailView(
                toView(detail.statement()),
                detail.items().stream()
                        .map(item -> new ConsoleViews.SettlementStatementItemRow(
                                item.lineNo(),
                                item.entryNo(),
                                item.kind(),
                                item.amountMinor(),
                                item.currency(),
                                item.occurredAt()))
                        .toList());
    }

    private ConsoleViews.SettlementStatementView toView(SettlementStatement statement) {
        return new ConsoleViews.SettlementStatementView(
                statement.id(),
                statement.batchId(),
                statement.merchantId(),
                queryRepository.merchantName(statement.merchantId()).orElse(null),
                statement.currency(),
                statement.periodStart(),
                statement.periodEnd(),
                statement.paidMinor(),
                statement.refundedMinor(),
                statement.netMinor(),
                statement.itemCount(),
                statement.batchStatus(),
                statement.journalEntryNo(),
                statement.reversalEntryNo(),
                statement.generatedAt(),
                statement.generatedBy());
    }
}
