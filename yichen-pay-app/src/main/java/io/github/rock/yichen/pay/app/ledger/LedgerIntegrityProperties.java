package io.github.rock.yichen.pay.app.ledger;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 账本一致性巡检的配置（ADR 0088）。默认关闭，与计费、对账调度器保持一致。
 *
 * <p>cron 不放在这里：与项目其他定时任务一致，只在 {@code @Scheduled} 的占位符里给默认值，
 * 避免两处默认值不一致。
 */
@Component
@ConfigurationProperties(prefix = "yichen.ledger.integrity")
public class LedgerIntegrityProperties {

    /** 是否启用后台定时巡检；关闭时控制台的手动巡检接口仍然可用。 */
    private boolean enabled;
    /** 单次扫描条数上限（支付链与退款链各算），与接口一致：默认 200、最大 1000。 */
    private int scanLimit = 200;
    /** 差异总数达到该值即告警；默认 1 表示任何差异都告警。 */
    private long alertThreshold = 1;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public int getScanLimit() {
        return scanLimit;
    }

    public void setScanLimit(int scanLimit) {
        this.scanLimit = scanLimit;
    }

    public long getAlertThreshold() {
        return alertThreshold;
    }

    public void setAlertThreshold(long alertThreshold) {
        this.alertThreshold = alertThreshold;
    }
}
