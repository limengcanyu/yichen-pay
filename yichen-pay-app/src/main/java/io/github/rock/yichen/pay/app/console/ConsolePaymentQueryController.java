package io.github.rock.yichen.pay.app.console;

import java.util.NoSuchElementException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 控制台支付与退款查询，按登录用户所属商户切片。 */
@RestController
@RequestMapping("/api/console")
public class ConsolePaymentQueryController {

    private final ConsoleQueryRepository queryRepository;

    public ConsolePaymentQueryController(ConsoleQueryRepository queryRepository) {
        this.queryRepository = queryRepository;
    }

    @GetMapping("/payments")
    public ConsoleViews.PageResponse<ConsoleViews.PaymentRow> listPayments(
            @AuthenticationPrincipal ConsoleUser user,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String merchantOrderNo) {
        return queryRepository.listPayments(
                ConsoleSupport.tenantScope(user),
                ConsoleSupport.blankToNull(status),
                ConsoleSupport.blankToNull(merchantOrderNo),
                ConsoleSupport.page(page),
                ConsoleSupport.pageSize(size));
    }

    @GetMapping("/payments/{id}")
    public ConsoleViews.PaymentRow getPayment(@AuthenticationPrincipal ConsoleUser user, @PathVariable String id) {
        return queryRepository
                .findPayment(id, ConsoleSupport.tenantScope(user))
                .orElseThrow(() -> new NoSuchElementException("支付单不存在: " + id));
    }

    @GetMapping("/refunds")
    public ConsoleViews.PageResponse<ConsoleViews.RefundRow> listRefunds(
            @AuthenticationPrincipal ConsoleUser user,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String status) {
        return queryRepository.listRefunds(
                ConsoleSupport.tenantScope(user),
                ConsoleSupport.blankToNull(status),
                ConsoleSupport.page(page),
                ConsoleSupport.pageSize(size));
    }
}
