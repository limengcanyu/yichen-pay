package io.github.rock.yichen.pay.app.console;

import io.github.rock.yichen.pay.app.billing.ChargeAttemptRetryService;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 控制台订阅扣款：查看扣款尝试与手动重扣。
 * <p>
 * 扣款尝试按登录用户所属商户切片，商户用户只读；手动重扣会真实发起渠道扣款，仍只允许平台管理员
 * （权限在安全配置中声明，见 ADR 0038）。
 */
@RestController
@RequestMapping("/api/console")
public class ConsoleBillingController {

    private final ConsoleQueryRepository queryRepository;
    private final ChargeAttemptRetryService retryService;
    private final ConsoleAuditRecorder auditRecorder;

    public ConsoleBillingController(
            ConsoleQueryRepository queryRepository,
            ChargeAttemptRetryService retryService,
            ConsoleAuditRecorder auditRecorder) {
        this.queryRepository = queryRepository;
        this.retryService = retryService;
        this.auditRecorder = auditRecorder;
    }

    /** 扣款尝试分页查询，可按状态与账单过滤。 */
    @GetMapping("/billing/charge-attempts")
    public ConsoleViews.PageResponse<ConsoleViews.ChargeAttemptRow> listChargeAttempts(
            @AuthenticationPrincipal ConsoleUser user,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String invoiceId) {
        return queryRepository.listChargeAttempts(
                ConsoleSupport.blankToNull(status),
                ConsoleSupport.blankToNull(invoiceId),
                ConsoleSupport.tenantScope(user),
                ConsoleSupport.page(page),
                ConsoleSupport.pageSize(size));
    }

    /** 订阅分页列表：商户用户只看本商户，管理员可传 merchantId 收窄。 */
    @GetMapping("/billing/subscriptions")
    public ConsoleViews.PageResponse<ConsoleViews.SubscriptionRow> listSubscriptions(
            @AuthenticationPrincipal ConsoleUser user,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String customerId,
            @RequestParam(required = false) String merchantId) {
        String scope = ConsoleSupport.tenantScope(user);
        return queryRepository.listSubscriptions(
                ConsoleSupport.blankToNull(status),
                ConsoleSupport.blankToNull(customerId),
                scope != null ? scope : ConsoleSupport.blankToNull(merchantId),
                ConsoleSupport.page(page),
                ConsoleSupport.pageSize(size));
    }

    /** 账单分页列表：商户与客户沿订阅继承，商户用户只看本商户。 */
    @GetMapping("/billing/invoices")
    public ConsoleViews.PageResponse<ConsoleViews.InvoiceRow> listInvoices(
            @AuthenticationPrincipal ConsoleUser user,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String subscriptionId,
            @RequestParam(required = false) String merchantId) {
        String scope = ConsoleSupport.tenantScope(user);
        return queryRepository.listInvoices(
                ConsoleSupport.blankToNull(status),
                ConsoleSupport.blankToNull(subscriptionId),
                scope != null ? scope : ConsoleSupport.blankToNull(merchantId),
                ConsoleSupport.page(page),
                ConsoleSupport.pageSize(size));
    }

    /** 对失败的扣款尝试立即重扣一次，返回新支付单号与状态。 */
    @PostMapping("/billing/charge-attempts/{paymentOrderId}/retry")
    public ConsoleViews.ChargeRetryResponse retryChargeAttempt(
            @PathVariable String paymentOrderId, Authentication authentication) {
        ChargeAttemptRetryService.RetryResult result = retryService.retry(paymentOrderId);
        auditRecorder.record(
                authentication,
                "CHARGE_RETRY",
                "PAYMENT_ORDER",
                paymentOrderId,
                null,
                "手动重扣，新支付单=" + result.paymentOrderId() + "，状态=" + result.status());
        return new ConsoleViews.ChargeRetryResponse(result.paymentOrderId(), result.status());
    }
}
