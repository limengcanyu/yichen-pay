package io.github.rock.yichen.pay.app.security;

/** 控制台登录失败次数超限，由 API 异常处理器映射为 429 并带上 Retry-After。 */
public class LoginAttemptsExceededException extends RuntimeException {

    private final long retryAfterSeconds;

    public LoginAttemptsExceededException(long retryAfterSeconds) {
        super("登录失败次数过多，请稍后重试");
        this.retryAfterSeconds = Math.max(1, retryAfterSeconds);
    }

    public long retryAfterSeconds() {
        return retryAfterSeconds;
    }
}
