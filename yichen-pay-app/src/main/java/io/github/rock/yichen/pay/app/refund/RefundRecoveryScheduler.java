package io.github.rock.yichen.pay.app.refund;

import io.github.rock.yichen.pay.app.PaymentApplicationServiceImpl;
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

    public RefundRecoveryScheduler(PaymentApplicationServiceImpl service) {
        this.service = service;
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
            log.warn("退款补偿任务异常", ex);
        }
    }
}
