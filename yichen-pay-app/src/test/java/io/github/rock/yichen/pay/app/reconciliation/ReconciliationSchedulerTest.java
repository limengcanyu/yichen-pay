package io.github.rock.yichen.pay.app.reconciliation;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.rock.yichen.pay.app.metrics.ScheduledJobMetrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 调度器是纯单元测试：用桩服务验证业务日计算与异常吞掉，不启动 Spring 上下文。
 */
class ReconciliationSchedulerTest {

    @Test
    @DisplayName("按配置时区计算前一业务日并触发对账")
    void runsPreviousBusinessDayInConfiguredZone() {
        AtomicReference<LocalDate> captured = new AtomicReference<>();
        ReconciliationService service = capturingService(captured);

        // UTC 02:00 对应上海 10:00，前一业务日应为 12 月 4 日
        Clock clock = Clock.fixed(Instant.parse("2026-12-05T02:00:00Z"), ZoneOffset.UTC);
        ReconciliationScheduler scheduler = new ReconciliationScheduler(
                service, clock, "Asia/Shanghai", new ScheduledJobMetrics(new SimpleMeterRegistry()));

        scheduler.runOnce();

        assertEquals(LocalDate.of(2026, 12, 4), captured.get());
    }

    @Test
    @DisplayName("调度执行异常只记日志，不向上抛出")
    void scheduledRunSwallowsException() {
        ReconciliationService service = new ReconciliationService() {
            @Override
            public BatchSummary reconcile(LocalDate bizDate) {
                throw new NoSuchElementException("模拟对账失败");
            }

            @Override
            public BatchDetail queryBatch(String batchId) {
                throw new UnsupportedOperationException();
            }

            @Override
            public BatchDetail queryBatch(String batchId, String merchantId) {
                throw new UnsupportedOperationException();
            }

            @Override
            public ReconTicket resolveTicket(String ticketId, String remark) {
                throw new UnsupportedOperationException();
            }

            @Override
            public BatchResolveResult resolveTickets(List<String> ticketIds, String remark) {
                throw new UnsupportedOperationException();
            }

            @Override
            public ReconTicket resolveTicket(String ticketId, String remark, String operator) {
                throw new UnsupportedOperationException();
            }

            @Override
            public BatchResolveResult resolveTickets(List<String> ticketIds, String remark, String operator) {
                throw new UnsupportedOperationException();
            }

            @Override
            public RerunResult rerunBatch(String batchId, String operator) {
                throw new UnsupportedOperationException();
            }

            @Override
            public List<RerunLog> rerunLogs(LocalDate bizDate, int limit) {
                throw new UnsupportedOperationException();
            }
        };

        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        ReconciliationScheduler scheduler = new ReconciliationScheduler(
                service, Clock.systemUTC(), "Asia/Shanghai", new ScheduledJobMetrics(registry));

        assertDoesNotThrow(scheduler::scheduledRun);
        // 吞掉异常是对的（不能带倒其它任务），但失败必须留下计数（ADR 0208）：
        // 否则日志被轮转后，日终对账连续失败两周在面板上与「没有差异」长得一样
        assertEquals(
                1.0,
                registry.get("yichen.scheduled.failures")
                        .tag("task", "reconciliation")
                        .counter()
                        .count());
    }

    private ReconciliationService capturingService(AtomicReference<LocalDate> captured) {
        return new ReconciliationService() {
            @Override
            public BatchSummary reconcile(LocalDate bizDate) {
                captured.set(bizDate);
                return new BatchSummary("RB-test", bizDate, "fake", "COMPLETED", 0, 0, 0, Instant.now(), Instant.now());
            }

            @Override
            public BatchDetail queryBatch(String batchId) {
                throw new UnsupportedOperationException();
            }

            @Override
            public BatchDetail queryBatch(String batchId, String merchantId) {
                throw new UnsupportedOperationException();
            }

            @Override
            public ReconTicket resolveTicket(String ticketId, String remark) {
                throw new UnsupportedOperationException();
            }

            @Override
            public BatchResolveResult resolveTickets(List<String> ticketIds, String remark) {
                throw new UnsupportedOperationException();
            }

            @Override
            public ReconTicket resolveTicket(String ticketId, String remark, String operator) {
                throw new UnsupportedOperationException();
            }

            @Override
            public BatchResolveResult resolveTickets(List<String> ticketIds, String remark, String operator) {
                throw new UnsupportedOperationException();
            }

            @Override
            public RerunResult rerunBatch(String batchId, String operator) {
                throw new UnsupportedOperationException();
            }

            @Override
            public List<RerunLog> rerunLogs(LocalDate bizDate, int limit) {
                throw new UnsupportedOperationException();
            }
        };
    }
}
