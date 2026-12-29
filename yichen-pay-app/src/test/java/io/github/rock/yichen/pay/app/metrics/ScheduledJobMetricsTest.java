package io.github.rock.yichen.pay.app.metrics;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 定时任务失败计数的单元测试（ADR 0208）。
 *
 * <p>不启动 Spring：这个类是纯内存的 {@code Counter} 聚合，用 {@link SimpleMeterRegistry} 就能验证
 * 「同一个任务累加、不同任务分开、没失败过读 0」这三件事——它们正是告警与面板口径的全部依赖。
 */
class ScheduledJobMetricsTest {

    @Test
    @DisplayName("同一任务的失败累加，不同任务分开计")
    void countsPerTask() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        ScheduledJobMetrics metrics = new ScheduledJobMetrics(registry);

        metrics.failed("ledger-integrity");
        metrics.failed("ledger-integrity");
        metrics.failed("reconciliation");

        assertEquals(2.0, metrics.failures("ledger-integrity"));
        assertEquals(1.0, metrics.failures("reconciliation"));
        assertEquals(
                2.0,
                registry.get("yichen.scheduled.failures")
                        .tag("task", "ledger-integrity")
                        .counter()
                        .count());
    }

    @Test
    @DisplayName("没失败过的任务读 0，不凭空造出一条序列")
    void untouchedTaskIsZero() {
        ScheduledJobMetrics metrics = new ScheduledJobMetrics(new SimpleMeterRegistry());

        metrics.failed("reconciliation");

        assertEquals(0.0, metrics.failures("audit-retention"));
        assertEquals(
                0,
                new SimpleMeterRegistry()
                        .find("yichen.scheduled.failures")
                        .counters()
                        .size(),
                "没调用过 failed 时 registry 里不该有这条序列");
    }

    @Test
    @DisplayName("指标名与 task 标签就是告警与面板引用的那个名字")
    void metricNameIsTheContract() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        new ScheduledJobMetrics(registry).failed("refund-recovery");

        // 告警写的是 increase(yichen_scheduled_failures_total[1h])，面板写的是 sum by (task)；
        // 任何一侧改名都会让告警永不触发（ADR 0141 / 0154），所以名字本身也要有断言
        assertEquals(
                1,
                registry.find("yichen.scheduled.failures")
                        .tag("task", "refund-recovery")
                        .counters()
                        .size());
        assertEquals(
                0,
                registry.find("yichen.scheduled.failures")
                        .tag("job", "refund-recovery")
                        .counters()
                        .size());
    }
}
