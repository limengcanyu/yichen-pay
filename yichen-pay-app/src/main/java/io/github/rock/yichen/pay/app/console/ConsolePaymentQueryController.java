package io.github.rock.yichen.pay.app.console;

import io.github.rock.yichen.pay.app.PaymentApplicationService;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.NoSuchElementException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 控制台支付与退款查询，以及未支付支付单的关单；都按登录用户所属商户切片。 */
@RestController
@RequestMapping("/api/console")
public class ConsolePaymentQueryController {

    private final ConsoleQueryRepository queryRepository;
    private final PaymentApplicationService payments;
    private final ManualReviewService manualReviews;
    private final ConsoleAuditRecorder auditRecorder;
    /** 列表日期区间的日界，与按日趋势、日终对账同一时区（ADR 0069）。 */
    private final ZoneId statsZone;
    /** 悬置判定阈值，与自动回查任务共用同一配置（ADR 0113）：两边口径必须一致。 */
    private final long stalledAfterHours;

    private final long stalledWindowDays;

    public ConsolePaymentQueryController(
            ConsoleQueryRepository queryRepository,
            PaymentApplicationService payments,
            ManualReviewService manualReviews,
            ConsoleAuditRecorder auditRecorder,
            @Value("${yichen.reconciliation.zone:Asia/Shanghai}") String reconciliationZone,
            @Value("${yichen.payment.recover.after-hours:24}") long stalledAfterHours,
            @Value("${yichen.payment.recover.window-days:7}") long stalledWindowDays) {
        this.queryRepository = queryRepository;
        this.payments = payments;
        this.manualReviews = manualReviews;
        this.auditRecorder = auditRecorder;
        this.statsZone = ZoneId.of(reconciliationZone);
        this.stalledAfterHours = Math.max(0, stalledAfterHours);
        this.stalledWindowDays = Math.max(1, stalledWindowDays);
    }

    /**
     * 支付列表；`from` / `to`（含端点）按对账时区收窄，与 `status`、商户订单号可组合（ADR 0069）。
     * `stalled=true` 只看悬置单——普通支付、渠道已受理、安静超过回查阈值（ADR 0113）。
     */
    @GetMapping("/payments")
    public ConsoleViews.PageResponse<ConsoleViews.PaymentRow> listPayments(
            @AuthenticationPrincipal ConsoleUser user,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String merchantOrderNo,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) Boolean stalled) {
        ConsoleSupport.requireOrderedDays(from, to);
        return queryRepository.listPayments(
                ConsoleSupport.tenantScope(user),
                ConsoleSupport.blankToNull(status),
                ConsoleSupport.blankToNull(merchantOrderNo),
                startOfDay(from),
                startOfDay(to == null ? null : to.plusDays(1)),
                Boolean.TRUE.equals(stalled) ? stalledBefore() : null,
                ConsoleSupport.page(page),
                ConsoleSupport.pageSize(size));
    }

    /**
     * 悬置支付单摘要（ADR 0113）：窗口内等自动任务，超窗口只能人工核对。阈值与任务共用配置。
     */
    @GetMapping("/payments/stalled/summary")
    public ConsoleViews.StalledPaymentSummary stalledSummary(@AuthenticationPrincipal ConsoleUser user) {
        Instant now = Instant.now();
        return queryRepository.countStalled(
                ConsoleSupport.tenantScope(user),
                now.minusSeconds(stalledAfterHours * 3600),
                now.minus(Duration.ofDays(stalledWindowDays)),
                stalledAfterHours,
                stalledWindowDays);
    }

    /**
     * 手动回查一张悬置支付单（ADR 0113）：只读查渠道，不动钱、不发起新扣款。
     * 对商户开放（与关单同档，ADR 0083），越权与不存在统一 404；单已不在 {@code PAYING} 时返回 {@code SKIPPED}。
     */
    @PostMapping("/payments/{orderNo}/recover")
    public ConsoleViews.PaymentRecoverResult recoverPayment(
            @PathVariable("orderNo") String orderNo,
            @AuthenticationPrincipal ConsoleUser user,
            Authentication authentication) {
        String scope = ConsoleSupport.tenantScope(user);
        queryRepository.findPayment(orderNo, scope).orElseThrow(() -> new NoSuchElementException("支付单不存在: " + orderNo));
        PaymentApplicationService.SettlementOutcome outcome = payments.recoverUnknownCharge(orderNo);
        String status = payments.queryPayment(orderNo).status();
        auditRecorder.record(
                authentication,
                AuditAction.PAYMENT_RECOVER,
                "PAYMENT_ORDER",
                orderNo,
                scope,
                "控制台手动回查，结果=" + outcome + "，状态=" + status);
        return new ConsoleViews.PaymentRecoverResult(orderNo, outcome.name(), status);
    }

    /** 悬置阈值时间点：安静到这一刻之前才算悬置。 */
    private Instant stalledBefore() {
        return Instant.now().minusSeconds(stalledAfterHours * 3600);
    }

    /** 支付详情带该单的退款记录（ADR 0066），字段向后兼容 {@code ConsolePayment}。 */
    @GetMapping("/payments/{orderNo}")
    public ConsoleViews.PaymentDetailView getPayment(
            @AuthenticationPrincipal ConsoleUser user, @PathVariable("orderNo") String orderNo) {
        return queryRepository
                .findPaymentDetail(orderNo, ConsoleSupport.tenantScope(user))
                .orElseThrow(() -> new NoSuchElementException("支付单不存在: " + orderNo));
    }

    /**
     * 关闭未支付的支付单（ADR 0083 / M58-2）。关单不动钱，因此对商户开放；越权与不存在统一 404，
     * 已支付与退款中由用例层抛 {@code PaymentCloseRejectedException} → 409。
     * 幂等重复关单也会各记一条审计：审计记的是「动作发生」，不是「状态变化」。
     */
    @PostMapping("/payments/{orderNo}/close")
    public PaymentApplicationService.PaymentDetail closePayment(
            @PathVariable("orderNo") String orderNo,
            @AuthenticationPrincipal ConsoleUser user,
            Authentication authentication) {
        String scope = ConsoleSupport.tenantScope(user);
        PaymentApplicationService.PaymentDetail detail = payments.closePayment(scope, orderNo);
        auditRecorder.record(
                authentication,
                AuditAction.PAYMENT_CLOSE,
                "PAYMENT_ORDER",
                orderNo,
                scope,
                "控制台关单，结果状态=" + detail.status() + "，渠道=" + detail.provider());
        return detail;
    }

    /**
     * 退款列表；`paymentId` 收窄到某一笔支付的退款（ADR 0067），`from` / `to` 按退款自身的创建日
     * 收窄（ADR 0069），越权命中也只是空结果。
     */
    @GetMapping("/refunds")
    public ConsoleViews.PageResponse<ConsoleViews.RefundRow> listRefunds(
            @AuthenticationPrincipal ConsoleUser user,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String paymentId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        ConsoleSupport.requireOrderedDays(from, to);
        return queryRepository.listRefunds(
                ConsoleSupport.tenantScope(user),
                ConsoleSupport.blankToNull(status),
                ConsoleSupport.blankToNull(paymentId),
                startOfDay(from),
                startOfDay(to == null ? null : to.plusDays(1)),
                ConsoleSupport.page(page),
                ConsoleSupport.pageSize(size));
    }

    /** 业务日零点；{@code null} 保持 {@code null}（表示该端不设边界）。 */
    private Instant startOfDay(LocalDate day) {
        return day == null ? null : day.atStartOfDay(statsZone).toInstant();
    }

    /**
     * 给一张停在 {@code PAYING} 的支付单标记人工结案（ADR 0119）。
     *
     * <p>不动单据状态、不动账本，只是记下「人已经核对过渠道」。标记之后这张单从悬置的未结案口径里退出，
     * 告警与总览不再催；撤销后自动回来。商户自助，越权 404。</p>
     */
    @PostMapping("/payments/{orderNo}/manual-review")
    public ConsoleViews.ManualReviewSummary markPaymentReviewed(
            @PathVariable("orderNo") String orderNo,
            @RequestBody ConsoleViews.MarkManualReviewRequest request,
            @AuthenticationPrincipal ConsoleUser user,
            Authentication authentication) {
        String scope = ConsoleSupport.tenantScope(user);
        ConsoleViews.ManualReviewSummary marked = manualReviews.markPayment(
                orderNo, request.conclusion(), request.note(), authentication.getName(), scope);
        auditRecorder.record(
                authentication,
                AuditAction.MANUAL_REVIEW_MARK,
                "PAYMENT_ORDER",
                orderNo,
                scope,
                "控制台标记人工结案，结论=" + marked.conclusion() + "，备注=" + marked.note());
        return marked;
    }

    /** 给一张停在 {@code PROCESSING} 的退款单标记人工结案（ADR 0119），语义同上。 */
    @PostMapping("/refunds/{refundNo}/manual-review")
    public ConsoleViews.ManualReviewSummary markRefundReviewed(
            @PathVariable("refundNo") String refundNo,
            @RequestBody ConsoleViews.MarkManualReviewRequest request,
            @AuthenticationPrincipal ConsoleUser user,
            Authentication authentication) {
        String scope = ConsoleSupport.tenantScope(user);
        ConsoleViews.ManualReviewSummary marked = manualReviews.markRefund(
                refundNo, request.conclusion(), request.note(), authentication.getName(), scope);
        auditRecorder.record(
                authentication,
                AuditAction.MANUAL_REVIEW_MARK,
                "REFUND_ORDER",
                refundNo,
                scope,
                "控制台标记人工结案，结论=" + marked.conclusion() + "，备注=" + marked.note());
        return marked;
    }

    /**
     * 手动重放一张卡在 {@code PROCESSING} 的退款单（ADR 0117）。
     * <p>
     * 与补偿任务同一组参数、同一幂等键，渠道按退款单号幂等，不会重复退款；不要求「已超处理超时」。
     * 它会真实发起渠道退款调用（结果未知时那张单本来就该退），因此是写操作，但仍对商户开放：
     * 后台补偿任务本来每分钟就在做同一件事，人工只是提前触发。
     */
    @PostMapping("/refunds/{refundNo}/replay")
    public ConsoleViews.RefundReplayResult replayRefund(
            @PathVariable("refundNo") String refundNo,
            @AuthenticationPrincipal ConsoleUser user,
            Authentication authentication) {
        String scope = ConsoleSupport.tenantScope(user);
        queryRepository
                .findRefundDetail(refundNo, scope)
                .orElseThrow(() -> new NoSuchElementException("退款单不存在: " + refundNo));
        PaymentApplicationService.RefundReplayOutcome outcome = payments.replayRefund(refundNo, scope);
        String status = queryRepository
                .findRefundDetail(refundNo, scope)
                .map(ConsoleViews.RefundDetailView::status)
                .orElseThrow(() -> new NoSuchElementException("退款单不存在: " + refundNo));
        auditRecorder.record(
                authentication,
                AuditAction.REFUND_REPLAY,
                "REFUND_ORDER",
                refundNo,
                scope,
                "控制台手动重放退款，结果=" + outcome + "，状态=" + status);
        return new ConsoleViews.RefundReplayResult(refundNo, outcome.name(), status);
    }

    /** 退款详情（ADR 0065）：商户用户访问其他商户的退款单返回 404，不泄露存在性。 */
    @GetMapping("/refunds/{refundNo}")
    public ConsoleViews.RefundDetailView getRefund(
            @AuthenticationPrincipal ConsoleUser user, @PathVariable("refundNo") String refundNo) {
        return queryRepository
                .findRefundDetail(refundNo, ConsoleSupport.tenantScope(user))
                .orElseThrow(() -> new NoSuchElementException("退款单不存在: " + refundNo));
    }
}
