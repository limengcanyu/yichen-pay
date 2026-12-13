package io.github.rock.yichen.pay.app.security;

import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 单实例令牌桶表：按 key 惰性创建；表满时先淘汰空闲桶，仍满则拒绝新 key，
 * 避免限流本身成为内存放大器。容量由调用方按 key 传入，支持商户级差异化配额；
 * 配额变更时重建该 key 的桶，避免旧容量长期生效。
 */
final class TokenBucketRegistry {

    /** 桶表上限，防止任意 key 撑大内存。 */
    private final int maxClients;
    /** 空闲桶的淘汰阈值（纳秒）。 */
    private final long idleNanos;
    /** 按 key 索引的令牌桶。 */
    private final ConcurrentHashMap<String, TokenBucket> buckets = new ConcurrentHashMap<>();

    TokenBucketRegistry(int maxClients, Duration idle) {
        this.maxClients = Math.max(1, maxClients);
        this.idleNanos = idle.toNanos();
    }

    boolean tryAcquire(String key, int tokensPerMinute) {
        int capacity = Math.max(1, tokensPerMinute);
        TokenBucket current = buckets.get(key);
        if (current != null && current.capacity() == capacity) {
            return current.tryAcquire();
        }
        if (current == null && buckets.size() >= maxClients) {
            evictIdle();
            if (buckets.size() >= maxClients) {
                return false;
            }
        }
        TokenBucket bucket = buckets.compute(
                key,
                (ignored, existing) ->
                        existing != null && existing.capacity() == capacity ? existing : new TokenBucket(capacity));
        return bucket.tryAcquire();
    }

    private void evictIdle() {
        long cutoff = System.nanoTime() - idleNanos;
        buckets.entrySet().removeIf(entry -> entry.getValue().lastUsedNanos() < cutoff);
    }
}
