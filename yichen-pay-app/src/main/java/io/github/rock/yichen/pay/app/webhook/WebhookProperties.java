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
    private int maxAttempts = 5;
    private int batchSize = 20;
    private int timeoutSeconds = 5;
    /** SENDING 超过该秒数视为进程崩溃遗留，回收为 PENDING 重新投递。 */
    private long sendingTimeoutSeconds = 300;
    private long baseBackoffSeconds = 30;
    private long maxBackoffSeconds = 3600;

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

    public long getBaseBackoffSeconds() {        return baseBackoffSeconds;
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
}
