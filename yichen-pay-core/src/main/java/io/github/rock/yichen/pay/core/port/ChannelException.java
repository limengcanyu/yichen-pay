package io.github.rock.yichen.pay.core.port;

/**
 * 渠道调用异常。{@code retryable} 为 true 时，允许在尚未取得渠道交易号前换渠道重试。
 */
public class ChannelException extends RuntimeException {

    private final boolean retryable;

    public ChannelException(String message, boolean retryable) {
        super(message);
        this.retryable = retryable;
    }

    public ChannelException(String message, boolean retryable, Throwable cause) {
        super(message, cause);
        this.retryable = retryable;
    }

    public boolean retryable() {
        return retryable;
    }
}
