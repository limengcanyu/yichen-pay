package io.github.rock.yichen.pay.app.console;

import io.github.rock.yichen.pay.app.ManualReviewConclusions;
import java.time.Clock;
import java.util.NoSuchElementException;
import java.util.Set;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * 悬置单的人工结案（ADR 0119）：把「人已经核对过渠道」这件事记下来，让告警与总览不再催这张单。
 *
 * <p>它**不碰**单据状态、不碰账本：支付单仍是 {@code PAYING}、退款单仍是 {@code PROCESSING}。
 * 直接改状态属于「解决」而不是「结案」——支付单置失败会释放账单在途名额（ADR 0035 明确禁止盲判失败），
 * 退款单转失败会释放支付单的退款额度，两者都会让账面与渠道脱节。结案只是记号，撤销零成本。</p>
 *
 * <p>能否结案有前置条件：单据当前必须仍停在对应跑道的未完成状态，否则 409——给一张已经成功的单
 * 盖「已核对」没有意义，只会制造噪音。</p>
 */
@Service
public class ManualReviewService {

    /** {@code manual_review.target_type}：支付单（普通支付悬置与扣款未知共用，靠 invoice_id 互斥）。 */
    public static final String TARGET_PAYMENT = "PAYMENT";

    /** {@code manual_review.target_type}：退款单。 */
    public static final String TARGET_REFUND = "REFUND";

    /** 结论枚举，与 V34 的 {@code ck_manual_review_conclusion} 同源，语义见 ADR 0121。 */
    private static final Set<String> CONCLUSIONS = ManualReviewConclusions.ALL;

    private static final int NOTE_MAX = 512;
    private static final String PAYMENT_STALLED = "PAYING";
    private static final String REFUND_STALLED = "PROCESSING";

    private final ManualReviewRepository reviews;
    private final ConsoleQueryRepository query;
    private final Clock clock;

    public ManualReviewService(ManualReviewRepository reviews, ConsoleQueryRepository query, Clock clock) {
        this.reviews = reviews;
        this.query = query;
        this.clock = clock;
    }

    /**
     * 给一张停在 {@code PAYING} 的支付单结案。
     *
     * @param scopeMerchantId 登录商户；{@code null} 表示平台管理员，不限商户
     */
    public ConsoleViews.ManualReviewSummary markPayment(
            String paymentId, String conclusion, String note, String actor, String scopeMerchantId) {
        ConsoleViews.PaymentRow payment = query.findPayment(paymentId, scopeMerchantId)
                .orElseThrow(() -> new NoSuchElementException("支付单不存在: " + paymentId));
        return mark(TARGET_PAYMENT, paymentId, payment.status(), PAYMENT_STALLED, conclusion, note, actor);
    }

    /** 给一张停在 {@code PROCESSING} 的退款单结案；归属沿来源支付单继承。 */
    public ConsoleViews.ManualReviewSummary markRefund(
            String refundId, String conclusion, String note, String actor, String scopeMerchantId) {
        ConsoleViews.RefundDetailView refund = query.findRefundDetail(refundId, scopeMerchantId)
                .orElseThrow(() -> new NoSuchElementException("退款单不存在: " + refundId));
        return mark(TARGET_REFUND, refundId, refund.status(), REFUND_STALLED, conclusion, note, actor);
    }

    /**
     * 撤销一条结案标记：这张单回到未结案计数，告警随之重新生效。
     *
     * <p>撤销保留原行（只写 {@code revoked_at} 三列），所以「核过、又撤销、再核」的完整轨迹留在表里，
     * 审计日志另有两条记录。</p>
     */
    public ConsoleViews.ManualReviewSummary revoke(
            String reviewId, String reason, String actor, String scopeMerchantId) {
        long id = parseId(reviewId);
        ManualReviewRepository.Row row =
                reviews.findById(id).orElseThrow(() -> new NoSuchElementException("结案记录不存在: " + reviewId));
        requireOwned(row, scopeMerchantId);
        if (row.revokedAt() != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "该结案标记已撤销");
        }
        String trimmedReason = reason == null ? "" : reason.trim();
        if (trimmedReason.isEmpty() || trimmedReason.length() > NOTE_MAX) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "撤销原因需 1–512 字");
        }
        reviews.revoke(id, actor, trimmedReason, clock.instant());
        return reviews.findActive(row.targetType(), row.targetId())
                .orElseGet(() -> toSummary(reviews.findById(id).orElseThrow()));
    }

    private ConsoleViews.ManualReviewSummary mark(
            String targetType,
            String targetId,
            String currentStatus,
            String stalledStatus,
            String conclusion,
            String note,
            String actor) {
        if (conclusion == null || !CONCLUSIONS.contains(conclusion)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "结论必须是 " + String.join(" / ", CONCLUSIONS.stream().sorted().toList()));
        }
        String trimmedNote = note == null ? "" : note.trim();
        if (trimmedNote.length() > NOTE_MAX) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "备注最多 512 字");
        }
        if (!stalledStatus.equals(currentStatus)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "单据当前状态为 " + currentStatus + "，不在悬置中，无需结案");
        }
        if (reviews.findActive(targetType, targetId).isPresent()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "该单据已标记过人工结案");
        }
        long id;
        try {
            id = reviews.insert(targetType, targetId, conclusion, trimmedNote, actor, clock.instant());
        } catch (DataIntegrityViolationException ex) {
            // 并发下另一请求刚写进同一条生效标记，唯一索引兜底
            throw new ResponseStatusException(HttpStatus.CONFLICT, "该单据已标记过人工结案");
        }
        return reviews.findActive(targetType, targetId)
                .orElseGet(() -> new ConsoleViews.ManualReviewSummary(
                        String.valueOf(id), targetType, targetId, conclusion, trimmedNote, actor, clock.instant()));
    }

    /** 越权与不存在统一 404（ADR 0038 的同一标准），不泄露单据存在性。 */
    private void requireOwned(ManualReviewRepository.Row row, String scopeMerchantId) {
        if (scopeMerchantId == null) {
            return;
        }
        boolean owned = TARGET_REFUND.equals(row.targetType())
                ? query.findRefundDetail(row.targetId(), scopeMerchantId).isPresent()
                : query.findPayment(row.targetId(), scopeMerchantId).isPresent();
        if (!owned) {
            throw new NoSuchElementException("结案记录不存在: " + row.id());
        }
    }

    private ConsoleViews.ManualReviewSummary toSummary(ManualReviewRepository.Row row) {
        return new ConsoleViews.ManualReviewSummary(
                String.valueOf(row.id()),
                row.targetType(),
                row.targetId(),
                row.conclusion(),
                row.note(),
                row.actor(),
                row.createdAt());
    }

    private long parseId(String reviewId) {
        try {
            return Long.parseLong(reviewId);
        } catch (NumberFormatException ex) {
            throw new NoSuchElementException("结案记录不存在: " + reviewId);
        }
    }
}
