package io.github.rock.yichen.pay.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.app.lock.LockTimeoutException;
import io.github.rock.yichen.pay.core.money.Money;
import io.github.rock.yichen.pay.core.port.RefundOrderRepository;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Currency;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 退款卡单重放的等锁上限（ADR 0135）。
 *
 * <p>退款结果回写要先锁退款单行（与退款补账互斥，ADR 0127）。在此之前它是无限等的：一张被别人占着的
 * 退款单能把 {@code RefundRecoverScheduler} 那一轮整个挂住——本地定时器没有渠道那样的超时，
 * 挂住就是挂住，下一轮也不会开始。</p>
 *
 * <p>这里把上限压到 400ms，验三件事：<b>真的会放弃</b>、<b>不中断整批</b>（同批另一张照常收敛）、
 * <b>手动重放把冲突交给调用方</b>（人看到 409 再点，而不是页面一直转圈）。</p>
 */
@SpringBootTest(
        properties = {
            "yichen.webhook.enabled=false",
            "yichen.refund.recovery-initial-delay-ms=3600000",
            "yichen.refund.lock-timeout-ms=400",
            "yichen.payment.recover.after-hours=24",
            "yichen.payment.recover.window-days=7"
        })
class RefundReplayLockTimeoutIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final Currency CNY = Currency.getInstance("CNY");

    @Autowired
    private PaymentApplicationService service;

    @Autowired
    private PaymentApplicationServiceImpl serviceImpl;

    @Autowired
    private RefundOrderRepository refundOrders;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private MeterRegistry meterRegistry;

    private ExecutorService pool;

    @BeforeEach
    void setUpPool() {
        pool = Executors.newFixedThreadPool(2);
    }

    @AfterEach
    void shutDownPool() {
        pool.shutdownNow();
    }

    @Test
    @DisplayName("退款单被占住时补偿任务在预算内放弃，退款单仍是 PROCESSING、不留凭证")
    void recoveryGivesUpWhileRefundRowIsLocked() throws Exception {
        String paymentId = createPayingPayment();
        String refundId = insertStuckRefund(paymentId);
        // 同一 Spring 上下文里别的用例也可能超时过，只比增量（ADR 0136）
        double before = lockTimeouts("recovery", "refund");

        CountDownLatch release = new CountDownLatch(1);
        Future<?> holder = holdRefundRow(refundId, release);

        long startedAt = System.nanoTime();
        int recovered = serviceImpl.recoverStaleRefunds();
        long waitedMs = (System.nanoTime() - startedAt) / 1_000_000;

        assertEquals(0, recovered, "被占住的单这一轮不该算收敛");
        assertTrue(waitedMs >= 300, "应该真的等过一段（上限 400ms），实际 " + waitedMs + "ms");
        assertTrue(waitedMs < 5_000, "必须在预算内放弃，不能挂死，实际 " + waitedMs + "ms");
        assertEquals("PROCESSING", refundStatus(refundId), "放弃后状态不能半改");
        assertEquals(0, entryCount("JE-REFUND-" + refundId), "放弃后不能留下凭证");
        // recovery 侧的超时最需要盯：每轮都撞上限说明这一行长期被占，卡单永远不会收敛
        assertEquals(before + 1, lockTimeouts("recovery", "refund"), "补偿任务跳过一张应记一次 recovery/refund 超时");

        release.countDown();
        holder.get(10, TimeUnit.SECONDS);
    }

    @Test
    @DisplayName("同一批里一张被占、另一张照常收敛——单张占住不拖垮整批")
    void oneLockedRefundDoesNotBlockTheRest() throws Exception {
        String blockedPayment = createPayingPayment();
        String blockedRefund = insertStuckRefund(blockedPayment);
        String freePayment = createPayingPayment();
        String freeRefund = insertStuckRefund(freePayment);
        double before = lockTimeouts("recovery", "refund");

        CountDownLatch release = new CountDownLatch(1);
        Future<?> holder = holdRefundRow(blockedRefund, release);

        int recovered = serviceImpl.recoverStaleRefunds();

        assertEquals(1, recovered, "只有没被占住的那张该收敛");
        assertEquals("PROCESSING", refundStatus(blockedRefund));
        assertEquals("SUCCEEDED", refundStatus(freeRefund), "整批不能因为一张排队失败就停下");
        assertEquals(1, entryCount("JE-REFUND-" + freeRefund));
        // 计数只该记被占住的那一张，收敛的那张不产生超时
        assertEquals(before + 1, lockTimeouts("recovery", "refund"), "同一批只该记一次超时");

        release.countDown();
        holder.get(10, TimeUnit.SECONDS);
    }

    @Test
    @DisplayName("手动重放遇到被占住的退款单：抛冲突给调用方，而不是无限等")
    void manualReplaySurfacesTheConflict() throws Exception {
        String paymentId = createPayingPayment();
        String refundId = insertStuckRefund(paymentId);
        double before = lockTimeouts("console", "refund");

        CountDownLatch release = new CountDownLatch(1);
        Future<?> holder = holdRefundRow(refundId, release);

        LockTimeoutException timeout =
                assertThrows(LockTimeoutException.class, () -> service.replayRefund(refundId, null));
        assertEquals(refundId, timeout.targetNo());
        assertEquals("PROCESSING", refundStatus(refundId));
        // 同一个 doCompleteRefund，靠 zone 区分是补偿在等还是人在等（ADR 0136）
        assertEquals(before + 1, lockTimeouts("console", "refund"), "手动重放放弃应记 console/refund 而不是 recovery");

        release.countDown();
        holder.get(10, TimeUnit.SECONDS);
    }

    // ---- 构造与断言辅助 ----

    /** 在另一个事务里占住退款单行，直到 {@code release} 放开。 */
    private Future<?> holdRefundRow(String refundId, CountDownLatch release) throws Exception {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        CountDownLatch locked = new CountDownLatch(1);
        Future<?> holder = pool.submit(() -> tx.executeWithoutResult(status -> {
            refundOrders.findByIdForUpdate(refundId).orElseThrow();
            locked.countDown();
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        }));
        assertTrue(locked.await(5, TimeUnit.SECONDS), "持锁事务应已拿到退款单行锁");
        return holder;
    }

    private String createPayingPayment() {
        String id = service.createPayment(new PaymentApplicationService.CreatePaymentCommand(
                null, "M-" + UUID.randomUUID(), Money.ofMinor(10_000, CNY), "退款重放等锁", "IDEM-" + UUID.randomUUID()));
        jdbc.sql("UPDATE payment_order SET status = 'REFUNDING', updated_at = :stale WHERE id = :id")
                .param("stale", java.sql.Timestamp.from(Instant.now().minus(10, ChronoUnit.MINUTES)))
                .param("id", id)
                .update();
        return id;
    }

    /** 直接落一条超时的 PROCESSING 退款单：模拟阶段一提交后、阶段二之前进程崩溃。 */
    private String insertStuckRefund(String paymentId) {
        String refundId = "RF-" + UUID.randomUUID().toString().replace("-", "");
        java.sql.Timestamp stale = java.sql.Timestamp.from(Instant.now().minus(10, ChronoUnit.MINUTES));
        jdbc.sql(
                        """
                        INSERT INTO refund_order (
                            id, payment_order_id, idempotency_key, amount_minor, currency,
                            status, channel_refund_no, failure_reason, created_at, updated_at)
                        VALUES (
                            :id, :paymentOrderId, :idempotencyKey, :amountMinor, 'CNY',
                            'PROCESSING', NULL, NULL, :stale, :stale)
                        """)
                .param("id", refundId)
                .param("paymentOrderId", paymentId)
                .param("idempotencyKey", "RIDEM-" + UUID.randomUUID())
                .param("amountMinor", 10_000L)
                .param("stale", stale)
                .update();
        return refundId;
    }

    private String refundStatus(String refundId) {
        return jdbc.sql("SELECT status FROM refund_order WHERE id = :id")
                .param("id", refundId)
                .query(String.class)
                .single();
    }

    /** 某个 zone/target 组合的累计超时次数；计数器还没被注册过时按 0 算。 */
    private double lockTimeouts(String zone, String target) {
        var counter = meterRegistry
                .find("yichen.lock.timeouts")
                .tag("zone", zone)
                .tag("target", target)
                .counter();
        return counter == null ? 0 : counter.count();
    }

    private int entryCount(String entryNo) {
        return Math.toIntExact(jdbc.sql("SELECT COUNT(*) FROM journal_entry WHERE entry_no = :no")
                .param("no", entryNo)
                .query(Long.class)
                .single());
    }
}
