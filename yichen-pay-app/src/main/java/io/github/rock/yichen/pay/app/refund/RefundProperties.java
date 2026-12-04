package io.github.rock.yichen.pay.app.refund;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 退款补偿配置。两阶段退款提交后若阶段二未完成，由补偿任务按此配置扫描并收敛。
 */
@Component
@ConfigurationProperties(prefix = "yichen.refund")
public class RefundProperties {

    /** PROCESSING 超过该秒数仍未完成，视为卡单并进入补偿。 */
    private long processingTimeoutSeconds = 60;
    /** 单次补偿最多处理的退款单数。 */
    private int recoveryBatchSize = 20;

    public long getProcessingTimeoutSeconds() {
        return processingTimeoutSeconds;
    }

    public void setProcessingTimeoutSeconds(long processingTimeoutSeconds) {
        this.processingTimeoutSeconds = processingTimeoutSeconds;
    }

    public int getRecoveryBatchSize() {
        return recoveryBatchSize;
    }

    public void setRecoveryBatchSize(int recoveryBatchSize) {
        this.recoveryBatchSize = recoveryBatchSize;
    }
}
