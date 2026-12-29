package io.github.rock.yichen.pay.app.metrics;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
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
}
