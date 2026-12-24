package io.github.rock.yichen.pay.app.console;

import io.github.rock.yichen.pay.core.port.PaymentOrderRepository;
import io.github.rock.yichen.pay.core.port.RefundOrderRepository;
import java.util.NoSuchElementException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * 账本动作前锁业务单行（ADR 0127 / 0133）。
 *
 * <p>补账、红冲与渠道回调争的是同一件东西：「这张单现在账上有没有凭证」。三者必须在同一把锁下
 * 读这个判断，否则各自读到「对方还没写」，就会各记一张（ADR 0126 的双记）或者把该补的账白跳过。
 * 回调侧在 {@code findByIdForUpdate} 取锁，这里把另外两个入口对齐到同一行。</p>
 *
 * <p><b>锁顺序固定为「业务单行 → 凭证行」</b>：先锁单据再动凭证，两个事务不会交叉持有。
 * 反过来（先锁凭证再锁单据）与回调路径相反，会凑成死锁。</p>
 */
@Component
public class LedgerTargetLock {

    private final PaymentOrderRepository paymentOrders;
    private final RefundOrderRepository refundOrders;

    public LedgerTargetLock(PaymentOrderRepository paymentOrders, RefundOrderRepository refundOrders) {
        this.paymentOrders = paymentOrders;
        this.refundOrders = refundOrders;
    }

    /** 已知单据类型时直接锁；单据不存在抛 404（调用方据此给出「单号不对」而不是笼统的 409）。 */
    public void lock(String targetType, String targetId) {
        if (ManualReviewService.TARGET_PAYMENT.equals(targetType)) {
            paymentOrders
                    .findByIdForUpdate(targetId)
                    .orElseThrow(() -> new NoSuchElementException("支付单不存在: " + targetId));
        } else if (ManualReviewService.TARGET_REFUND.equals(targetType)) {
            refundOrders
                    .findByIdForUpdate(targetId)
                    .orElseThrow(() -> new NoSuchElementException("退款单不存在: " + targetId));
        } else {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "未知的单据类型: " + targetType);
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
        if (paymentOrders.findByIdForUpdate(orderNo).isPresent()) {
            return true;
        }
        return refundOrders.findByIdForUpdate(orderNo).isPresent();
    }
}
