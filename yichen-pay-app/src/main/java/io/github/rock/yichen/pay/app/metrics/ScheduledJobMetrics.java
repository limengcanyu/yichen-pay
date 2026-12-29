package io.github.rock.yichen.pay.app.metrics;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.stereotype.Component;

/**
 * 定时任务的失败计数（ADR 0208）。
 *
 * <p>所有 {@code @Scheduled} 入口都在 {@code catch} 里吞掉异常、只留一行 {@code log.warn}——这是刻意的
 * （ADR 0163：一个任务崩一次不能带倒其它任务、不能退出进程），代价是失败完全静默：日志走 stdout，
 * 被宿主机轮转掉之后，一个连续失败两周的任务在面板上与「一切正常」长得一模一样。这个类给每个任务
 * 一个指标出口，让失败至少能被 {@code YichenScheduledJobFailures} 叫醒。
 *
 * <p>标签名用 {@code task} 而不用 {@code job}：{@code job} 是 Prometheus 抓取配置的标签，指标 label
 * 守卫（ADR 0154）把它当外部标签白名单跳过，用了就没人校验它是否真的注册在指标上。
 */
@Component
public class ScheduledJobMetrics {

    private final MeterRegistry registry;
    /** 按任务名缓存 Counter：{@code register} 幂等但要走一遍 registry 的查找，热点任务每 2 秒一次。 */
    private final Map<String, Counter> counters = new ConcurrentHashMap<>();
    /** 启用状态的持有者：Gauge 只持弱引用，holder 必须被这里强引用住（ADR 0210）。 */
    private final Map<String, AtomicInteger> enablement = new ConcurrentHashMap<>();

    public ScheduledJobMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    /**
     * 记一次「这一轮任务抛了异常」。只在调度入口的 {@code catch} 里调用，不改异常处理语义。
     *
     * @param task 任务名，kebab 形式（如 {@code ledger-integrity}），与 {@code docs/operations.md}
     *     的清单逐条对应；同名会被脚本挡住（ADR 0208 的 R2）
     */
    public void failed(String task) {
        counters.computeIfAbsent(task, name -> Counter.builder("yichen.scheduled.failures")
                        .description("定时任务每轮执行抛异常的次数（按任务名）")
                        .tag("task", name)
                        .register(registry))
                .increment();
    }

    /** 当前某个任务名的累计失败次数；供测试与运维排查直接读。 */
    public double failures(String task) {
        Counter counter = counters.get(task);
        return counter == null ? 0.0 : counter.count();
    }

    /**
     * 注册「这个任务这一轮会不会真的干活」的 Gauge，值 1 会跑、0 装了但方法体会早退（ADR 0210）。
     *
     * <p>为什么需要它：{@link #failed(String)} 只覆盖「跑了之后失败」。「类上有
     * {@code @ConditionalOnProperty}、开关默认关」的任务连 bean 都不存在，{@link #failed(String)} 的
     * 序列永不出现；「bean 在、但方法体第一句 {@code if (!props.isEnabled()) return;}」的任务
     * 失败恒 0。两种情况在 PromQL 里都是空集或 0，与「跑得很顺」无法区分。
     *
     * <p>值放在 {@code AtomicInteger} 里而不是用 {@code Gauge.builder(name, () -> ...)} 的弱引用形态：
     * Gauge 只持有弱引用，弱引用被回收后读数静默变成 NaN。这里由 Map 强引用住 holder。
     *
     * <p>不注册 {@code 0} 来表示「未装配」：{@code @ConditionalOnProperty} 的 bean 不存在、构造器不执行，
     * 指标缺失本身就是「没装」的事实，面板用 {@code count()} 与 {@code sum()} 把两件事分开看。
     *
     * @param task 任务名，与 {@link #failed(String)} 的清单逐条对应
     * @param active 这一轮是否会真的执行；装配条件决定的任务一律传 {@code true}（bean 在即等于启用）
     */
    public void enabled(String task, boolean active) {
        AtomicInteger holder = enablement.computeIfAbsent(task, name -> {
            AtomicInteger value = new AtomicInteger(active ? 1 : 0);
            Gauge.builder("yichen.scheduled.enabled", value, AtomicInteger::doubleValue)
                    .description("定时任务这一轮是否会真的执行（1 启用 / 0 装配但早退；序列缺失＝未装配）")
                    .tag("task", name)
                    .register(registry);
            return value;
        });
        holder.set(active ? 1 : 0);
    }

    /** 当前某个任务名的启用状态；未注册过则该任务未装配，返回 {@code -1}。 */
    public double enablement(String task) {
        AtomicInteger holder = enablement.get(task);
        return holder == null ? -1.0 : holder.get();
    }
}
