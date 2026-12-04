package io.github.rock.yichen.pay.app.api;

import io.github.rock.yichen.pay.app.PaymentApplicationService;
import io.github.rock.yichen.pay.app.gateway.FakePaymentGateway;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 仅在使用假渠道时启用的演示接口，用于模拟渠道支付成功后的异步通知。
 */
@RestController
@ConditionalOnProperty(name = "yichen.gateway", havingValue = "fake", matchIfMissing = true)
public class DevPaymentController {

    private final FakePaymentGateway gateway;
    private final PaymentApplicationService service;

    public DevPaymentController(FakePaymentGateway gateway, PaymentApplicationService service) {
        this.gateway = gateway;
        this.service = service;
    }

    @PostMapping("/api/dev/payments/{orderNo}/pay")
    public void pay(@PathVariable String orderNo) {
        gateway.markPaid(orderNo);
        service.handleNotification("fake", "orderNo=" + orderNo + "&status=SUCCEEDED", Map.of());
    }
}
