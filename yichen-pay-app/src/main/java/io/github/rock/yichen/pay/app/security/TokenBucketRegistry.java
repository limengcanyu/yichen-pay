package io.github.rock.yichen.pay.app.security;

import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 单实例令牌桶表：按 key 惰性创建；表满时先淘汰空闲桶，仍满则拒绝新 key，
 * 避免限流本身成为内存放大器。
 */
final class TokenBucketRegistry {

    private final int tokensPerMinute;
    private final int maxClients;
    private final long idleNanos;
    private final ConcurrentHashMap<String, TokenBucket> buckets = new ConcurrentHashMap<>();

    TokenBucketRegistry(int tokensPerMinute, int maxClients, Duration idle) {
        this.tokensPerMinute = Math.max(1, tokensPerMinute);
        this.maxClients = Math.max(1, maxClients);
        this.idleNanos = idle.toNanos();
    }

    boolean tryAcquire(String key) {
        TokenBucket bucket = buckets.get(key);
        if (bucket == null && buckets.size() >= maxClients) {
            evictIdle();
            if (buckets.size() >= maxClients) {
                return false;
            }
        }
        if (bucket == null) {
            bucket = buckets.computeIfAbsent(key, ignored -> new TokenBucket(tokensPerMinute));
        }
        return bucket.tryAcquire();
    }

    private void evictIdle() {
        long cutoff = System.nanoTime() - idleNanos;
        buckets.entrySet().removeIf(entry -> entry.getValue().lastUsedNanos() < cutoff);
    }
}
