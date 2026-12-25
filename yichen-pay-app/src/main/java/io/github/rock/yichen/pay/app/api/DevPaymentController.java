package io.github.rock.yichen.pay.app.api;

import io.github.rock.yichen.pay.app.PaymentApplicationService;
import io.github.rock.yichen.pay.app.gateway.FakePaymentGateway;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 仅在使用假渠道、且显式开启开发端点时启用的演示接口，用于模拟渠道支付成功后的异步通知。
 * 生产环境必须保持 {@code yichen.dev-endpoints-enabled=false}。
 */
@RestController
@ConditionalOnExpression(
        "T(io.github.rock.yichen.pay.app.config.ChannelSelection).includes('${yichen.gateways:fake}', 'fake')")
@ConditionalOnProperty(name = "yichen.dev-endpoints-enabled", havingValue = "true")
public class DevPaymentController {

    private final FakePaymentGateway gateway;
    private final PaymentApplicationService service;

    public DevPaymentController(FakePaymentGateway gateway, PaymentApplicationService service) {
        this.gateway = gateway;
        this.service = service;
    }

    @PostMapping("/api/dev/payments/{orderNo}/pay")
    public void pay(@PathVariable("orderNo") String orderNo) {
        gateway.markPaid(orderNo);
        service.handleNotification("fake", "orderNo=" + orderNo + "&status=SUCCEEDED", Map.of());
    }
}
