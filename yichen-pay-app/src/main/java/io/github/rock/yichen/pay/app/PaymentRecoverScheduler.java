package io.github.rock.yichen.pay.app;

import io.github.rock.yichen.pay.app.metrics.ScheduledJobMetrics;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 普通支付单悬置回查的调度（ADR 0112）。
 *
 * <p>默认关闭（{@code yichen.payment.recover.enabled=false}）。刻意不挂在
 * {@code SubscriptionBillingScheduler} 上：支付侧兜底与订阅计费没有业务关系，关掉计费不该
 * 连带关掉它。回查只读渠道、写入靠乐观锁收敛，多实例重复触发无害。</p>
 */
@Component
@ConditionalOnProperty(name = "yichen.payment.recover.enabled", havingValue = "true")
public class PaymentRecoverScheduler {

    private static final Logger log = LoggerFactory.getLogger(PaymentRecoverScheduler.class);

    private final PaymentRecoverJob job;
    private final ScheduledJobMetrics jobMetrics;

    public PaymentRecoverScheduler(PaymentRecoverJob job, ScheduledJobMetrics jobMetrics) {
        this.job = job;
        this.jobMetrics = jobMetrics;
        // 装配开关 yichen.payment.recover.enabled 默认 false：bean 在即等于启用（ADR 0210）
        jobMetrics.enabled("payment-recover", true);
    }

    @Scheduled(cron = "${yichen.payment.recover.cron:0 20 */2 * * ?}", zone = "${yichen.schedule.zone:Asia/Shanghai}")
    public void scheduledRun() {
        try {
            PaymentRecoverJob.RecoverRunSummary summary = job.runOnce();
            log.info("普通支付单悬置回查调度完成: {}", summary);
        } catch (RuntimeException ex) {
            jobMetrics.failed("payment-recover");
            log.warn("普通支付单悬置回查调度异常", ex);
        }
    }
}
