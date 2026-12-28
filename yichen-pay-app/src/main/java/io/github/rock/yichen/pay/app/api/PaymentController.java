package io.github.rock.yichen.pay.app.api;

import io.github.rock.yichen.pay.app.PaymentApplicationService;
import io.github.rock.yichen.pay.app.security.ApiKeyFilter;
import io.github.rock.yichen.pay.core.money.Money;
import java.util.Currency;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/payments")
public class PaymentController {

    private final PaymentApplicationService service;

    public PaymentController(PaymentApplicationService service) {
        this.service = service;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public IdResponse create(
            @RequestBody CreatePaymentRequest request,
            @RequestAttribute(name = ApiKeyFilter.MERCHANT_KEY_ATTRIBUTE, required = false) Boolean merchantKey,
            @RequestAttribute(name = ApiKeyFilter.MERCHANT_ATTRIBUTE, required = false) String merchantId) {
        String id = service.createPayment(new PaymentApplicationService.CreatePaymentCommand(
                ApiMerchantScope.of(merchantKey, merchantId),
                request.merchantOrderNo(),
                Money.ofMinor(request.amountMinor(), Currency.getInstance(request.currency())),
                request.subject(),
                request.idempotencyKey()));
        return new IdResponse(id);
    }

    @GetMapping("/{orderNo}")
    public PaymentApplicationService.PaymentDetail get(
            @PathVariable("orderNo") String orderNo,
            @RequestAttribute(name = ApiKeyFilter.MERCHANT_KEY_ATTRIBUTE, required = false) Boolean merchantKey,
            @RequestAttribute(name = ApiKeyFilter.MERCHANT_ATTRIBUTE, required = false) String merchantId) {
        return service.queryPayment(ApiMerchantScope.of(merchantKey, merchantId), orderNo);
    }

    @PostMapping("/{orderNo}/refunds")
    @ResponseStatus(HttpStatus.CREATED)
    public IdResponse refund(
            @PathVariable("orderNo") String orderNo,
            @RequestBody RefundRequest request,
            @RequestAttribute(name = ApiKeyFilter.MERCHANT_KEY_ATTRIBUTE, required = false) Boolean merchantKey,
            @RequestAttribute(name = ApiKeyFilter.MERCHANT_ATTRIBUTE, required = false) String merchantId) {
        String refundId = service.refund(new PaymentApplicationService.RefundCommand(
                ApiMerchantScope.of(merchantKey, merchantId),
                orderNo,
                Money.ofMinor(request.amountMinor(), Currency.getInstance(request.currency())),
                request.idempotencyKey(),
                request.reason()));
        return new IdResponse(refundId);
    }

    @PostMapping("/{orderNo}/close")
    public PaymentApplicationService.PaymentDetail close(
            @PathVariable("orderNo") String orderNo,
            @RequestAttribute(name = ApiKeyFilter.MERCHANT_KEY_ATTRIBUTE, required = false) Boolean merchantKey,
            @RequestAttribute(name = ApiKeyFilter.MERCHANT_ATTRIBUTE, required = false) String merchantId) {
        return service.closePayment(ApiMerchantScope.of(merchantKey, merchantId), orderNo);
    }

    public record CreatePaymentRequest(
            String merchantOrderNo, long amountMinor, String currency, String subject, String idempotencyKey) {}

    public record RefundRequest(long amountMinor, String currency, String idempotencyKey, String reason) {}

    public record IdResponse(String id) {}
}
