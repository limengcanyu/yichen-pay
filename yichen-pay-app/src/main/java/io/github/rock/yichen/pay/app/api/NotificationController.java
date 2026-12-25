package io.github.rock.yichen.pay.app.api;

import io.github.rock.yichen.pay.app.PaymentApplicationService;
import java.util.Map;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class NotificationController {

    private final PaymentApplicationService service;

    public NotificationController(PaymentApplicationService service) {
        this.service = service;
    }

    @PostMapping("/api/notifications/{provider}")
    public void notify(
            @PathVariable("provider") String provider,
            @RequestBody String rawBody,
            @RequestHeader Map<String, String> headers) {
        service.handleNotification(provider, rawBody, headers);
    }
}
