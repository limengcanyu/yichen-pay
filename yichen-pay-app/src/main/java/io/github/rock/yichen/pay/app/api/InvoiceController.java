package io.github.rock.yichen.pay.app.api;

import io.github.rock.yichen.pay.app.billing.InvoicePaymentService;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.InvoiceDetail;
import io.github.rock.yichen.pay.app.security.ApiKeyFilter;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/invoices")
public class InvoiceController {

    private final SubscriptionApplicationService service;
    private final InvoicePaymentService invoicePayments;

    public InvoiceController(SubscriptionApplicationService service, InvoicePaymentService invoicePayments) {
        this.service = service;
        this.invoicePayments = invoicePayments;
    }

    @GetMapping("/{invoiceId}")
    public InvoiceDetail get(
            @PathVariable("invoiceId") String invoiceId,
            @RequestAttribute(name = ApiKeyFilter.MERCHANT_KEY_ATTRIBUTE, required = false) Boolean merchantKey,
            @RequestAttribute(name = ApiKeyFilter.MERCHANT_ATTRIBUTE, required = false) String merchantId) {
        return service.queryInvoice(invoiceId, ApiMerchantScope.of(merchantKey, merchantId));
    }

    /** 为账单创建支付单；账单已有在途单时返回既有单号。 */
    @PostMapping("/{invoiceId}/payments")
    @ResponseStatus(HttpStatus.CREATED)
    public IdResponse createPayment(
            @PathVariable("invoiceId") String invoiceId,
            @RequestAttribute(name = ApiKeyFilter.MERCHANT_KEY_ATTRIBUTE, required = false) Boolean merchantKey,
            @RequestAttribute(name = ApiKeyFilter.MERCHANT_ATTRIBUTE, required = false) String merchantId) {
        return new IdResponse(invoicePayments.createPayment(invoiceId, ApiMerchantScope.of(merchantKey, merchantId)));
    }

    public record IdResponse(String id) {}
}
