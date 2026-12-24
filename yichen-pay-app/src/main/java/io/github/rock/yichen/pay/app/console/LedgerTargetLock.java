package io.github.rock.yichen.pay.app.console;

import io.github.rock.yichen.pay.app.lock.LockScope;
import io.github.rock.yichen.pay.app.lock.StatementLockTimeout;
import io.github.rock.yichen.pay.core.port.PaymentOrderRepository;
import io.github.rock.yichen.pay.core.port.RefundOrderRepository;
import java.util.NoSuchElementException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * 账本动作前锁业务单行（ADR 0127 / 0133），并给它加一个等待上限（ADR 0134）。
 *
 * <p>补账、红冲与渠道回调争的是同一件东西：「这张单现在账上有没有凭证」。三者必须在同一把锁下
 * 读这个判断，否则各自读到「对方还没写」，就会各记一张（ADR 0126 的双记）或者把该补的账白跳过。
 * 回调侧在 {@code findByIdForUpdate} 取锁，这里把另外两个入口对齐到同一行。</p>
 *
 * <p><b>锁顺序固定为「业务单行 → 凭证行」</b>：先锁单据再动凭证，两个事务不会交叉持有。
 * 反过来（先锁凭证再锁单据）与回调路径相反，会凑成死锁。</p>
 *
 * <p><b>等待上限只加在人工入口这一侧</b>（{@link #lock} 与 {@link #lockByOrderNo}）：PostgreSQL 的
 * {@code lock_timeout} 默认是 0（无限等），管理员重复点击就会攒出一串排队请求，每个都占着一个
 * HTTP 线程和一个数据库连接——一张单的行锁能升级成整个控制台连不上。回调不走这里，它的等待语义
 * 该由渠道超时决定，不由这里拍。用 {@code SET LOCAL} 而不是 {@code SET}：连接池会复用连接，
 * 会话级参数会泄漏到后面毫不相干的查询上。</p>
 */
@Component
public class LedgerTargetLock {

    private final PaymentOrderRepository paymentOrders;
    private final RefundOrderRepository refundOrders;
    private final StatementLockTimeout lockTimeouts;
    private final long lockTimeoutMs;

    public LedgerTargetLock(
            PaymentOrderRepository paymentOrders,
            RefundOrderRepository refundOrders,
            StatementLockTimeout lockTimeouts,
            @Value("${yichen.console.ledger.lock-timeout-ms:3000}") long lockTimeoutMs) {
        this.paymentOrders = paymentOrders;
        this.refundOrders = refundOrders;
        this.lockTimeouts = lockTimeouts;
        this.lockTimeoutMs = lockTimeoutMs;
    }

    /** 已知单据类型时直接锁；单据不存在抛 404（调用方据此给出「单号不对」而不是笼统的 409）。 */
    public void lock(String targetType, String targetId) {
        LockScope scope;
        if (ManualReviewService.TARGET_PAYMENT.equals(targetType)) {
            scope = LockScope.CONSOLE_PAYMENT;
        } else if (ManualReviewService.TARGET_REFUND.equals(targetType)) {
            scope = LockScope.CONSOLE_REFUND;
        } else {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "未知的单据类型: " + targetType);
        }
        lockTimeouts.apply(lockTimeoutMs);
        try {
            if (scope == LockScope.CONSOLE_PAYMENT) {
                paymentOrders
                        .findByIdForUpdate(targetId)
                        .orElseThrow(() -> new NoSuchElementException("支付单不存在: " + targetId));
            } else {
                refundOrders
                        .findByIdForUpdate(targetId)
                        .orElseThrow(() -> new NoSuchElementException("退款单不存在: " + targetId));
            }
        } catch (DataAccessException ex) {
            throw lockTimeouts.translate(targetId, lockTimeoutMs, scope, ex);
        }
    }

    /**
     * 只知道单号时按「支付单 → 退款单」尝试，返回是否锁到了行。
     *
     * <p>单号格式不是类型来源（ADR 0129 的孤儿扫描也是两边都连）。回到 {@code false} 说明这张单根本
     * 不存在——凭证是孤儿，没有并发对手要争，调用方继续往下走即可，不必报错：孤儿该由巡检暴露，
     * 不该卡住「把这笔错账冲掉」这个动作。</p>
     */
    public boolean lockByOrderNo(String orderNo) {
        lockTimeouts.apply(lockTimeoutMs);
        try {
            if (paymentOrders.findByIdForUpdate(orderNo).isPresent()) {
                return true;
            }
            return refundOrders.findByIdForUpdate(orderNo).isPresent();
        } catch (DataAccessException ex) {
            // 类型未知（按「支付单 → 退款单」试过来的），不猜，记 unknown（ADR 0136）
            throw lockTimeouts.translate(orderNo, lockTimeoutMs, LockScope.CONSOLE_UNKNOWN, ex);
        }
    }
}
