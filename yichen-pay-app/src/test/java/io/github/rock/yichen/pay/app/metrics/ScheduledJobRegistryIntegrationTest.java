package io.github.rock.yichen.pay.app.metrics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.app.AbstractPostgresIntegrationTest;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * 默认配置下定时任务的启用矩阵必须等于 ADR 0210 与运维文档写的那张表。
 *
 * <p>这是「默认部署到底哪几个任务在跑」的唯一硬断言。三种改动会让它红，而构建本身不会：
 * 改某个开关的默认值、把 {@code @ConditionalOnProperty} 换成方法体早退、新增任务忘了注册
 * {@code enabled(...)}。这三种都是「面板上看不出区别、行为已经变了」的改动，必须过一次显式评审。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@AutoConfigureMetrics
class ScheduledJobRegistryIntegrationTest extends AbstractPostgresIntegrationTest {

    /** 默认配置下装配的 6 个任务：4 个真跑 + 2 个装了但方法体早退。 */
    private static final Set<String> INSTALLED = Set.of(
            "audit-retention",
            "outbox-cleanup",
            "refund-recovery",
            "webhook-backlog",
            "ledger-integrity",
            "webhook-delivery");

    /** 其中真的会干活的 4 个。 */
    private static final Set<String> RUNNING =
            Set.of("audit-retention", "outbox-cleanup", "refund-recovery", "webhook-backlog");

    /** 装配开关默认关闭、bean 不存在的 8 个。 */
    private static final Set<String> NOT_INSTALLED = Set.of(
            "billing-advance",
            "billing-charge",
            "charge-resolve",
            "past-due-closure",
            "trial-expiry",
            "invoice-overdue",
            "payment-recover",
            "reconciliation");

    @Autowired
    private MeterRegistry registry;

    @Test
    @DisplayName("默认配置下 6 个任务装配、其中 4 个会真的执行")
    void defaultEnablementMatrix() {
        Map<String, Double> byTask = enablement();
        assertEquals(INSTALLED, byTask.keySet(), "装配集合必须与 ADR 0210 的默认矩阵一致");
        for (String task : RUNNING) {
            assertEquals(1.0, byTask.get(task), task + " 无开关，默认每轮都执行");
        }
        assertEquals(0.0, byTask.get("ledger-integrity"), "账本巡检默认 enabled=false：装配但每轮 early return");
        assertEquals(0.0, byTask.get("webhook-delivery"), "Webhook 投递默认 enabled=false：装配但每轮 early return");
    }

    @Test
    @DisplayName("8 个装配开关默认关闭的任务连序列都没有")
    void disabledTasksHaveNoSeries() {
        for (String task : NOT_INSTALLED) {
            assertNull(
                    registry.find("yichen.scheduled.enabled").tag("task", task).gauge(),
                    task + " 默认不装配，序列必须缺失——缺失本身就是「没装」的事实，不注册 0");
        }
    }

    @Test
    @DisplayName("装配数与启用数分开可数：count=6 sum=4")
    void countsSeparateInstalledFromRunning() {
        double installed = registry.find("yichen.scheduled.enabled").gauges().size();
        double running = registry.find("yichen.scheduled.enabled").gauges().stream()
                .mapToDouble(Gauge::value)
                .sum();
        assertEquals(6.0, installed, "面板「装配 / 启用」的第一条 query");
        assertEquals(4.0, running, "面板「装配 / 启用」的第二条 query");
        assertTrue(installed > running, "默认部署必然「装的多、跑的少」——正是 ADR 0210 要说的事");
    }

    private Map<String, Double> enablement() {
        Map<String, Double> byTask = new TreeMap<>();
        for (Gauge gauge : registry.find("yichen.scheduled.enabled").gauges()) {
            byTask.put(gauge.getId().getTag("task"), gauge.value());
        }
        return byTask;
    }
}
