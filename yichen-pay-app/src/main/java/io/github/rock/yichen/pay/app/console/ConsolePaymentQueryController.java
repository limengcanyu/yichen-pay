package io.github.rock.yichen.pay.app.console;

import io.github.rock.yichen.pay.app.PaymentApplicationService;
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
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 控制台支付与退款查询，以及未支付支付单的关单；都按登录用户所属商户切片。 */
@RestController
@RequestMapping("/api/console")
public class ConsolePaymentQueryController {

    private final ConsoleQueryRepository queryRepository;
    private final PaymentApplicationService payments;
    private final ConsoleAuditRecorder auditRecorder;
    /** 列表日期区间的日界，与按日趋势、日终对账同一时区（ADR 0069）。 */
    private final ZoneId statsZone;

    public ConsolePaymentQueryController(
            ConsoleQueryRepository queryRepository,
            PaymentApplicationService payments,
            ConsoleAuditRecorder auditRecorder,
            @Value("${yichen.reconciliation.zone:Asia/Shanghai}") String reconciliationZone) {
        this.queryRepository = queryRepository;
        this.payments = payments;
        this.auditRecorder = auditRecorder;
        this.statsZone = ZoneId.of(reconciliationZone);
    }

    /**
     * 支付列表；`from` / `to`（含端点）按对账时区收窄，与 `status`、商户订单号可组合（ADR 0069）。
     */
    @GetMapping("/payments")
    public ConsoleViews.PageResponse<ConsoleViews.PaymentRow> listPayments(
            @AuthenticationPrincipal ConsoleUser user,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String merchantOrderNo,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        ConsoleSupport.requireOrderedDays(from, to);
        return queryRepository.listPayments(
                ConsoleSupport.tenantScope(user),
                ConsoleSupport.blankToNull(status),
                ConsoleSupport.blankToNull(merchantOrderNo),
                startOfDay(from),
                startOfDay(to == null ? null : to.plusDays(1)),
                ConsoleSupport.page(page),
                ConsoleSupport.pageSize(size));
    }

    /** 支付详情带该单的退款记录（ADR 0066），字段向后兼容 {@code ConsolePayment}。 */
    @GetMapping("/payments/{id}")
    public ConsoleViews.PaymentDetailView getPayment(
            @AuthenticationPrincipal ConsoleUser user, @PathVariable String id) {
        return queryRepository
                .findPaymentDetail(id, ConsoleSupport.tenantScope(user))
                .orElseThrow(() -> new NoSuchElementException("支付单不存在: " + id));
    }

    /**
     * 关闭未支付的支付单（ADR 0083 / M58-2）。关单不动钱，因此对商户开放；越权与不存在统一 404，
     * 已支付与退款中由用例层抛 {@code PaymentCloseRejectedException} → 409。
     * 幂等重复关单也会各记一条审计：审计记的是「动作发生」，不是「状态变化」。
     */
    @PostMapping("/payments/{id}/close")
    public PaymentApplicationService.PaymentDetail closePayment(
            @PathVariable String id, @AuthenticationPrincipal ConsoleUser user, Authentication authentication) {
        String scope = ConsoleSupport.tenantScope(user);
        PaymentApplicationService.PaymentDetail detail = payments.closePayment(scope, id);
        auditRecorder.record(
                authentication,
                "PAYMENT_CLOSE",
                "PAYMENT_ORDER",
                id,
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

    /** 退款详情（ADR 0065）：商户用户访问其他商户的退款单返回 404，不泄露存在性。 */
    @GetMapping("/refunds/{id}")
    public ConsoleViews.RefundDetailView getRefund(@AuthenticationPrincipal ConsoleUser user, @PathVariable String id) {
        return queryRepository
                .findRefundDetail(id, ConsoleSupport.tenantScope(user))
                .orElseThrow(() -> new NoSuchElementException("退款单不存在: " + id));
    }
}
