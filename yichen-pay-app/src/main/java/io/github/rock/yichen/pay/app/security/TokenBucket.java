package io.github.rock.yichen.pay.app.security;

/** 固定容量、每分钟匀速补满的令牌桶，供单实例限流复用。 */
final class TokenBucket {

    private final int capacity;
    private double tokens;
    private long lastRefillNanos;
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
