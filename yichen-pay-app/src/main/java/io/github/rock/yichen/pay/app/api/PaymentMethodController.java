package io.github.rock.yichen.pay.app.api;

import io.github.rock.yichen.pay.app.billing.PaymentMethodApplicationService;
import io.github.rock.yichen.pay.app.billing.PaymentMethodApplicationService.PaymentMethodDetail;
import io.github.rock.yichen.pay.app.security.ApiKeyFilter;
import io.github.rock.yichen.pay.app.support.QueryRanges;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 订阅支付方式接口：绑定、查询与解绑，响应中永远不返回 token。 */
@RestController
public class PaymentMethodController {

    private final PaymentMethodApplicationService service;

    public PaymentMethodController(PaymentMethodApplicationService service) {
        this.service = service;
    }

    @PostMapping("/api/subscriptions/{subscriptionId}/payment-methods")
    @ResponseStatus(HttpStatus.CREATED)
    public IdResponse bind(
            @PathVariable("subscriptionId") String subscriptionId,
            @RequestBody BindPaymentMethodRequest request,
            @RequestAttribute(name = ApiKeyFilter.MERCHANT_KEY_ATTRIBUTE, required = false) Boolean merchantKey,
            @RequestAttribute(name = ApiKeyFilter.MERCHANT_ATTRIBUTE, required = false) String merchantId) {
        String id = service.bind(
                subscriptionId,
                new PaymentMethodApplicationService.BindCommand(
                        request.provider(),
                        request.token(),
                        request.brand(),
                        request.last4(),
                        request.expMonth(),
                        request.expYear()),
                ApiMerchantScope.of(merchantKey, merchantId));
        return new IdResponse(id);
    }

    @GetMapping("/api/subscriptions/{subscriptionId}/payment-methods")
    public List<PaymentMethodDetail> list(
            @PathVariable("subscriptionId") String subscriptionId,
            @RequestParam(defaultValue = "50") int limit,
            @RequestAttribute(name = ApiKeyFilter.MERCHANT_KEY_ATTRIBUTE, required = false) Boolean merchantKey,
            @RequestAttribute(name = ApiKeyFilter.MERCHANT_ATTRIBUTE, required = false) String merchantId) {
        return service.list(
                subscriptionId,
                QueryRanges.requireRange("limit", limit, 1, 200),
                ApiMerchantScope.of(merchantKey, merchantId));
    }

    @DeleteMapping("/api/payment-methods/{paymentMethodId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revoke(
            @PathVariable("paymentMethodId") String paymentMethodId,
            @RequestAttribute(name = ApiKeyFilter.MERCHANT_KEY_ATTRIBUTE, required = false) Boolean merchantKey,
            @RequestAttribute(name = ApiKeyFilter.MERCHANT_ATTRIBUTE, required = false) String merchantId) {
        service.revoke(paymentMethodId, ApiMerchantScope.of(merchantKey, merchantId));
    }

    /** 绑定请求：token 由渠道支付方式接口签发，平台不接触卡号。 */
    public record BindPaymentMethodRequest(
            String provider, String token, String brand, String last4, Integer expMonth, Integer expYear) {}

    public record IdResponse(String id) {}
}
