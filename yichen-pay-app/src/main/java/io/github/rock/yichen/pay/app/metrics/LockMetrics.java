package io.github.rock.yichen.pay.app.metrics;

import io.github.rock.yichen.pay.app.lock.LockScope;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

/**
 * 等锁超时的计数（ADR 0136）。
 *
 * <p>超时本身不是错误，频率才是信号：偶发是「正好撞上」，持续增长说明有事务长期持锁——那不是忙，
 * 是有个事务忘了提交，或某个批次把 HTTP 调用包进了事务（M4-0 明确禁止的形态）又回来了。没有这个
 * 计数器，这类问题只能靠人事后 grep 日志。</p>
 */
@Component
public class LockMetrics {

    private final MeterRegistry registry;

    public LockMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    /**
     * 记一次等锁超时；标签来自 {@link LockScope}，基数固定 5 种组合。
     *
     * <p>{@code Counter.builder(...).register(...)} 对同一组标签是幂等的（registry 内部复用 meter），
     * 所以不必自己缓存，也就没有「忘注册」的路径。</p>
     */
    public void timeout(LockScope scope) {
        Counter.builder("yichen.lock.timeouts")
                .description("等行锁超过上限而放弃的次数")
                .tag("zone", scope.zone())
                .tag("target", scope.target())
                .register(registry)
                .increment();
    }
}
