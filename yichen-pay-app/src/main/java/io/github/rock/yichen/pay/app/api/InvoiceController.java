package io.github.rock.yichen.pay.app.api;

import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.InvoiceDetail;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/invoices")
public class InvoiceController {

    private final SubscriptionApplicationService service;

    public InvoiceController(SubscriptionApplicationService service) {
        this.service = service;
    }

    @GetMapping("/{id}")
    public InvoiceDetail get(@PathVariable String id) {
        return service.queryInvoice(id);
    }
}
