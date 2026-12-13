package io.github.rock.yichen.pay.app.security;

/** 固定容量、每分钟匀速补满的令牌桶，供单实例限流复用。 */
final class TokenBucket {

    /** 桶容量，等于每分钟允许的请求数。 */
    private final int capacity;
    /** 当前可用令牌数，按时间匀速补充。 */
    private double tokens;
    /** 上次补充令牌的时间戳（纳秒），用于计算新增令牌。 */
    private long lastRefillNanos;
    /** 上次访问时间（纳秒），供注册表淘汰空闲桶。 */
    private volatile long lastUsedNanos;

    TokenBucket(int capacity) {
        this.capacity = Math.max(1, capacity);
        this.tokens = this.capacity;
        this.lastRefillNanos = System.nanoTime();
        this.lastUsedNanos = this.lastRefillNanos;
    }

    synchronized boolean tryAcquire() {
        long now = System.nanoTime();
        lastUsedNanos = now;
        double elapsed = Math.max(0, now - lastRefillNanos);
        tokens = Math.min(capacity, tokens + elapsed * (capacity / 60_000_000_000.0));
        lastRefillNanos = now;
        if (tokens < 1) {
            return false;
        }
        tokens -= 1;
        return true;
    }

    long lastUsedNanos() {
        return lastUsedNanos;
    }

    int capacity() {
        return capacity;
    }
}
