package io.github.rock.yichen.pay.app.ledger;

import io.github.rock.yichen.pay.app.console.ConsoleQueryRepository;
import io.github.rock.yichen.pay.app.console.ConsoleViews;
import io.github.rock.yichen.pay.app.console.LedgerIntegrityIssue;
import io.github.rock.yichen.pay.app.metrics.ScheduledJobMetrics;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 账本一致性巡检的定时执行与告警（ADR 0088）：按 cron 跑一次 M49 的逐笔巡检，
 * 把结果转成指标，差异数达到阈值时写 WARN 并在状态切换时累加告警次数。
 *
 * <p>扫描实现直接复用 {@link ConsoleQueryRepository#ledgerIntegrity}，不复制 SQL：巡检的凭证号关联与
 * 三类差异判定顺序是踩过坑的口径，两份实现必然漂移（ADR 0063、ADR 0088 决策 1）。
 *
 * <p>只发现不处置：不补账、不开工单、不写审计、不改任何单据状态。
 */
@Component
public class LedgerIntegrityMonitor {

    private static final Logger log = LoggerFactory.getLogger(LedgerIntegrityMonitor.class);

    /** 单次扫描允许的上限，与 {@code GET /api/console/billing/ledger-integrity} 一致。 */
    private static final int MAX_SCAN_LIMIT = 1000;

    /** 一次巡检的结果；scanned 是支付与退款两条链的扫描条数之和。 */
    record IntegrityStatus(long scanned, long findings, boolean alerting) {}

    private final ConsoleQueryRepository queryRepository;
    private final LedgerIntegrityProperties properties;
    /** 最近一次巡检的差异总数，无差异时为 0。 */
    private final AtomicLong findingsGauge = new AtomicLong();
    /** 最近一次巡检扫描的单据数；与 findings 一起看才能区分「干净」与「没扫到」。 */
    private final AtomicLong scannedGauge = new AtomicLong();
    /** 最近一次巡检是否处于告警（1 是 / 0 否）。 */
    private final AtomicInteger alertingGauge = new AtomicInteger();

    private final Counter runs;
    /** 累计发现的差异数，按差异类型打 tag：补账与查改数是两种处置。 */
    private final Map<String, Counter> detectedByIssue = new LinkedHashMap<>();

    private final Counter alerts;

    /** 最近一次巡检结果，用于判断告警状态切换；仅单实例内存保留。 */
    private volatile IntegrityStatus status = new IntegrityStatus(0, 0, false);

    private final ScheduledJobMetrics jobMetrics;

    public LedgerIntegrityMonitor(
            ConsoleQueryRepository queryRepository,
            LedgerIntegrityProperties properties,
            MeterRegistry registry,
            ScheduledJobMetrics jobMetrics) {
        this.jobMetrics = jobMetrics;
        this.queryRepository = queryRepository;
        this.properties = properties;
        // 默认 yichen.ledger.integrity.enabled=false：bean 在、每轮 early return，失败计数永远是 0（ADR 0210）
        jobMetrics.enabled("ledger-integrity", properties.isEnabled());
        Gauge.builder("yichen.ledger.integrity.findings", findingsGauge, AtomicLong::get)
                .description("最近一次账本一致性巡检的差异总数")
                .register(registry);
        Gauge.builder("yichen.ledger.integrity.scanned", scannedGauge, AtomicLong::get)
                .description("最近一次账本一致性巡检扫描的单据数（支付 + 退款）")
                .register(registry);
        Gauge.builder("yichen.ledger.integrity.alerting", alertingGauge, AtomicInteger::get)
                .description("当前是否处于账本一致性告警（1 是 / 0 否）")
                .register(registry);
        // 开关也要暴露：告警规则必须能区分「开着但没扫到」与「压根没启用」
        Gauge.builder("yichen.ledger.integrity.enabled", properties, p -> p.isEnabled() ? 1 : 0)
                .description("账本一致性后台巡检是否启用（1 启用 / 0 关闭）")
                .register(registry);
        this.runs = Counter.builder("yichen.ledger.integrity.runs")
                .description("账本一致性巡检执行次数")
                .register(registry);
        this.alerts = Counter.builder("yichen.ledger.integrity.alerts")
                .description("进入账本一致性告警的次数")
                .register(registry);
        // 直接遍历枚举而不是写死四类：以后再加差异类型（如 ADR 0089 的 ORPHAN_ENTRY）不会漏掉指标
        for (LedgerIntegrityIssue issue : LedgerIntegrityIssue.values()) {
            detectedByIssue.put(
                    issue.name(),
                    Counter.builder("yichen.ledger.integrity.findings.detected")
                            .description("累计发现的账本差异数，按差异类型区分")
                            .tag("issue", issue.name())
                            .register(registry));
        }
    }

    @Scheduled(cron = "${yichen.ledger.integrity.cron:0 40 4 * * ?}", zone = "${yichen.schedule.zone:Asia/Shanghai}")
    public void scheduledCheck() {
        if (!properties.isEnabled()) {
            return;
        }
        try {
            checkOnce();
        } catch (RuntimeException ex) {
            // 巡检失败（数据库不可用等）不能影响其他调度任务，只记日志等下一轮；
            // 但「只记日志」等于账本可能已经不平而面板上一片绿，所以失败必须计数（ADR 0208）
            jobMetrics.failed("ledger-integrity");
            log.warn("账本一致性巡检执行异常", ex);
        }
    }

    /** 执行一次巡检并更新指标与告警状态；供调度器与测试直接调用。 */
    IntegrityStatus checkOnce() {
        int limit = clampLimit(properties.getScanLimit());
        ConsoleViews.LedgerIntegrityView view = queryRepository.ledgerIntegrity(null, limit);

        long scanned = (long) view.checkedPayments() + view.checkedRefunds();
        long findings = view.totalFindings();
        boolean alerting = findings >= properties.getAlertThreshold();

        scannedGauge.set(scanned);
        findingsGauge.set(findings);
        alertingGauge.set(alerting ? 1 : 0);
        runs.increment();
        for (ConsoleViews.LedgerIntegrityBucket bucket : view.byIssue()) {
            Counter counter = detectedByIssue.get(bucket.issue());
            if (counter != null && bucket.count() > 0) {
                counter.increment(bucket.count());
            }
        }

        IntegrityStatus previous = status;
        if (alerting && !previous.alerting()) {
            alerts.increment();
            log.warn(
                    "账本一致性差异告警: scanned={}, findings={}, byIssue={}, threshold={}, 样例={}",
                    scanned,
                    findings,
                    view.byIssue(),
                    properties.getAlertThreshold(),
                    samples(view));
        } else if (!alerting && previous.alerting()) {
            log.info("账本一致性差异已闭合: scanned={}, findings={}", scanned, findings);
        } else if (alerting) {
            log.debug("账本一致性差异持续: scanned={}, findings={}", scanned, findings);
        }

        IntegrityStatus current = new IntegrityStatus(scanned, findings, alerting);
        status = current;
        return current;
    }

    /** 日志里最多带 5 条样例，方便定位是哪类差异，又不至于刷爆日志。 */
    private static String samples(ConsoleViews.LedgerIntegrityView view) {
        return view.findings().stream()
                .limit(5)
                .map(f -> f.orderType() + ":" + f.orderId() + ":" + f.issue())
                .reduce((a, b) -> a + ", " + b)
                .orElse("-");
    }

    /** 扫描条数收进 1..1000：0 或负数会让 SQL 返回空集，静默变成「健康」。 */
    private static int clampLimit(int configured) {
        return Math.max(1, Math.min(configured, MAX_SCAN_LIMIT));
    }
}
