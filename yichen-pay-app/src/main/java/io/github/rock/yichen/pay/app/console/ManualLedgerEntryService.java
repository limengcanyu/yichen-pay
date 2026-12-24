package io.github.rock.yichen.pay.app.console;

import io.github.rock.yichen.pay.app.ManualReviewConclusions;
import io.github.rock.yichen.pay.core.money.Money;
import io.github.rock.yichen.pay.core.port.LedgerPort;
import io.github.rock.yichen.pay.core.port.PaymentOrderRepository;
import io.github.rock.yichen.pay.core.port.RefundOrderRepository;
import io.github.rock.yichen.pay.ledger.PaymentPosting;
import java.time.Clock;
import java.util.Currency;
import java.util.NoSuchElementException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * 线下已结的补账凭证（ADR 0123）：把「人说了结」这句话在账上兑现。
 *
 * <p>M80 让「线下已了结但账上没有这笔」看得见，这里给出口。约束刻意收紧到不能再紧：</p>
 *
 * <ul>
 *   <li><b>只给 {@code MANUAL_SETTLED}</b>：唯一声称资金已在系统外动过的结论；
 *   <li><b>金额、科目、方向都照抄单据</b>，人只能决定「补不补」，不能决定「补多少」——
 *       表单一旦能填金额就等于把账本交给输入框；
 *   <li><b>只补没有生效凭证的</b>：渠道后来回调成功会写 {@code JE-PAY-}，那时再补就是重复记账；
 *   <li><b>凭证号独立前缀 {@code JE-MANUAL-<单号>[#n]}</b>：事后能一眼分开人补的和自动写的。
 * </ul>
 *
 * <p>补错了走红冲（ADR 0124）；红冲之后允许重新补一张，序号自动 +1（ADR 0128）。
 * 这不是「删掉重来」：账上会留下「补 → 冲 → 再补」三张凭证，链条完整可追。</p>
 */
@Service
public class ManualLedgerEntryService {

    private static final String PAYMENT = ManualReviewService.TARGET_PAYMENT;
    private static final String REFUND = ManualReviewService.TARGET_REFUND;

    private final ManualReviewRepository reviews;
    private final ConsoleQueryRepository query;
    private final PaymentOrderRepository paymentOrders;
    private final RefundOrderRepository refundOrders;
    private final LedgerPort ledger;
    private final Clock clock;

    public ManualLedgerEntryService(
            ManualReviewRepository reviews,
            ConsoleQueryRepository query,
            PaymentOrderRepository paymentOrders,
            RefundOrderRepository refundOrders,
            LedgerPort ledger,
            Clock clock) {
        this.reviews = reviews;
        this.query = query;
        this.paymentOrders = paymentOrders;
        this.refundOrders = refundOrders;
        this.ledger = ledger;
        this.clock = clock;
    }

    /**
     * 给一条生效的 {@code MANUAL_SETTLED} 结案补一张凭证。
     *
     * <p>前置条件任一不满足就 409，且把「为什么不行」说清楚——运营看到的是「渠道已回调成功、
     * 账上已有凭证」，而不是一句笼统的冲突。</p>
     */
    @Transactional
    public ConsoleViews.ManualLedgerEntryView post(String reviewId) {
        ManualReviewRepository.Row row = reviews.findById(parseId(reviewId))
                .orElseThrow(() -> new NoSuchElementException("结案记录不存在: " + reviewId));
        if (row.revokedAt() != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "该结案已撤销，不能补账");
        }
        if (!ManualReviewConclusions.MANUAL_SETTLED.equals(row.conclusion())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "只有「线下已结」的结案才需要补账，当前结论为 " + row.conclusion());
        }

        String targetType = row.targetType();
        String targetId = row.targetId();
        // 先锁业务单行、再判「账上有没有凭证」（ADR 0127）：判断必须落在锁内，否则两个事务仍会
        // 同时读到「没有凭证」各记一张。锁随本事务提交释放，正好覆盖「判断 → 写凭证」
        lockTarget(targetType, targetId);
        if (reviews.hasAutoEntry(targetId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "该单据账上已有渠道凭证，不再重复记账");
        }
        // 人工链要判「有没有生效的」而不是「有没有凭证」：全部红冲之后允许重新补一张（ADR 0128）
        if (reviews.hasLiveManualEntry(targetId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "该单据账上已有生效的补账凭证，先红冲才能重新补");
        }
        long amountMinor;
        String currency;
        String merchantId;
        if (PAYMENT.equals(targetType)) {
            ConsoleViews.PaymentRow payment = query.findPayment(targetId, null)
                    .orElseThrow(() -> new NoSuchElementException("支付单不存在: " + targetId));
            amountMinor = payment.amountMinor();
            currency = payment.currency();
            merchantId = payment.merchantId();
        } else if (REFUND.equals(targetType)) {
            ConsoleViews.RefundDetailView refund = query.findRefundDetail(targetId, null)
                    .orElseThrow(() -> new NoSuchElementException("退款单不存在: " + targetId));
            amountMinor = refund.amountMinor();
            currency = refund.currency();
            merchantId = refund.merchantId();
        } else {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "未知的单据类型: " + targetType);
        }
        if (amountMinor <= 0) {
            // Money 不接受 0 / 负数，放在这里给一句人能看懂的话，而不是让它抛构造异常变 500
            throw new ResponseStatusException(HttpStatus.CONFLICT, "单据金额为 0，没有可补的账");
        }

        Money amount = Money.ofMinor(amountMinor, Currency.getInstance(currency));
        var occurredAt = clock.instant();
        int sequence = nextSequence(targetId);
        LedgerPort.JournalEntry entry = PAYMENT.equals(targetType)
                ? PaymentPosting.manualSettledPayment(targetId, amount, occurredAt, sequence)
                : PaymentPosting.manualSettledRefund(targetId, amount, occurredAt, sequence);
        ledger.post(entry);
        if (!ledger.exists(entry.entryNo())) {
            // ledger.post 是 ON CONFLICT DO NOTHING：撞号会「静默不写却成功」，那是账本里最坏的结果
            throw new ResponseStatusException(HttpStatus.CONFLICT, "补账凭证号已被占用，请重试: " + entry.entryNo());
        }
        return new ConsoleViews.ManualLedgerEntryView(
                entry.entryNo(), targetType, targetId, amountMinor, currency, merchantId, occurredAt);
    }

    /**
     * 下一次补账的序号：家族内最大序号 +1（ADR 0128）。
     *
     * <p>必须在 {@link #lockTarget} 之后调用——序号靠「锁内读到的家族」唯一确定，没有锁就有两个
     * 事务读到同一个 max 而撞号。第一张是 {@code JE-MANUAL-<单号>}（序号 1），重新补账从 {@code #2} 起。</p>
     */
    private int nextSequence(String targetId) {
        return ledger.findEntryNosBySubject(targetId).stream()
                        .mapToInt(PaymentPosting::manualEntrySequence)
                        .max()
                        .orElse(0)
                + 1;
    }

    /** 锁定目标单据行：与渠道回调争的是同一行，谁先拿到锁谁先落凭证（ADR 0127）。 */
    private void lockTarget(String targetType, String targetId) {
        if (PAYMENT.equals(targetType)) {
            paymentOrders
                    .findByIdForUpdate(targetId)
                    .orElseThrow(() -> new NoSuchElementException("支付单不存在: " + targetId));
        } else if (REFUND.equals(targetType)) {
            refundOrders
                    .findByIdForUpdate(targetId)
                    .orElseThrow(() -> new NoSuchElementException("退款单不存在: " + targetId));
        } else {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "未知的单据类型: " + targetType);
        }
    }

    private long parseId(String reviewId) {
        try {
            return Long.parseLong(reviewId);
        } catch (NumberFormatException ex) {
            throw new NoSuchElementException("结案记录不存在: " + reviewId);
        }
    }
}
