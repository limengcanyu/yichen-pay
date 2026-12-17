package io.github.rock.yichen.pay.app.console;

import io.github.rock.yichen.pay.app.audit.AuditLogRepository;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 平台管理员查询审计日志，可按操作人、动作与商户过滤。 */
@RestController
@RequestMapping("/api/console")
public class ConsoleAuditLogController {

    private final AuditLogRepository auditLogRepository;

    public ConsoleAuditLogController(AuditLogRepository auditLogRepository) {
        this.auditLogRepository = auditLogRepository;
    }

    @GetMapping("/audit-logs")
    public ConsoleViews.PageResponse<ConsoleViews.AuditLogRow> listAuditLogs(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String actor,
            @RequestParam(required = false) String action,
            @RequestParam(required = false) String merchantId) {
        int safePage = ConsoleSupport.page(page);
        int safeSize = ConsoleSupport.pageSize(size);
        AuditLogRepository.AuditLogPage result = auditLogRepository.list(
                ConsoleSupport.blankToNull(actor),
                ConsoleSupport.blankToNull(action),
                ConsoleSupport.blankToNull(merchantId),
                safePage,
                safeSize);
        List<ConsoleViews.AuditLogRow> rows = result.items().stream()
                .map(entry -> new ConsoleViews.AuditLogRow(
                        entry.id(),
                        entry.actor(),
                        entry.action(),
                        entry.targetType(),
                        entry.targetId(),
                        entry.merchantId(),
                        entry.detail(),
                        entry.createdAt()))
                .toList();
        return new ConsoleViews.PageResponse<>(rows, result.total(), safePage, safeSize);
    }
}
