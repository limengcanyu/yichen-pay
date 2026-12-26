package io.github.rock.yichen.pay.app.console;

import io.github.rock.yichen.pay.app.audit.AuditLogRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

/**
 * 控制台操作的审计记录：动作已成功时审计失败只记日志，不反向失败主流程。
 *
 * <p>列宽与 {@code audit_log} 的建表迁移同源（ADR 0172）：写前按列宽收敛，超长截断并计数，不让数据库抛
 * {@code value too long} 后整条审计被 catch 吞掉；落库失败计 {@code yichen.audit.write_failed}，
 * 由告警规则 {@code YichenAuditWriteFailures} 盯住。
 */
@Component
public class ConsoleAuditRecorder {

    private static final Logger log = LoggerFactory.getLogger(ConsoleAuditRecorder.class);

    /** 与 {@code V11__add_audit_log.sql} 的 action VARCHAR(64) 对齐，脚本 R8 校验两处一致。 */
    static final int ACTION_MAX = 64;

    /** target_type VARCHAR(32)：ADR 0171 时最长的资源名正好 32 字符，没有余量。 */
    static final int TARGET_TYPE_MAX = 32;

    /** actor VARCHAR(128)。 */
    static final int ACTOR_MAX = 128;

    /** target_id VARCHAR(128)。 */
    static final int TARGET_ID_MAX = 128;

    /** merchant_id VARCHAR(64)。 */
    static final int MERCHANT_ID_MAX = 64;

    /** detail VARCHAR(500)：截断是历史行为，保留。 */
    static final int DETAIL_MAX = 500;

    private final AuditLogRepository auditLogRepository;
    private final Clock clock;
    private final MeterRegistry registry;
    private final Counter writeFailed;

    public ConsoleAuditRecorder(AuditLogRepository auditLogRepository, Clock clock, MeterRegistry meterRegistry) {
        this.auditLogRepository = auditLogRepository;
        this.clock = clock;
        this.registry = meterRegistry;
        this.writeFailed = Counter.builder("yichen.audit.write_failed")
                .description("审计日志落库失败的次数：失败意味着这条操作没有留痕")
                .register(meterRegistry);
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
        String fittedAction = fit("action", action, ACTION_MAX);
        try {
            auditLogRepository.insert(
                    fit("actor", authentication.getName(), ACTOR_MAX),
                    fittedAction,
                    fit("target_type", targetType, TARGET_TYPE_MAX),
                    fit("target_id", targetId, TARGET_ID_MAX),
                    fit("merchant_id", merchantId, MERCHANT_ID_MAX),
                    fit("detail", detail, DETAIL_MAX),
                    clock.instant());
        } catch (RuntimeException e) {
            writeFailed.increment();
            log.error("写入审计日志失败: action={}, targetId={}", fittedAction, targetId, e);
        }
    }

    /**
     * 收敛到列宽：超长截断并计数。
     *
     * <p>截断是退让不是解决——超长说明上游传错了（顶格的 {@code target_type} 尤其危险），但审计必须留下来，
     * 所以留截断值加可告警的计数，而不是让整条记录丢失。
     */
    private String fit(String column, String value, int max) {
        if (value == null) {
            return "";
        }
        if (value.length() <= max) {
            return value;
        }
        Counter.builder("yichen.audit.truncated")
                .description("写入前被截断到列宽的审计字段数：超长说明上游传了超过列宽的值")
                .tag("column", column)
                .register(registry)
                .increment();
        log.warn("审计字段 {} 超过列宽 {}，已截断（原长 {}）", column, max, value.length());
        return value.substring(0, max);
    }
}
