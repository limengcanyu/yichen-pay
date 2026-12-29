package io.github.rock.yichen.pay.app.billing;

import io.github.rock.yichen.pay.app.metrics.ScheduledJobMetrics;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 订阅计费自动调度：按 {@code yichen.billing.cron} 推进到期账期并自动出账。
 * <p>
 * 默认关闭（{@code yichen.billing.scheduler-enabled=false}）。任务本身可重复执行，
 * 多实例同时触发靠乐观锁与唯一索引收敛；调度异常只记日志，不影响其它定时任务。
 */
@Component
@ConditionalOnProperty(name = "yichen.billing.scheduler-enabled", havingValue = "true")
public class SubscriptionBillingScheduler {

    private static final Logger log = LoggerFactory.getLogger(SubscriptionBillingScheduler.class);

    private final SubscriptionBillingJob job;
    private final InvoiceOverdueJob overdueJob;
    private final SubscriptionChargeJob chargeJob;
    private final ChargeUnknownResolveJob resolveJob;
    private final PastDueClosureJob pastDueJob;
    private final TrialExpiryJob trialExpiryJob;
    private final ScheduledJobMetrics jobMetrics;

    public SubscriptionBillingScheduler(
            SubscriptionBillingJob job,
            InvoiceOverdueJob overdueJob,
            SubscriptionChargeJob chargeJob,
            ChargeUnknownResolveJob resolveJob,
            PastDueClosureJob pastDueJob,
            TrialExpiryJob trialExpiryJob,
            ScheduledJobMetrics jobMetrics) {
        this.job = job;
        this.overdueJob = overdueJob;
        this.chargeJob = chargeJob;
        this.resolveJob = resolveJob;
        this.pastDueJob = pastDueJob;
        this.trialExpiryJob = trialExpiryJob;
        this.jobMetrics = jobMetrics;
        // 六个任务共用一个装配开关 yichen.billing.scheduler-enabled（默认 false）：
        // bean 在即等于启用，关掉时 bean 不存在、指标缺失就是「没装」（ADR 0210）
        jobMetrics.enabled("billing-advance", true);
        jobMetrics.enabled("billing-charge", true);
        jobMetrics.enabled("charge-resolve", true);
        jobMetrics.enabled("past-due-closure", true);
        jobMetrics.enabled("trial-expiry", true);
        jobMetrics.enabled("invoice-overdue", true);
    }

    @Scheduled(cron = "${yichen.billing.cron:0 30 2 * * ?}", zone = "${yichen.schedule.zone:Asia/Shanghai}")
    public void scheduledRun() {
        try {
            SubscriptionBillingJob.BillingRunSummary summary = job.runOnce();
            log.info("订阅计费自动调度完成: {}", summary);
        } catch (RuntimeException ex) {
            jobMetrics.failed("billing-advance");
            log.warn("订阅计费自动调度异常", ex);
        }
    }

    /** 自动扣款，默认每小时第 5 分钟，与计费任务共用开关。 */
    @Scheduled(cron = "${yichen.billing.charge-cron:0 5 * * * *}", zone = "${yichen.schedule.zone:Asia/Shanghai}")
    public void scheduledChargeRun() {
        try {
            SubscriptionChargeJob.ChargeRunSummary summary = chargeJob.runOnce();
            log.info("订阅自动扣款调度完成: {}", summary);
        } catch (RuntimeException ex) {
            jobMetrics.failed("billing-charge");
            log.warn("订阅自动扣款调度异常", ex);
        }
    }

    /** 扣款结果未知的收口，默认每 10 分钟，与计费任务共用开关。 */
    @Scheduled(
            cron = "${yichen.billing.charge-resolve-cron:0 */10 * * * *}",
            zone = "${yichen.schedule.zone:Asia/Shanghai}")
    public void scheduledChargeResolveRun() {
        try {
            ChargeUnknownResolveJob.ResolveRunSummary summary = resolveJob.runOnce();
            log.info("扣款结果未知收口调度完成: {}", summary);
        } catch (RuntimeException ex) {
            jobMetrics.failed("charge-resolve");
            log.warn("扣款结果未知收口调度异常", ex);
        }
    }

    /** 逾期订阅收口，默认 04:30，与计费任务共用开关。 */
    @Scheduled(cron = "${yichen.billing.past-due.cron:0 30 4 * * ?}", zone = "${yichen.schedule.zone:Asia/Shanghai}")
    public void scheduledPastDueClosureRun() {
        try {
            PastDueClosureJob.ClosureRunSummary summary = pastDueJob.runOnce();
            log.info("逾期订阅收口调度完成: {}", summary);
        } catch (RuntimeException ex) {
            jobMetrics.failed("past-due-closure");
            log.warn("逾期订阅收口调度异常", ex);
        }
    }

    /** 试用到期处理，默认每小时第 15 分钟，与计费任务共用开关（ADR 0050）。 */
    @Scheduled(
            cron = "${yichen.billing.trial-expiry-cron:0 15 * * * *}",
            zone = "${yichen.schedule.zone:Asia/Shanghai}")
    public void scheduledTrialExpiryRun() {
        try {
            TrialExpiryJob.TrialRunSummary summary = trialExpiryJob.runOnce();
            log.info("试用到期调度完成: {}", summary);
        } catch (RuntimeException ex) {
            jobMetrics.failed("trial-expiry");
            log.warn("试用到期调度异常", ex);
        }
    }

    /** 账单逾期检查，默认 03:00，与计费任务共用开关。 */
    @Scheduled(cron = "${yichen.billing.overdue-cron:0 0 3 * * ?}", zone = "${yichen.schedule.zone:Asia/Shanghai}")
    public void scheduledOverdueRun() {
        try {
            InvoiceOverdueJob.OverdueRunSummary summary = overdueJob.runOnce();
            log.info("账单逾期自动调度完成: {}", summary);
        } catch (RuntimeException ex) {
            jobMetrics.failed("invoice-overdue");
            log.warn("账单逾期自动调度异常", ex);
        }
    }
}
