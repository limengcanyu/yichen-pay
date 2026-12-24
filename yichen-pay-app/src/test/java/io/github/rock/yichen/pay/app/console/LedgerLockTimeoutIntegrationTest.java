package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.app.AbstractPostgresIntegrationTest;
import io.github.rock.yichen.pay.app.PaymentApplicationService;
import io.github.rock.yichen.pay.app.lock.LockTimeoutException;
import io.github.rock.yichen.pay.core.money.Money;
import io.github.rock.yichen.pay.core.port.LedgerPort;
import io.github.rock.yichen.pay.core.port.PaymentOrderRepository;
import io.github.rock.yichen.pay.ledger.PaymentPosting;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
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
 * 人工入口的等锁上限（ADR 0134）。
 *
 * <p>PostgreSQL 的 {@code lock_timeout} 默认是 0（无限等）。占着业务单行的可能是另一个管理员、
 * 一个慢的结算事务，或者同一个管理员重复点击——每一个都是一个 HTTP 线程 + 一个数据库连接，
 * 攒起来能把连接池吃光。这里把上限压到 400ms，验证两件事：<b>真的会放弃</b>（在预算内返回而不是挂死），
 * 以及<b>放弃得干净</b>（不留半张凭证）。</p>
 *
 * <p>第三例反过来证明上限没有误伤正常路径：没人占锁时红冲照常落凭证。少了它，上面两例在
 * 「上限设成 1ms 连正常路径也冲不掉」的情况下也会绿。</p>
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "yichen.webhook.enabled=false",
            "yichen.refund.recovery-initial-delay-ms=3600000",
            "yichen.payment.recover.after-hours=24",
            "yichen.payment.recover.window-days=7",
            "yichen.console.ledger.lock-timeout-ms=400"
        })
class LedgerLockTimeoutIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final String CNY = "CNY";
    private static final long AMOUNT = 19_900;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private PaymentOrderRepository paymentOrders;

    @Autowired
    private LedgerPort ledger;

    @Autowired
    private PaymentApplicationService service;

    @Autowired
    private ManualLedgerEntryService manualLedgerEntryService;

    @Autowired
    private LedgerReversalService reversalService;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private Clock clock;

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
    @DisplayName("业务单行被占住时红冲在等待上限内放弃，且不留红冲凭证")
    void reversalGivesUpWhileTargetRowIsLocked() throws Exception {
        String paymentId = createPayment();
        String entryNo = postManualEntry(paymentId);
        // 同一 Spring 上下文里别的用例也可能超时过，只能记基线再比增量（ADR 0136）
        double before = lockTimeouts("console", "unknown");

        CountDownLatch release = new CountDownLatch(1);
        Future<?> holder = holdPaymentRow(paymentId, release);

        long startedAt = System.nanoTime();
        LockTimeoutException timeout =
                assertThrows(LockTimeoutException.class, () -> reversalService.reverse(entryNo, "填错了"));
        long waitedMs = (System.nanoTime() - startedAt) / 1_000_000;

        assertTrue(waitedMs >= 300, "应该真的等过一段（上限 400ms），实际 " + waitedMs + "ms");
        assertTrue(waitedMs < 3_000, "必须在预算内放弃，不能挂死，实际 " + waitedMs + "ms");
        assertEquals(paymentId, timeout.targetNo(), "超时要指向被占住的那张单");
        assertEquals(0, entryCount(PaymentPosting.REVERSAL_ENTRY_PREFIX + entryNo), "超时后不能留下半张红冲凭证");
        // 红冲只知道凭证对应的单号，类型未知：记 console/unknown，不猜成 refund
        assertEquals(before + 1, lockTimeouts("console", "unknown"), "红冲放弃一次应记一次 console/unknown 超时");

        release.countDown();
        holder.get(10, TimeUnit.SECONDS);
    }

    @Test
    @DisplayName("业务单行被占住时补账在等待上限内放弃，且不留人工凭证")
    void manualEntryGivesUpWhileTargetRowIsLocked() throws Exception {
        String paymentId = createPayment();
        String reviewId = insertSettledReview(paymentId);
        double before = lockTimeouts("console", "payment");

        CountDownLatch release = new CountDownLatch(1);
        Future<?> holder = holdPaymentRow(paymentId, release);

        assertThrows(LockTimeoutException.class, () -> manualLedgerEntryService.post(reviewId));

        assertEquals(0, entryCount(PaymentPosting.MANUAL_ENTRY_PREFIX + paymentId), "超时后不能补出凭证");
        assertEquals(before + 1, lockTimeouts("console", "payment"), "补账放弃一次应记一次 console/payment 超时");

        release.countDown();
        holder.get(10, TimeUnit.SECONDS);
    }

    @Test
    @DisplayName("没人占锁时红冲照常落地——上限不误伤正常路径")
    void reversalStillWorksWhenRowIsFree() {
        String paymentId = createPayment();
        String entryNo = postManualEntry(paymentId);
        double before = lockTimeouts("console", "unknown");

        var view = reversalService.reverse(entryNo, "填错了");

        assertEquals(entryNo, view.reversedEntryNo());
        assertEquals(1, entryCount(view.entryNo()));
        // 没超时就不该计数：把这个数算进来，它就没法用来判断趋势
        assertEquals(before, lockTimeouts("console", "unknown"), "正常路径不该产生超时计数");
    }

    // ---- 构造与断言辅助 ----

    /** 在另一个事务里占住业务单行，直到 {@code release} 放开。 */
    private Future<?> holdPaymentRow(String paymentId, CountDownLatch release) throws Exception {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        CountDownLatch locked = new CountDownLatch(1);
        Future<?> holder = pool.submit(() -> tx.executeWithoutResult(status -> {
            paymentOrders.findByIdForUpdate(paymentId).orElseThrow();
            locked.countDown();
            awaitQuietly(release);
        }));
        assertTrue(locked.await(5, TimeUnit.SECONDS), "持锁事务应已拿到行锁");
        return holder;
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    private String postManualEntry(String paymentId) {
        var entry = PaymentPosting.manualSettledPayment(
                paymentId, Money.ofMinor(AMOUNT, Currency.getInstance(CNY)), clock.instant());
        ledger.post(entry);
        return entry.entryNo();
    }

    private String insertSettledReview(String paymentId) {
        return jdbc.sql(
                        """
                        INSERT INTO manual_review (target_type, target_id, conclusion, note, actor, created_at)
                        VALUES ('PAYMENT', :targetId, 'MANUAL_SETTLED', '线下已打款', 'tester', now())
                        RETURNING id
                        """)
                .param("targetId", paymentId)
                .query(Long.class)
                .single()
                .toString();
    }

    private String createPayment() {
        return service.createPayment(new PaymentApplicationService.CreatePaymentCommand(
                null,
                "M-" + UUID.randomUUID(),
                Money.ofMinor(AMOUNT, Currency.getInstance(CNY)),
                "等锁上限",
                "IDEM-" + UUID.randomUUID()));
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
