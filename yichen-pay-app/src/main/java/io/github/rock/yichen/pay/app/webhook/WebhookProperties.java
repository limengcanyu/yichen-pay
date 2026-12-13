package io.github.rock.yichen.pay.app.webhook;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 出站 Webhook 配置。当前为全局单端点，适合单商户自建场景。
 */
@Component
@ConfigurationProperties(prefix = "yichen.webhook")
public class WebhookProperties {

    /** 是否启用后台投递；关闭时事件仍会写入 Outbox。 */
    private boolean enabled;
    /** 接收方地址。 */
    private String endpoint = "";
    /** HMAC-SHA256 签名密钥。 */
    private String secret = "";

    /** 投递失败的最大尝试次数，超过后置为 DEAD。 */
    private int maxAttempts = 5;
    /** 单轮最多抢占的事件数。 */
    private int batchSize = 20;
    /** 单次 HTTP 投递超时秒数。 */
    private int timeoutSeconds = 5;
    /** SENDING 超过该秒数视为进程崩溃遗留，回收为 PENDING 重新投递。 */
    private long sendingTimeoutSeconds = 300;

    /** 首次重试的退避秒数，后续按指数增长。 */
    private long baseBackoffSeconds = 30;
    /** 重试退避上限秒数，避免退避时间无限增长。 */
    private long maxBackoffSeconds = 3600;
    /** SENT 事件保留天数，到期删除；<=0 表示不清理。 */
    private long sentRetentionDays = 7;
    /** DEAD 事件保留天数，到期删除；<=0 表示不清理。 */
    private long deadRetentionDays = 30;
    /** PENDING 事件保留天数，避免 Webhook 长期关闭时事件无限堆积；<=0 表示不清理。 */
    private long pendingRetentionDays = 30;

    /** 积压告警：最老 PENDING 等待秒数达到该值即告警；<=0 关闭该条件。 */
    private long alertPendingSeconds = 900;
    /** 积压告警：DEAD 数量达到该值即告警；<=0 关闭该条件。 */
    private long alertDeadThreshold = 50;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getEndpoint() {
        return endpoint;
    }

    public void setEndpoint(String endpoint) {
        this.endpoint = endpoint;
    }

    public String getSecret() {
        return secret;
    }

    public void setSecret(String secret) {
        this.secret = secret;
    }

    public int getMaxAttempts() {
        return maxAttempts;
    }

    public void setMaxAttempts(int maxAttempts) {
        this.maxAttempts = maxAttempts;
    }

    public int getBatchSize() {
        return batchSize;
    }

    public void setBatchSize(int batchSize) {
        this.batchSize = batchSize;
    }

    public int getTimeoutSeconds() {
        return timeoutSeconds;
    }

    public void setTimeoutSeconds(int timeoutSeconds) {
        this.timeoutSeconds = timeoutSeconds;
    }

    public long getSendingTimeoutSeconds() {
        return sendingTimeoutSeconds;
    }

    public void setSendingTimeoutSeconds(long sendingTimeoutSeconds) {
        this.sendingTimeoutSeconds = sendingTimeoutSeconds;
    }

    public long getBaseBackoffSeconds() {
        return baseBackoffSeconds;
    }

    public void setBaseBackoffSeconds(long baseBackoffSeconds) {
        this.baseBackoffSeconds = baseBackoffSeconds;
    }

    public long getMaxBackoffSeconds() {
        return maxBackoffSeconds;
    }

    public void setMaxBackoffSeconds(long maxBackoffSeconds) {
        this.maxBackoffSeconds = maxBackoffSeconds;
    }

    public long getSentRetentionDays() {
        return sentRetentionDays;
    }

    public void setSentRetentionDays(long sentRetentionDays) {
        this.sentRetentionDays = sentRetentionDays;
    }

    public long getDeadRetentionDays() {
        return deadRetentionDays;
    }

    public void setDeadRetentionDays(long deadRetentionDays) {
        this.deadRetentionDays = deadRetentionDays;
    }

    public long getPendingRetentionDays() {
        return pendingRetentionDays;
    }

    public void setPendingRetentionDays(long pendingRetentionDays) {
        this.pendingRetentionDays = pendingRetentionDays;
    }

    public long getAlertPendingSeconds() {
        return alertPendingSeconds;
    }

    public void setAlertPendingSeconds(long alertPendingSeconds) {
        this.alertPendingSeconds = alertPendingSeconds;
    }

    public long getAlertDeadThreshold() {
        return alertDeadThreshold;
    }

    public void setAlertDeadThreshold(long alertDeadThreshold) {
        this.alertDeadThreshold = alertDeadThreshold;
    }
}
