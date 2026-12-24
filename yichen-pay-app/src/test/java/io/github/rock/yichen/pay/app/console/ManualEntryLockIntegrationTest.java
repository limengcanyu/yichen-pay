package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.app.AbstractPostgresIntegrationTest;
import io.github.rock.yichen.pay.app.PaymentApplicationService;
import io.github.rock.yichen.pay.core.money.Money;
import io.github.rock.yichen.pay.core.port.LedgerPort;
import io.github.rock.yichen.pay.core.port.PaymentOrderRepository;
import io.github.rock.yichen.pay.ledger.PaymentPosting;
import java.time.Clock;
import java.util.Currency;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/**
 * 补账与回调按业务单行串行化（ADR 0127）。
 *
 * <p>ADR 0126 的避让是「先查再写」：两个事务都可能读到「对方还没写」，于是各记一张凭证。这里用真实
 * 并发把那条窗口钉住——一方持锁未提交时，另一方必须阻塞；提交之后，后到者读到的一定是落库的凭证，
 * 于是要么 409 不补账、要么跳过自动记账，账上始终只有一张。</p>
 *
 * <p>两个用例各自覆盖一个加锁方向，且都验「确实阻塞过」：不阻塞就说明锁没生效，后置断言（只有一张凭证）
 * 在幸运时序下也可能通过，那样测试就成了摆设。</p>
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "yichen.webhook.enabled=false",
            "yichen.refund.recovery-initial-delay-ms=3600000",
            "yichen.payment.recover.after-hours=24",
            "yichen.payment.recover.window-days=7"
        })
class ManualEntryLockIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final String CNY = "CNY";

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
    private PlatformTransactionManager transactionManager;

    @Autowired
    private Clock clock;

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
    @DisplayName("补账持锁未提交时回调阻塞；提交后回调跳过自动记账，账上只有人工那张")
    void callbackWaitsForManualEntryLock() throws Exception {
        String paymentId = createPayingPayment(19_900);
        String reviewId = insertSettledReview(paymentId);
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);

        Future<?> manual = pool.submit(() -> tx.executeWithoutResult(status -> {
            paymentOrders.findByIdForUpdate(paymentId).orElseThrow();
            ledger.post(PaymentPosting.manualSettledPayment(
                    paymentId, Money.ofMinor(19_900, Currency.getInstance(CNY)), clock.instant()));
            locked.countDown();
            awaitQuietly(release);
        }));
        assertTrue(locked.await(5, TimeUnit.SECONDS), "补账事务应已持锁");

        Future<?> callback = pool.submit(
                () -> service.handleNotification("fake", "orderNo=" + paymentId + "&status=SUCCEEDED", Map.of()));

        assertBlocked(callback, "回调应等在被补账占住的那一行上");

        release.countDown();
        manual.get(10, TimeUnit.SECONDS);
        callback.get(10, TimeUnit.SECONDS);

        assertEquals(1, entryCount("JE-MANUAL-" + paymentId));
        assertEquals(0, entryCount("JE-PAY-" + paymentId), "锁内看到的已入账，不能再写自动凭证");
        assertEquals("SUCCEEDED", paymentStatus(paymentId), "状态推进不能因为等锁而丢掉");
    }

    @Test
    @DisplayName("回调持锁未提交时补账阻塞；提交后补账 409，账上只有自动那张")
    void manualEntryWaitsForCallbackLock() throws Exception {
        String paymentId = createPayingPayment(19_900);
        String reviewId = insertSettledReview(paymentId);
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);

        Future<?> callback = pool.submit(() -> tx.executeWithoutResult(status -> {
            paymentOrders.findByIdForUpdate(paymentId).orElseThrow();
            ledger.post(PaymentPosting.paymentSucceeded(
                    paymentId, Money.ofMinor(19_900, Currency.getInstance(CNY)), clock.instant()));
            locked.countDown();
            awaitQuietly(release);
        }));
        assertTrue(locked.await(5, TimeUnit.SECONDS), "回调事务应已持锁");

        Future<?> manual = pool.submit(() -> manualLedgerEntryService.post(reviewId));

        assertBlocked(manual, "补账应等在被回调占住的那一行上");

        release.countDown();
        callback.get(10, TimeUnit.SECONDS);
        ExecutionException failure = assertThrows(ExecutionException.class, () -> manual.get(10, TimeUnit.SECONDS));
        ResponseStatusException conflict = (ResponseStatusException) failure.getCause();
        assertEquals(HttpStatus.CONFLICT, conflict.getStatusCode(), "锁内查到已有凭证，补账被拒");

        assertEquals(1, entryCount("JE-PAY-" + paymentId));
        assertEquals(0, entryCount("JE-MANUAL-" + paymentId), "409 之后不能留下半张凭证");
    }

    // ---- 构造与断言辅助 ----

    /** 断言任务在窗口内拿不到结果：不阻塞就等于锁没生效，后置断言会变成幸运时序下的假绿。 */
    private void assertBlocked(Future<?> future, String message) {
        assertThrows(TimeoutException.class, () -> future.get(350, TimeUnit.MILLISECONDS), message);
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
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

    /** 走真实创建让假渠道记住这张单（回调才带得出渠道交易号），再推进成回调可推进的 {@code PAYING}。 */
    private String createPayingPayment(long amountMinor) {
        String id = service.createPayment(new PaymentApplicationService.CreatePaymentCommand(
                null,
                "M-" + UUID.randomUUID(),
                Money.ofMinor(amountMinor, Currency.getInstance(CNY)),
                "补账与回调并发",
                "IDEM-" + UUID.randomUUID()));
        jdbc.sql("UPDATE payment_order SET status = 'PAYING', updated_at = now() WHERE id = :id")
                .param("id", id)
                .update();
        return id;
    }

    private int entryCount(String entryNo) {
        return jdbc.sql("SELECT COUNT(*) FROM journal_entry WHERE entry_no = :no")
                .param("no", entryNo)
                .query(Long.class)
                .single()
                .intValue();
    }

    private String paymentStatus(String paymentId) {
        return jdbc.sql("SELECT status FROM payment_order WHERE id = :id")
                .param("id", paymentId)
                .query(String.class)
                .single();
    }
}
