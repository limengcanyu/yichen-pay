package io.github.rock.yichen.pay.app.api;

import io.github.rock.yichen.pay.app.reconciliation.ReconciliationService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

/**
 * 对账接口：手工触发日终对账、查询批次明细、处理差错工单。
 */
@RestController
@RequestMapping("/api/reconciliation")
public class ReconciliationController {

    private final ReconciliationService service;

    public ReconciliationController(ReconciliationService service) {
        this.service = service;
    }

    @PostMapping("/batches")
    public ReconciliationService.BatchSummary reconcile(
            @RequestParam("bizDate") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate bizDate) {
        return service.reconcile(bizDate);
    }

    @GetMapping("/batches/{batchId}")
    public ReconciliationService.BatchDetail get(@PathVariable String batchId) {
        return service.queryBatch(batchId);
    }

    @PostMapping("/tickets/{ticketId}/resolve")
    public ReconciliationService.ReconTicket resolve(@PathVariable String ticketId,
                                                     @RequestBody ResolveRequest request) {
        return service.resolveTicket(ticketId, request.remark());
    }

    public record ResolveRequest(String remark) {
    }
}
