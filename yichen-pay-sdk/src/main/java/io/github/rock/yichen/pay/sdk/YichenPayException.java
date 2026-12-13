package io.github.rock.yichen.pay.sdk;

/**
 * 调用易宸 API 失败时抛出。{@code statusCode} 为 0 表示请求未到达服务端（网络或超时）。
 */
public class YichenPayException extends RuntimeException {

    /** HTTP 状态码；0 表示请求未到达服务端（网络或超时）。 */
    private final int statusCode;

    public YichenPayException(int statusCode, String message) {
        super(message);
        this.statusCode = statusCode;
    }

    public YichenPayException(int statusCode, String message, Throwable cause) {
        super(message, cause);
        this.statusCode = statusCode;
    }

    public int statusCode() {
        return statusCode;
    }
}
