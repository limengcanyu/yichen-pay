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
            @RequestAttribute(name = ApiKeyFilter.MERCHANT_ATTRIBUTE, required = false) String merchantId) {
        String id = service.createPayment(new PaymentApplicationService.CreatePaymentCommand(
                merchantId,
                request.merchantOrderNo(),
                Money.ofMinor(request.amountMinor(), Currency.getInstance(request.currency())),
                request.subject(),
                request.idempotencyKey()));
        return new IdResponse(id);
    }

    @GetMapping("/{id}")
    public PaymentApplicationService.PaymentDetail get(
            @PathVariable String id,
            @RequestAttribute(name = ApiKeyFilter.MERCHANT_ATTRIBUTE, required = false) String merchantId) {
        return service.queryPayment(merchantId, id);
    }

    @PostMapping("/{id}/refunds")
    @ResponseStatus(HttpStatus.CREATED)
    public IdResponse refund(
            @PathVariable String id,
            @RequestBody RefundRequest request,
            @RequestAttribute(name = ApiKeyFilter.MERCHANT_ATTRIBUTE, required = false) String merchantId) {
        String refundId = service.refund(new PaymentApplicationService.RefundCommand(
                merchantId,
                id,
                Money.ofMinor(request.amountMinor(), Currency.getInstance(request.currency())),
                request.idempotencyKey(),
                request.reason()));
        return new IdResponse(refundId);
    }

    @PostMapping("/{id}/close")
    public PaymentApplicationService.PaymentDetail close(
            @PathVariable String id,
            @RequestAttribute(name = ApiKeyFilter.MERCHANT_ATTRIBUTE, required = false) String merchantId) {
        return service.closePayment(merchantId, id);
    }

    public record CreatePaymentRequest(
            String merchantOrderNo, long amountMinor, String currency, String subject, String idempotencyKey) {}

    public record RefundRequest(long amountMinor, String currency, String idempotencyKey, String reason) {}

    public record IdResponse(String id) {}
}
