package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.app.AbstractPostgresIntegrationTest;
import io.github.rock.yichen.pay.app.PaymentApplicationService;
import io.github.rock.yichen.pay.core.money.Money;
import io.github.rock.yichen.pay.core.port.PaymentOrderRepository;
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
 * 红冲与渠道回调按业务单行串行化（ADR 0133，补上 ADR 0127 留的那条限制）。
 *
 * <p>漏记窗口长这样：人工补账已落库、回调还没到；管理员红冲这笔补账，红冲事务尚未提交；回调此时进来，
 * 锁内读到「人工凭证仍生效」→ 跳过自动记账；红冲随后提交，账上净额归零，而钱确实到了——这次回调也
 * 不会再来第二次。红冲参与同一把业务单行锁之后，回调只能在红冲提交之后读，读到「已红冲」就正常写
 * {@code JE-PAY-}。</p>
 *
 * <p>另一个窗口在同一张凭证上：两个管理员同时点红冲，两边都读到「未冲」，一张写成功、另一张被主键
 * {@code ON CONFLICT DO NOTHING} 静默吞掉，接口却回 200。凭证行锁把「是否已冲过」的判断关进锁内。</p>
 *
 * <p>三个用例都验「确实阻塞过」：不阻塞就说明锁没生效，后置断言在幸运时序下也可能通过。</p>
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "yichen.webhook.enabled=false",
            "yichen.refund.recovery-initial-delay-ms=3600000",
            "yichen.payment.recover.after-hours=24",
            "yichen.payment.recover.window-days=7"
        })
class LedgerReversalLockIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final String CNY = "CNY";

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private PaymentOrderRepository paymentOrders;

    @Autowired
    private PaymentApplicationService service;

    @Autowired
    private ManualLedgerEntryService manualLedgerEntryService;

    @Autowired
    private LedgerReversalService reversals;

    @Autowired
    private PlatformTransactionManager transactionManager;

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
    @DisplayName("回调持锁未提交时红冲阻塞；提交后红冲落地")
    void reversalWaitsForCallbackLock() throws Exception {
        String paymentId = createPayingPayment(19_900);
        String entryNo = postManualEntry(paymentId);
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);

        Future<?> callback = pool.submit(() -> tx.executeWithoutResult(status -> {
            paymentOrders.findByIdForUpdate(paymentId).orElseThrow();
            locked.countDown();
            awaitQuietly(release);
        }));
        assertTrue(locked.await(5, TimeUnit.SECONDS), "回调事务应已持锁");

        Future<?> reversal = pool.submit(() -> reversals.reverse(entryNo, "补错了"));

        assertBlocked(reversal, "红冲应等在被回调占住的那一行上");

        release.countDown();
        callback.get(10, TimeUnit.SECONDS);
        reversal.get(10, TimeUnit.SECONDS);

        assertEquals(1, entryCount("JE-REVERSAL-" + entryNo), "等锁之后红冲正常落地");
    }

    @Test
    @DisplayName("红冲持锁未提交时回调阻塞；提交后回调补写自动凭证，不再白跳过")
    void callbackPostsAutoEntryAfterReversalCommitted() throws Exception {
        String paymentId = createPayingPayment(19_900);
        String entryNo = postManualEntry(paymentId);
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);

        Future<?> reversal = pool.submit(() -> tx.executeWithoutResult(status -> {
            reversals.reverse(entryNo, "线下其实没收到钱");
            locked.countDown();
            awaitQuietly(release);
        }));
        assertTrue(locked.await(5, TimeUnit.SECONDS), "红冲事务应已持锁");

        Future<?> callback = pool.submit(
                () -> service.handleNotification("fake", "orderNo=" + paymentId + "&status=SUCCEEDED", Map.of()));

        assertBlocked(callback, "回调应等在被红冲占住的那一行上");

        release.countDown();
        reversal.get(10, TimeUnit.SECONDS);
        callback.get(10, TimeUnit.SECONDS);

        assertEquals(1, entryCount("JE-MANUAL-" + paymentId), "红冲不删原凭证");
        assertEquals(1, entryCount("JE-REVERSAL-" + entryNo), "红冲凭证");
        assertEquals(1, entryCount("JE-PAY-" + paymentId), "人工凭证已被冲掉，自动记账该写就得写");
        assertEquals("SUCCEEDED", paymentStatus(paymentId));
    }

    @Test
    @DisplayName("两个管理员同时红冲同一张：只有一个成功，另一个 409，不再静默无效")
    void concurrentReversalOnlyOneWins() throws Exception {
        String paymentId = createPayingPayment(19_900);
        String entryNo = postManualEntry(paymentId);
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);

        Future<?> first = pool.submit(() -> tx.executeWithoutResult(status -> {
            reversals.reverse(entryNo, "第一次");
            locked.countDown();
            awaitQuietly(release);
        }));
        assertTrue(locked.await(5, TimeUnit.SECONDS), "第一个红冲应已持锁");

        Future<?> second = pool.submit(() -> reversals.reverse(entryNo, "第二次"));

        assertBlocked(second, "第二个红冲应等在凭证行上");

        release.countDown();
        first.get(10, TimeUnit.SECONDS);
        ExecutionException failure = assertThrows(ExecutionException.class, () -> second.get(10, TimeUnit.SECONDS));
        ResponseStatusException conflict = (ResponseStatusException) failure.getCause();
        assertEquals(HttpStatus.CONFLICT, conflict.getStatusCode(), "锁内读到已冲，第二次必须报冲突");

        assertEquals(1, entryCount("JE-REVERSAL-" + entryNo), "账上只能有一张冲红");
    }

    @Test
    @DisplayName("孤儿凭证没有业务单可锁：凭证行锁让并发红冲只有一次成功")
    void concurrentReversalOfOrphanEntryOnlyOneWins() throws Exception {
        String orderNo = "PO-GHOST-" + UUID.randomUUID();
        String entryNo = "JE-MANUAL-" + orderNo;
        insertOrphanManualEntry(entryNo, orderNo, 19_900);
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);

        Future<?> first = pool.submit(() -> tx.executeWithoutResult(status -> {
            reversals.reverse(entryNo, "第一次");
            locked.countDown();
            awaitQuietly(release);
        }));
        assertTrue(locked.await(5, TimeUnit.SECONDS), "第一个红冲应已持锁");

        Future<?> second = pool.submit(() -> reversals.reverse(entryNo, "第二次"));

        assertBlocked(second, "单据不在，锁不到业务单行；挡住第二个的只能是凭证行锁");

        release.countDown();
        first.get(10, TimeUnit.SECONDS);
        ExecutionException failure = assertThrows(ExecutionException.class, () -> second.get(10, TimeUnit.SECONDS));
        ResponseStatusException conflict = (ResponseStatusException) failure.getCause();
        assertEquals(HttpStatus.CONFLICT, conflict.getStatusCode(), "第二次必须报冲突，不能被主键静默吞掉");

        assertEquals(1, entryCount("JE-REVERSAL-" + entryNo));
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

    /** 直接写一张指向不存在单据的人工凭证：孤儿场景造不出业务单行，只能这样构造。 */
    private void insertOrphanManualEntry(String entryNo, String subjectNo, long amountMinor) {
        jdbc.sql(
                        """
                        INSERT INTO journal_entry (entry_no, subject_no, occurred_at, created_at)
                        VALUES (:entryNo, :subjectNo, now(), now())
                        """)
                .param("entryNo", entryNo)
                .param("subjectNo", subjectNo)
                .update();
        jdbc.sql(
                        """
                        INSERT INTO journal_line (entry_no, account_code, direction, amount_minor, currency)
                        VALUES (:entryNo, '1101', 'DEBIT', :amount, 'CNY'),
                               (:entryNo, '2201', 'CREDIT', :amount, 'CNY')
                        """)
                .param("entryNo", entryNo)
                .param("amount", amountMinor)
                .update();
    }

    /** 走真实补账用例写一张 {@code JE-MANUAL-<支付单号>}，返回凭证号。 */
    private String postManualEntry(String paymentId) {
        String reviewId = jdbc.sql(
                        """
                        INSERT INTO manual_review (target_type, target_id, conclusion, note, actor, created_at)
                        VALUES ('PAYMENT', :targetId, 'MANUAL_SETTLED', '线下已打款', 'tester', now())
                        RETURNING id
                        """)
                .param("targetId", paymentId)
                .query(Long.class)
                .single()
                .toString();
        return manualLedgerEntryService.post(reviewId).entryNo();
    }

    /** 走真实创建让假渠道记住这张单（回调才带得出渠道交易号），再推进成回调可推进的 {@code PAYING}。 */
    private String createPayingPayment(long amountMinor) {
        String id = service.createPayment(new PaymentApplicationService.CreatePaymentCommand(
                null,
                "M-" + UUID.randomUUID(),
                Money.ofMinor(amountMinor, Currency.getInstance(CNY)),
                "红冲与回调并发",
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
