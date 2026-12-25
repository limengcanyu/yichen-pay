package io.github.rock.yichen.pay.app.api;

import io.github.rock.yichen.pay.app.reconciliation.ChannelStatementImportService;
import io.github.rock.yichen.pay.app.reconciliation.ReconciliationService;
import java.time.LocalDate;
import java.util.List;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 对账接口：手工触发日终对账、查询批次明细、处理差错工单。
 */
@RestController
@RequestMapping("/api/reconciliation")
public class ReconciliationController {

    private final ReconciliationService service;
    private final ChannelStatementImportService statementImportService;

    public ReconciliationController(
            ReconciliationService service, ChannelStatementImportService statementImportService) {
        this.service = service;
        this.statementImportService = statementImportService;
    }

    /**
     * 导入渠道流水，供真实账单或人工核对结果落库。相同流水幂等跳过。
     */
    @PostMapping("/statements")
    public ChannelStatementImportService.ImportResult importStatements(
            @RequestParam(value = "provider", required = false) String provider,
            @RequestBody List<ChannelStatementImportService.StatementInput> statements) {
        return statementImportService.importStatements(provider, statements);
    }

    @PostMapping("/batches")
    public ReconciliationService.BatchSummary reconcile(
            @RequestParam("bizDate") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate bizDate) {
        return service.reconcile(bizDate);
    }

    @GetMapping("/batches/{batchId}")
    public ReconciliationService.BatchDetail get(@PathVariable("batchId") String batchId) {
        return service.queryBatch(batchId);
    }

    /**
     * 删除已有批次并对同一业务日重新对账。补录或修正渠道流水后，用它复算以闭合差错。
     */
    @PostMapping("/batches/{batchId}/rerun")
    public ReconciliationService.BatchSummary rerun(@PathVariable("batchId") String batchId) {
        // 开放 API 契约保持 BatchSummary：对比是控制台运营证据，不进开放契约（ADR 0079）
        return service.rerunBatch(batchId).batch();
    }

    @PostMapping("/tickets/{ticketId}/resolve")
    public ReconciliationService.ReconTicket resolve(
            @PathVariable("ticketId") String ticketId, @RequestBody ResolveRequest request) {
        return service.resolveTicket(ticketId, request.remark());
    }

    public record ResolveRequest(String remark) {}
}
