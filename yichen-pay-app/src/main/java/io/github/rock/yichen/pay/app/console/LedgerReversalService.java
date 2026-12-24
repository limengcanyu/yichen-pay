package io.github.rock.yichen.pay.app.console;

import io.github.rock.yichen.pay.core.money.Money;
import io.github.rock.yichen.pay.core.port.LedgerPort;
import io.github.rock.yichen.pay.ledger.PaymentPosting;
import java.time.Clock;
import java.util.NoSuchElementException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * 补账凭证的红冲（ADR 0124）：补错了不用删库，用一张方向相反的凭证把它冲平。
 *
 * <p>第四个边界（ADR 0133）：<b>先锁业务单行再判再写</b>。红冲与渠道回调争的是「这张单账上有没有凭证」，
 * 与补账在同一把锁下排队；否则回调可能在红冲未提交时读到「人工凭证仍生效」而跳过自动记账，
 * 红冲随后提交，账上归零而钱真实到账、这次回调也不会再来。</p>
 *
 * <p>三个业务边界，缺一不可：</p>
 *
 * <ul>
 *   <li><b>只冲人工补的</b>（{@code JE-MANUAL-}）：自动凭证记的是渠道事实，人红冲它等于把
 *       「钱到底动了没有」从账上抹掉。自动凭证错了该走业务路径（退款、重放、状态机）；
 *   <li><b>一张只能冲一次</b>：红冲凭证号由原凭证号确定，第二次会被主键静默吞掉，
 *       所以先查后写、重复直接 409——静默成功比报错危险；
 *   <li><b>不改变缺口口径</b>：红冲后原凭证仍在，补账入口继续拒绝，见 ADR 0124 第 3 条
 *       （「界面喊你补、点了静默成功」比缺口更危险）。
 * </ul>
 */
@Service
public class LedgerReversalService {

    private final LedgerEntryRepository entries;
    private final LedgerTargetLock targetLock;
    private final LedgerPort ledger;
    private final Clock clock;

    public LedgerReversalService(
            LedgerEntryRepository entries, LedgerTargetLock targetLock, LedgerPort ledger, Clock clock) {
        this.entries = entries;
        this.targetLock = targetLock;
        this.ledger = ledger;
        this.clock = clock;
    }

    /**
     * 红冲一张人工补账凭证；原因必填（1–200 字），红冲凭证号 = {@code JE-REVERSAL-<原凭证号>}。
     *
     * <p>整个判断与写入在同一个事务里，并且先拿业务单行锁（ADR 0133）：</p>
     *
     * <ol>
     *   <li>按 {@code subject_no} 锁业务单行——与补账、回调排队；凭证是孤儿（单据已不在）时没有并发
     *       对手，跳过；
     *   <li>锁凭证行：同单凭证已由上面那把锁串行化，这一行防的是<b>孤儿凭证</b>（单据已不在，
     *       锁不到业务单行）上并发点两次——没有它就只剩主键静默吞掉，接口回 200 却没写；
     *   <li>判断与落凭证在锁内完成，提交之前别人读到的仍是「未冲」——所以他们的避让判断不会错。
     * </ol>
     */
    @Transactional
    public ConsoleViews.LedgerReversalView reverse(String entryNo, String reason) {
        String normalizedReason = normalizeReason(reason);
        if (!entryNo.startsWith(PaymentPosting.MANUAL_ENTRY_PREFIX)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "只有人工补账的凭证（" + PaymentPosting.MANUAL_ENTRY_PREFIX + "…）可以被红冲，自动凭证请走业务修正");
        }
        LedgerPort.JournalEntry original =
                entries.find(entryNo).orElseThrow(() -> new NoSuchElementException("凭证不存在: " + entryNo));
        // 顺序固定：业务单行 → 凭证行。先锁单据是让回调的避让判断与这次红冲互斥（ADR 0133）
        if (original.subjectNo() != null) {
            targetLock.lockByOrderNo(original.subjectNo());
        }
        entries.lockEntry(entryNo);
        if (entries.isReversed(entryNo)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "该凭证已红冲，不能重复冲销");
        }

        var occurredAt = clock.instant();
        LedgerPort.JournalEntry reversal = PaymentPosting.reversal(original, occurredAt);
        ledger.post(reversal);

        // 红冲的总额 = 原凭证的借方合计（反转后借贷互换，总额不变）
        Money total = original.lines().stream()
                .filter(line -> line.direction() == LedgerPort.Direction.DEBIT)
                .map(LedgerPort.LedgerLine::amount)
                .reduce(Money::plus)
                .orElse(null);
        return new ConsoleViews.LedgerReversalView(
                reversal.entryNo(),
                original.entryNo(),
                normalizedReason,
                total == null ? 0 : total.minorUnits(),
                total == null ? null : total.currency().getCurrencyCode(),
                occurredAt);
    }

    /**
     * 原因必填：红冲是「我上次写错了」，必须有话说。
     *
     * <p>超长直接 400 而不是截断——撤销理由被截断等于没留。上限与审计 `detail` 列（500 字）留出余量。</p>
     */
    private static String normalizeReason(String reason) {
        String normalized = reason == null ? "" : reason.trim();
        if (normalized.isEmpty()) {
            throw new IllegalArgumentException("红冲必须填写原因");
        }
        if (normalized.length() > 200) {
            throw new IllegalArgumentException("红冲原因不能超过 200 字");
        }
        return normalized;
    }
}
