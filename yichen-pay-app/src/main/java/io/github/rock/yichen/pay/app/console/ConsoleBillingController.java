package io.github.rock.yichen.pay.app.console;

import io.github.rock.yichen.pay.app.PaymentApplicationService;
import io.github.rock.yichen.pay.app.billing.ChargeAttemptRetryService;
import io.github.rock.yichen.pay.app.billing.PaymentMethodApplicationService;
import io.github.rock.yichen.pay.app.billing.PaymentMethodApplicationService.BindCommand;
import io.github.rock.yichen.pay.app.billing.PaymentMethodApplicationService.PaymentMethodDetail;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.ChangePlanCommand;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.InvoiceDetail;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.IssueInvoiceCommand;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.SubscriptionDetail;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.VoidInvoiceCommand;
import io.github.rock.yichen.pay.app.support.QueryRanges;
import io.github.rock.yichen.pay.core.billing.InvoiceKind;
import java.util.NoSuchElementException;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * 控制台订阅与账单：只读列表、扣款尝试与手动重扣，以及取消订阅、结束试用与手动出账。
 * <p>
 * 查询按登录用户所属商户切片；手动重扣会真实发起渠道扣款，仍只允许平台管理员（ADR 0038）。
 * 取消、结束试用与出账不扣款，登录即可、商户自助，越权按不存在返回 404（ADR 0041）。
 */
@RestController
@RequestMapping("/api/console")
public class ConsoleBillingController {

    private final ConsoleQueryRepository queryRepository;
    private final ChargeAttemptRetryService retryService;
    private final SubscriptionApplicationService subscriptions;
    private final PaymentMethodApplicationService paymentMethods;
    private final PaymentApplicationService payments;
    private final ConsoleAuditRecorder auditRecorder;

    public ConsoleBillingController(
            ConsoleQueryRepository queryRepository,
            ChargeAttemptRetryService retryService,
            SubscriptionApplicationService subscriptions,
            PaymentMethodApplicationService paymentMethods,
            PaymentApplicationService payments,
            ConsoleAuditRecorder auditRecorder) {
        this.queryRepository = queryRepository;
        this.retryService = retryService;
        this.subscriptions = subscriptions;
        this.paymentMethods = paymentMethods;
        this.payments = payments;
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

    /**
     * 扣款停滞概览：按待收账单去重后按原因分桶（ADR 0062）。只读、不写审计；商户用户强制本商户。
     * 路径字面量优先于列表与重扣，安全配置需把这条精确路径补进 {@code authenticated()} 组。
     */
    @GetMapping("/billing/charge-attempts/summary")
    public ConsoleViews.ChargeStallSummaryView chargeAttemptSummary(@AuthenticationPrincipal ConsoleUser user) {
        return queryRepository.summarizeChargeStalls(ConsoleSupport.tenantScope(user));
    }

    /**
     * 账本一致性巡检（ADR 0063）：最近 N 条成功支付与退款，凭证缺失、借贷不平或金额不符的清单。
     *
     * <p>只读、不写审计、不提供补账动作；{@code limit} 分别作用于两条链，默认 200、上限 1000。
     * 巡检含全平台金额，安全配置刻意只给平台管理员，不进 {@code authenticated()} 组。
     */
    @GetMapping("/billing/ledger-integrity")
    public ConsoleViews.LedgerIntegrityView ledgerIntegrity(@RequestParam(defaultValue = "200") int limit) {
        return queryRepository.ledgerIntegrity(null, QueryRanges.requireRange("limit", limit, 1, 1000));
    }

    /**
     * 全账试算平衡（ADR 0090）：全表聚合，与逐笔巡检的窗口无关。
     *
     * <p>只读、不写审计；{@code limit} 只限制不平凭证明细条数（默认 200、上限 1000），
     * 不改变聚合结果。含全平台金额，同巡检一样只给平台管理员。
     */
    @GetMapping("/billing/ledger-trial-balance")
    public ConsoleViews.LedgerTrialBalanceView ledgerTrialBalance(@RequestParam(defaultValue = "200") int limit) {
        return queryRepository.ledgerTrialBalance(QueryRanges.requireRange("limit", limit, 1, 1000));
    }

    /**
     * 商户待结算净额（ADR 0091）：账本没有商户维度，商户由凭证号反查业务单。
     *
     * <p>只读、不写审计；{@code limit} 限制返回的商户行数（按净额绝对值倒序），默认 200、上限 1000。
     * 跨商户金额，同巡检与试算平衡一样只给平台管理员。
     */
    @GetMapping("/billing/merchant-balances")
    public ConsoleViews.MerchantBalanceView merchantBalances(@RequestParam(defaultValue = "200") int limit) {
        return queryRepository.merchantBalances(QueryRanges.requireRange("limit", limit, 1, 1000));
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
            @RequestParam(required = false) String merchantId,
            @RequestParam(required = false) InvoiceKind kind) {
        String scope = ConsoleSupport.tenantScope(user);
        return queryRepository.listInvoices(
                ConsoleSupport.blankToNull(status),
                ConsoleSupport.blankToNull(subscriptionId),
                scope != null ? scope : ConsoleSupport.blankToNull(merchantId),
                kind == null ? null : kind.name(),
                ConsoleSupport.page(page),
                ConsoleSupport.pageSize(size));
    }

    /** 订阅详情：本体 + 当前支付方式 + 账单统计 + 最近账单与扣款尝试；越权与不存在统一 404（ADR 0045）。 */
    @GetMapping("/billing/subscriptions/{subscriptionId}")
    public ConsoleViews.SubscriptionDetailView getSubscription(
            @PathVariable("subscriptionId") String subscriptionId, @AuthenticationPrincipal ConsoleUser user) {
        return queryRepository
                .findSubscriptionDetail(subscriptionId, ConsoleSupport.tenantScope(user))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "订阅不存在"));
    }

    /**
     * 账单金额概览：命中筛选的全部账单总计，再按状态与类型分桶（ADR 0056）。
     * 只读、不写审计；商户用户强制本商户。路径字面量优先于 {@code /billing/invoices/{invoiceId}}。
     */
    @GetMapping("/billing/invoices/summary")
    public ConsoleViews.InvoiceSummaryView invoiceSummary(
            @AuthenticationPrincipal ConsoleUser user,
            @RequestParam(required = false) String subscriptionId,
            @RequestParam(required = false) String merchantId,
            @RequestParam(required = false) InvoiceKind kind) {
        String scope = ConsoleSupport.tenantScope(user);
        return queryRepository.invoiceSummary(
                ConsoleSupport.blankToNull(subscriptionId),
                scope != null ? scope : ConsoleSupport.blankToNull(merchantId),
                kind == null ? null : kind.name());
    }

    /** 账单详情：本体 + 来源订阅摘要 + 该账单全部扣款尝试；越权与不存在统一 404（ADR 0045）。 */
    @GetMapping("/billing/invoices/{invoiceId}")
    public ConsoleViews.InvoiceDetailView getInvoice(
            @PathVariable("invoiceId") String invoiceId, @AuthenticationPrincipal ConsoleUser user) {
        return queryRepository
                .findInvoiceDetail(invoiceId, ConsoleSupport.tenantScope(user))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "账单不存在"));
    }

    /**
     * 取消订阅：{@code ACTIVE} 只登记到期取消，{@code TRIALING} / {@code PAST_DUE} 立即取消。
     * 商户用户只能取消本商户订阅，越权按不存在返回 404。
     */
    @PostMapping("/billing/subscriptions/{subscriptionId}/cancel")
    public SubscriptionDetail cancelSubscription(
            @PathVariable("subscriptionId") String subscriptionId,
            @AuthenticationPrincipal ConsoleUser user,
            Authentication authentication) {
        String scope = ConsoleSupport.tenantScope(user);
        subscriptions.cancelSubscription(subscriptionId, scope);
        SubscriptionDetail detail = subscriptions.querySubscription(subscriptionId, scope);
        auditRecorder.record(
                authentication,
                AuditAction.SUBSCRIPTION_CANCEL,
                "SUBSCRIPTION",
                subscriptionId,
                scope,
                "控制台取消订阅，结果状态=" + detail.status() + "，到期取消=" + detail.cancelAtPeriodEnd());
        return detail;
    }

    /** 结束试用进入正常计费；重复激活对非试用订阅是非法迁移，返回 400。 */
    @PostMapping("/billing/subscriptions/{subscriptionId}/activate")
    public SubscriptionDetail activateSubscription(
            @PathVariable("subscriptionId") String subscriptionId,
            @AuthenticationPrincipal ConsoleUser user,
            Authentication authentication) {
        String scope = ConsoleSupport.tenantScope(user);
        subscriptions.activateSubscription(subscriptionId, scope);
        SubscriptionDetail detail = subscriptions.querySubscription(subscriptionId, scope);
        auditRecorder.record(
                authentication, AuditAction.SUBSCRIPTION_ACTIVATE, "SUBSCRIPTION", subscriptionId, scope, "控制台结束试用");
        return detail;
    }

    /**
     * 暂停订阅：只允许 {@code ACTIVE}，账期冻结、不再出账，已出账单照常收款（ADR 0057）。
     * 商户用户只能暂停本商户订阅，越权按不存在返回 404。
     */
    @PostMapping("/billing/subscriptions/{subscriptionId}/pause")
    public SubscriptionDetail pauseSubscription(
            @PathVariable("subscriptionId") String subscriptionId,
            @AuthenticationPrincipal ConsoleUser user,
            Authentication authentication) {
        String scope = ConsoleSupport.tenantScope(user);
        subscriptions.pauseSubscription(subscriptionId, scope);
        SubscriptionDetail detail = subscriptions.querySubscription(subscriptionId, scope);
        auditRecorder.record(
                authentication,
                AuditAction.SUBSCRIPTION_PAUSE,
                "SUBSCRIPTION",
                subscriptionId,
                scope,
                "控制台暂停订阅，结果状态=" + detail.status());
        return detail;
    }

    /** 恢复订阅：按暂停时长顺延账期，只允许 {@code PAUSED}（ADR 0057）。 */
    @PostMapping("/billing/subscriptions/{subscriptionId}/resume")
    public SubscriptionDetail resumeSubscription(
            @PathVariable("subscriptionId") String subscriptionId,
            @AuthenticationPrincipal ConsoleUser user,
            Authentication authentication) {
        String scope = ConsoleSupport.tenantScope(user);
        subscriptions.resumeSubscription(subscriptionId, scope);
        SubscriptionDetail detail = subscriptions.querySubscription(subscriptionId, scope);
        auditRecorder.record(
                authentication,
                AuditAction.SUBSCRIPTION_RESUME,
                "SUBSCRIPTION",
                subscriptionId,
                scope,
                "控制台恢复订阅，结果状态=" + detail.status() + "，账期=" + detail.periodStart() + "~" + detail.periodEnd());
        return detail;
    }

    /** 按订阅当前账期手动出账；同账期重复调用返回既有账单，不产生第二张。 */
    @PostMapping("/billing/subscriptions/{subscriptionId}/invoices")
    public InvoiceDetail issueInvoice(
            @PathVariable("subscriptionId") String subscriptionId,
            @AuthenticationPrincipal ConsoleUser user,
            Authentication authentication) {
        String scope = ConsoleSupport.tenantScope(user);
        String invoiceId = subscriptions.issueInvoice(subscriptionId, new IssueInvoiceCommand(null), scope);
        InvoiceDetail detail = subscriptions.queryInvoice(invoiceId, scope);
        auditRecorder.record(
                authentication,
                AuditAction.INVOICE_ISSUE,
                "INVOICE",
                invoiceId,
                scope,
                "控制台手动出账，订阅=" + subscriptionId + "，账单状态=" + detail.status());
        return detail;
    }

    /**
     * 换卡：绑定新支付方式并在同一事务内吊销旧的，返回脱敏详情（ADR 0048）。
     * 只绑定不解绑，商户用户只能给本商户订阅换卡，越权按不存在返回 404。
     */
    @PostMapping("/billing/subscriptions/{subscriptionId}/payment-method")
    public PaymentMethodDetail bindPaymentMethod(
            @PathVariable("subscriptionId") String subscriptionId,
            @RequestBody ConsoleViews.BindPaymentMethodRequest request,
            @AuthenticationPrincipal ConsoleUser user,
            Authentication authentication) {
        String scope = ConsoleSupport.tenantScope(user);
        String id = paymentMethods.bind(
                subscriptionId,
                new BindCommand(
                        request.provider(),
                        request.token(),
                        request.brand(),
                        request.last4(),
                        request.expMonth(),
                        request.expYear()),
                scope);
        PaymentMethodDetail detail = paymentMethods.detail(id, scope);
        auditRecorder.record(
                authentication,
                AuditAction.PAYMENT_METHOD_BIND,
                "SUBSCRIPTION",
                subscriptionId,
                scope,
                "控制台换卡，渠道=" + detail.provider() + "，卡=" + detail.brand() + " **** " + detail.last4() + "，"
                        + detail.expMonth() + "/" + detail.expYear());
        return detail;
    }

    /** 撤销待生效的换套餐登记：没有登记时 409，不产生账单与退款（ADR 0053）。 */
    @DeleteMapping("/billing/subscriptions/{subscriptionId}/plan-change")
    public SubscriptionDetail cancelPendingPlanChange(
            @PathVariable("subscriptionId") String subscriptionId,
            @AuthenticationPrincipal ConsoleUser user,
            Authentication authentication) {
        String scope = ConsoleSupport.tenantScope(user);
        SubscriptionDetail detail = subscriptions.cancelPendingPlanChange(subscriptionId, scope);
        auditRecorder.record(
                authentication,
                AuditAction.SUBSCRIPTION_PLAN_CHANGE_CANCEL,
                "SUBSCRIPTION",
                subscriptionId,
                scope,
                "控制台撤销待生效换套餐，套餐=" + detail.planCode() + "，金额=" + detail.amountMinor());
        return detail;
    }

    /** 换套餐报价：升级返回立即生效与补差金额，降级返回下一账期生效（ADR 0052）。 */
    @GetMapping("/billing/subscriptions/{subscriptionId}/plan-quote")
    public SubscriptionApplicationService.PlanChangeQuote quotePlanChange(
            @PathVariable("subscriptionId") String subscriptionId,
            @RequestParam String planId,
            @AuthenticationPrincipal ConsoleUser user) {
        return subscriptions.quotePlanChange(subscriptionId, planId, ConsoleSupport.tenantScope(user));
    }

    /**
     * 换套餐：试用期立即生效；正常计费中升级立即生效并补差，降级登记到下一账期（ADR 0051 / 0052）。
     * 商户用户只能换本商户的套餐，越权与不存在统一 404。
     */
    @PostMapping("/billing/subscriptions/{subscriptionId}/plan")
    public SubscriptionDetail changePlan(
            @PathVariable("subscriptionId") String subscriptionId,
            @RequestBody ConsoleViews.ChangePlanRequest request,
            @AuthenticationPrincipal ConsoleUser user,
            Authentication authentication) {
        String scope = ConsoleSupport.tenantScope(user);
        SubscriptionDetail detail =
                subscriptions.changePlan(subscriptionId, new ChangePlanCommand(request.planId()), scope);
        auditRecorder.record(
                authentication,
                AuditAction.SUBSCRIPTION_PLAN_CHANGE,
                "SUBSCRIPTION",
                subscriptionId,
                scope,
                "控制台换套餐，目标=" + detail.planCode() + "，金额=" + detail.amountMinor() + "，待生效="
                        + (detail.pendingPlanCode() == null
                                ? "无（已生效）"
                                : detail.pendingPlanCode() + " @" + detail.pendingEffectiveAt()));
        return detail;
    }

    /** 作废账单：需填原因，存在在途支付单时拒绝；已支付与已作废不可再作废（ADR 0042）。 */
    @PostMapping("/billing/invoices/{invoiceId}/void")
    public InvoiceDetail voidInvoice(
            @PathVariable("invoiceId") String invoiceId,
            @RequestBody ConsoleViews.VoidInvoiceRequest request,
            @AuthenticationPrincipal ConsoleUser user,
            Authentication authentication) {
        String scope = ConsoleSupport.tenantScope(user);
        subscriptions.voidInvoice(invoiceId, new VoidInvoiceCommand(request.reason()), scope);
        InvoiceDetail detail = subscriptions.queryInvoice(invoiceId, scope);
        auditRecorder.record(
                authentication,
                AuditAction.INVOICE_VOID,
                "INVOICE",
                invoiceId,
                scope,
                "控制台账单作废，原因=" + detail.voidReason());
        return detail;
    }

    /**
     * 手动回查一张结果未知的扣款单（ADR 0116）：只读查渠道，查到才回写，绝不发起扣款。
     *
     * <p>与「重扣」权限不同是刻意的：这里不动钱，商户自助（越权按 404）；重扣会真实扣款，只给平台管理员。</p>
     */
    @PostMapping("/billing/charge-attempts/{paymentOrderId}/recover")
    public ConsoleViews.ChargeRecoverResult recoverChargeAttempt(
            @PathVariable("paymentOrderId") String paymentOrderId,
            @AuthenticationPrincipal ConsoleUser user,
            Authentication authentication) {
        String scope = ConsoleSupport.tenantScope(user);
        // 存在性与归属一次查完：投影走 JOIN invoice，普通支付单天然落在集合外，
        // 与越权同一出口（404），不额外泄露「这张支付单存在、只是不是扣款单」（ADR 0116 决策 2）
        queryRepository
                .findChargeAttempt(paymentOrderId, scope)
                .orElseThrow(() -> new NoSuchElementException("扣款单不存在: " + paymentOrderId));
        PaymentApplicationService.SettlementOutcome outcome = payments.recoverUnknownCharge(paymentOrderId);
        String status = payments.queryPayment(paymentOrderId).status();
        auditRecorder.record(
                authentication,
                AuditAction.CHARGE_RECOVER,
                "PAYMENT_ORDER",
                paymentOrderId,
                scope,
                "控制台手动回查扣款结果，结果=" + outcome + "，状态=" + status);
        return new ConsoleViews.ChargeRecoverResult(paymentOrderId, outcome.name(), status);
    }

    /** 对失败的扣款尝试立即重扣一次，返回新支付单号与状态。 */
    @PostMapping("/billing/charge-attempts/{paymentOrderId}/retry")
    public ConsoleViews.ChargeRetryResponse retryChargeAttempt(
            @PathVariable("paymentOrderId") String paymentOrderId, Authentication authentication) {
        ChargeAttemptRetryService.RetryResult result = retryService.retry(paymentOrderId);
        auditRecorder.record(
                authentication,
                AuditAction.CHARGE_RETRY,
                "PAYMENT_ORDER",
                paymentOrderId,
                null,
                "手动重扣，新支付单=" + result.paymentOrderId() + "，状态=" + result.status());
        return new ConsoleViews.ChargeRetryResponse(result.paymentOrderId(), result.status());
    }
}
