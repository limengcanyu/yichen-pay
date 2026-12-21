package io.github.rock.yichen.pay.app.console;

import java.util.NoSuchElementException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 控制台支付与退款查询，按登录用户所属商户切片。 */
@RestController
@RequestMapping("/api/console")
public class ConsolePaymentQueryController {

    private final ConsoleQueryRepository queryRepository;

    public ConsolePaymentQueryController(ConsoleQueryRepository queryRepository) {
        this.queryRepository = queryRepository;
    }

    @GetMapping("/payments")
    public ConsoleViews.PageResponse<ConsoleViews.PaymentRow> listPayments(
            @AuthenticationPrincipal ConsoleUser user,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String merchantOrderNo) {
        return queryRepository.listPayments(
                ConsoleSupport.tenantScope(user),
                ConsoleSupport.blankToNull(status),
                ConsoleSupport.blankToNull(merchantOrderNo),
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

    /** 退款列表；`paymentId` 收窄到某一笔支付的退款（ADR 0067），越权命中也只是空结果。 */
    @GetMapping("/refunds")
    public ConsoleViews.PageResponse<ConsoleViews.RefundRow> listRefunds(
            @AuthenticationPrincipal ConsoleUser user,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String paymentId) {
        return queryRepository.listRefunds(
                ConsoleSupport.tenantScope(user),
                ConsoleSupport.blankToNull(status),
                ConsoleSupport.blankToNull(paymentId),
                ConsoleSupport.page(page),
                ConsoleSupport.pageSize(size));
    }

    /** 退款详情（ADR 0065）：商户用户访问其他商户的退款单返回 404，不泄露存在性。 */
    @GetMapping("/refunds/{id}")
    public ConsoleViews.RefundDetailView getRefund(@AuthenticationPrincipal ConsoleUser user, @PathVariable String id) {
        return queryRepository
                .findRefundDetail(id, ConsoleSupport.tenantScope(user))
                .orElseThrow(() -> new NoSuchElementException("退款单不存在: " + id));
    }
}
