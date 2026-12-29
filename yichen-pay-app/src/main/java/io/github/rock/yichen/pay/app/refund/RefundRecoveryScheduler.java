package io.github.rock.yichen.pay.app.refund;

import io.github.rock.yichen.pay.app.PaymentApplicationServiceImpl;
import io.github.rock.yichen.pay.app.metrics.ScheduledJobMetrics;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 退款卡单补偿调度器。定期重放停留在 PROCESSING 的退款单，保证渠道成功但本地未提交时最终收敛。
 */
@Component
public class RefundRecoveryScheduler {

    private static final Logger log = LoggerFactory.getLogger(RefundRecoveryScheduler.class);

    private final PaymentApplicationServiceImpl service;
    private final ScheduledJobMetrics jobMetrics;

    public RefundRecoveryScheduler(PaymentApplicationServiceImpl service, ScheduledJobMetrics jobMetrics) {
        this.service = service;
        this.jobMetrics = jobMetrics;
        // 无开关，每轮都执行（ADR 0210）
        jobMetrics.enabled("refund-recovery", true);
    }

    @Scheduled(
            fixedDelayString = "${yichen.refund.recovery-interval-ms:60000}",
            initialDelayString = "${yichen.refund.recovery-initial-delay-ms:60000}")
    public void recover() {
        try {
            int recovered = service.recoverStaleRefunds();
            if (recovered > 0) {
                log.info("退款补偿完成: recovered={}", recovered);
            }
        } catch (RuntimeException ex) {
            jobMetrics.failed("refund-recovery");
            log.warn("退款补偿任务异常", ex);
        }
    }
}
