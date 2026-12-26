package io.github.rock.yichen.pay.app.console;

import io.github.rock.yichen.pay.app.audit.AuditLogRepository;
import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

/** 控制台操作的审计记录：动作已成功时审计失败只记日志，不反向失败主流程。 */
@Component
public class ConsoleAuditRecorder {

    private static final Logger log = LoggerFactory.getLogger(ConsoleAuditRecorder.class);
    private static final int DETAIL_MAX_LENGTH = 500;

    private final AuditLogRepository auditLogRepository;
    private final Clock clock;

    public ConsoleAuditRecorder(AuditLogRepository auditLogRepository, Clock clock) {
        this.auditLogRepository = auditLogRepository;
        this.clock = clock;
    }

    /** 按 {@link AuditAction} 记录（ADR 0171）：动作名由编译器保证，写库时取 {@code name()}。 */
    public void record(
            Authentication authentication,
            AuditAction action,
            String targetType,
            String targetId,
            String merchantId,
            String detail) {
        record(authentication, action.name(), targetType, targetId, merchantId, detail);
    }

    public void record(
            Authentication authentication,
            String action,
            String targetType,
            String targetId,
            String merchantId,
            String detail) {
        try {
            auditLogRepository.insert(
                    authentication.getName(),
                    action,
                    targetType,
                    targetId,
                    merchantId,
                    truncate(detail),
                    clock.instant());
        } catch (RuntimeException e) {
            log.error("写入审计日志失败: action={}, targetId={}", action, targetId, e);
        }
    }

    private static String truncate(String detail) {
        if (detail == null) {
            return "";
        }
        return detail.length() <= DETAIL_MAX_LENGTH ? detail : detail.substring(0, DETAIL_MAX_LENGTH);
    }
}
