package io.github.rock.yichen.pay.app.api;

import io.github.rock.yichen.pay.app.billing.PlanApplicationService;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.InvoiceDetail;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.SubscriptionDetail;
import io.github.rock.yichen.pay.app.security.ApiKeyFilter;
import io.github.rock.yichen.pay.app.support.QueryRanges;
import io.github.rock.yichen.pay.core.billing.InvoiceKind;
import java.time.Instant;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/subscriptions")
public class SubscriptionController {

    private final SubscriptionApplicationService service;
    private final PlanApplicationService plans;

    public SubscriptionController(SubscriptionApplicationService service, PlanApplicationService plans) {
        this.service = service;
        this.plans = plans;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public IdResponse create(
            @RequestBody CreateSubscriptionRequest request,
            @RequestAttribute(name = ApiKeyFilter.MERCHANT_KEY_ATTRIBUTE, required = false) Boolean merchantKey,
            @RequestAttribute(name = ApiKeyFilter.MERCHANT_ATTRIBUTE, required = false) String merchantId) {
        String id = service.createSubscription(new SubscriptionApplicationService.CreateSubscriptionCommand(
                request.customerId(),
                request.planCode(),
                request.amountMinor(),
                request.currency(),
                request.periodStart(),
                request.periodEnd(),
                request.trialEnd(),
                ApiMerchantScope.of(merchantKey, merchantId)));
        return new IdResponse(id);
    }

    /** 按套餐创建订阅：账期与金额由套餐推导，调用方只给客户与套餐（ADR 0043）。 */
    @PostMapping("/from-plan")
    @ResponseStatus(HttpStatus.CREATED)
    public IdResponse createFromPlan(
            @RequestBody CreateFromPlanRequest request,
            @RequestAttribute(name = ApiKeyFilter.MERCHANT_KEY_ATTRIBUTE, required = false) Boolean merchantKey,
            @RequestAttribute(name = ApiKeyFilter.MERCHANT_ATTRIBUTE, required = false) String merchantId) {
        // 归属与范围同源：商户密钥落本商户，平台密钥从范围拿不到商户时由服务层回落默认商户
        String scope = ApiMerchantScope.of(merchantKey, merchantId);
        String id = plans.createSubscriptionFromPlan(
                new PlanApplicationService.CreateSubscriptionFromPlanCommand(
                        request.customerId(), request.planCode(), request.startAt()),
                scope,
                scope);
        return new IdResponse(id);
    }

    @GetMapping("/{subscriptionId}")
    public SubscriptionDetail get(
            @PathVariable("subscriptionId") String subscriptionId,
            @RequestAttribute(name = ApiKeyFilter.MERCHANT_KEY_ATTRIBUTE, required = false) Boolean merchantKey,
            @RequestAttribute(name = ApiKeyFilter.MERCHANT_ATTRIBUTE, required = false) String merchantId) {
        return service.querySubscription(subscriptionId, ApiMerchantScope.of(merchantKey, merchantId));
    }

    @GetMapping
    public List<SubscriptionDetail> list(
            @RequestParam String customerId,
            @RequestParam(defaultValue = "50") int limit,
            @RequestAttribute(name = ApiKeyFilter.MERCHANT_KEY_ATTRIBUTE, required = false) Boolean merchantKey,
            @RequestAttribute(name = ApiKeyFilter.MERCHANT_ATTRIBUTE, required = false) String merchantId) {
        return service.listSubscriptions(
                customerId,
                QueryRanges.requireRange("limit", limit, 1, 200),
                ApiMerchantScope.of(merchantKey, merchantId));
    }

    @PostMapping("/{subscriptionId}/activate")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void activate(
            @PathVariable("subscriptionId") String subscriptionId,
            @RequestAttribute(name = ApiKeyFilter.MERCHANT_KEY_ATTRIBUTE, required = false) Boolean merchantKey,
            @RequestAttribute(name = ApiKeyFilter.MERCHANT_ATTRIBUTE, required = false) String merchantId) {
        service.activateSubscription(subscriptionId, ApiMerchantScope.of(merchantKey, merchantId));
    }

    @PostMapping("/{subscriptionId}/cancel")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cancel(
            @PathVariable("subscriptionId") String subscriptionId,
            @RequestAttribute(name = ApiKeyFilter.MERCHANT_KEY_ATTRIBUTE, required = false) Boolean merchantKey,
            @RequestAttribute(name = ApiKeyFilter.MERCHANT_ATTRIBUTE, required = false) String merchantId) {
        service.cancelSubscription(subscriptionId, ApiMerchantScope.of(merchantKey, merchantId));
    }

    @PostMapping("/{subscriptionId}/invoices")
    @ResponseStatus(HttpStatus.CREATED)
    public IdResponse issueInvoice(
            @PathVariable("subscriptionId") String subscriptionId,
            @RequestBody(required = false) IssueInvoiceRequest request,
            @RequestAttribute(name = ApiKeyFilter.MERCHANT_KEY_ATTRIBUTE, required = false) Boolean merchantKey,
            @RequestAttribute(name = ApiKeyFilter.MERCHANT_ATTRIBUTE, required = false) String merchantId) {
        String invoiceId = service.issueInvoice(
                subscriptionId,
                new SubscriptionApplicationService.IssueInvoiceCommand(request == null ? null : request.dueAt()),
                ApiMerchantScope.of(merchantKey, merchantId));
        return new IdResponse(invoiceId);
    }

    /** 换套餐：试用期内立即生效，正常计费中登记到下一账期生效（ADR 0051）。 */
    @PostMapping("/{subscriptionId}/plan")
    public SubscriptionDetail changePlan(
            @PathVariable("subscriptionId") String subscriptionId,
            @RequestBody ChangePlanRequest request,
            @RequestAttribute(name = ApiKeyFilter.MERCHANT_KEY_ATTRIBUTE, required = false) Boolean merchantKey,
            @RequestAttribute(name = ApiKeyFilter.MERCHANT_ATTRIBUTE, required = false) String merchantId) {
        return service.changePlan(
                subscriptionId,
                new SubscriptionApplicationService.ChangePlanCommand(request.planId()),
                ApiMerchantScope.of(merchantKey, merchantId));
    }

    /** 换套餐报价：升级立即生效并给出补差金额，降级回下一账期生效（ADR 0052）。 */
    /** 撤销待生效的换套餐登记：没有登记时 409，不产生账单与退款（ADR 0053）。 */
    @DeleteMapping("/{subscriptionId}/plan-change")
    public SubscriptionApplicationService.SubscriptionDetail cancelPendingPlanChange(
            @PathVariable("subscriptionId") String subscriptionId,
            @RequestAttribute(name = ApiKeyFilter.MERCHANT_KEY_ATTRIBUTE, required = false) Boolean merchantKey,
            @RequestAttribute(name = ApiKeyFilter.MERCHANT_ATTRIBUTE, required = false) String merchantId) {
        return service.cancelPendingPlanChange(subscriptionId, ApiMerchantScope.of(merchantKey, merchantId));
    }

    @GetMapping("/{subscriptionId}/plan-quote")
    public SubscriptionApplicationService.PlanChangeQuote quotePlanChange(
            @PathVariable("subscriptionId") String subscriptionId,
            @RequestParam String planId,
            @RequestAttribute(name = ApiKeyFilter.MERCHANT_KEY_ATTRIBUTE, required = false) Boolean merchantKey,
            @RequestAttribute(name = ApiKeyFilter.MERCHANT_ATTRIBUTE, required = false) String merchantId) {
        return service.quotePlanChange(subscriptionId, planId, ApiMerchantScope.of(merchantKey, merchantId));
    }

    /** 订阅账单列表；{@code kind} 只取 {@code PERIOD} / {@code PRORATION}，非法值 400（ADR 0055）。 */
    @GetMapping("/{subscriptionId}/invoices")
    public List<InvoiceDetail> listInvoices(
            @PathVariable("subscriptionId") String subscriptionId,
            @RequestParam(required = false) InvoiceKind kind,
            @RequestParam(defaultValue = "50") int limit,
            @RequestAttribute(name = ApiKeyFilter.MERCHANT_KEY_ATTRIBUTE, required = false) Boolean merchantKey,
            @RequestAttribute(name = ApiKeyFilter.MERCHANT_ATTRIBUTE, required = false) String merchantId) {
        return service.listInvoices(
                subscriptionId,
                kind,
                QueryRanges.requireRange("limit", limit, 1, 200),
                ApiMerchantScope.of(merchantKey, merchantId));
    }

    public record CreateSubscriptionRequest(
            String customerId,
            String planCode,
            long amountMinor,
            String currency,
            Instant periodStart,
            Instant periodEnd,
            Instant trialEnd) {}

    /** {@code startAt} 可省略，省略时取当前时刻；账期与试用天数由套餐推导。 */
    public record CreateFromPlanRequest(String customerId, String planCode, Instant startAt) {}

    /** 目标套餐号，金额与账期由套餐在售价目推导。 */
    public record ChangePlanRequest(String planId) {}

    /** {@code dueAt} 可省略，省略时账期结束 + 7 天到期。 */
    public record IssueInvoiceRequest(Instant dueAt) {}

    public record IdResponse(String id) {}
}
