package io.github.rock.yichen.pay.app.api;

import io.github.rock.yichen.pay.app.billing.PlanApplicationService;
import io.github.rock.yichen.pay.app.billing.PlanApplicationService.AddPriceCommand;
import io.github.rock.yichen.pay.app.billing.PlanApplicationService.CreatePlanCommand;
import io.github.rock.yichen.pay.app.billing.PlanApplicationService.PlanDetail;
import io.github.rock.yichen.pay.app.billing.PlanApplicationService.PlanPriceDetail;
import io.github.rock.yichen.pay.app.security.ApiKeyFilter;
import java.time.Instant;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 套餐主数据（ADR 0043）：创建、查询与列表。
 * <p>
 * 商户密钥只能访问本商户口径的套餐，越权与不存在统一 404；平台全局密钥与开放模式不受限。
 */
@RestController
@RequestMapping("/api/plans")
public class PlanController {

    private final PlanApplicationService service;

    public PlanController(PlanApplicationService service) {
        this.service = service;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public IdResponse create(
            @RequestBody CreatePlanRequest request,
            @RequestAttribute(name = ApiKeyFilter.MERCHANT_ATTRIBUTE, required = false) String merchantId) {
        String id = service.createPlan(
                new CreatePlanCommand(
                        request.code(),
                        request.name(),
                        request.amountMinor(),
                        request.currency(),
                        request.periodDays(),
                        request.trialDays()),
                merchantId);
        return new IdResponse(id);
    }

    @GetMapping("/{id}")
    public PlanDetail get(
            @PathVariable String id,
            @RequestAttribute(name = ApiKeyFilter.MERCHANT_KEY_ATTRIBUTE, required = false) Boolean merchantKey,
            @RequestAttribute(name = ApiKeyFilter.MERCHANT_ATTRIBUTE, required = false) String merchantId) {
        return service.queryPlan(id, ApiMerchantScope.of(merchantKey, merchantId));
    }

    @GetMapping
    public List<PlanDetail> list(
            @RequestParam(defaultValue = "50") int limit,
            @RequestAttribute(name = ApiKeyFilter.MERCHANT_KEY_ATTRIBUTE, required = false) Boolean merchantKey,
            @RequestAttribute(name = ApiKeyFilter.MERCHANT_ATTRIBUTE, required = false) String merchantId) {
        return service.listPlans(ApiMerchantScope.of(merchantKey, merchantId), limit);
    }

    /**
     * 改价（ADR 0046）：写入新价目版本并退役旧版本，不动存量订阅。
     * <p>
     * {@code effectiveFrom} 可省略，只作记录，不影响已有订阅的续费金额。
     */
    @PostMapping("/{id}/prices")
    @ResponseStatus(HttpStatus.CREATED)
    public PlanDetail addPrice(
            @PathVariable String id,
            @RequestBody AddPriceRequest request,
            @RequestAttribute(name = ApiKeyFilter.MERCHANT_KEY_ATTRIBUTE, required = false) Boolean merchantKey,
            @RequestAttribute(name = ApiKeyFilter.MERCHANT_ATTRIBUTE, required = false) String merchantId) {
        return service.addPrice(
                id,
                new AddPriceCommand(request.amountMinor(), request.currency(), request.effectiveFrom()),
                ApiMerchantScope.of(merchantKey, merchantId));
    }

    /** 价目历史，版本号倒序。 */
    @GetMapping("/{id}/prices")
    public List<PlanPriceDetail> listPrices(
            @PathVariable String id,
            @RequestParam(defaultValue = "50") int limit,
            @RequestAttribute(name = ApiKeyFilter.MERCHANT_KEY_ATTRIBUTE, required = false) Boolean merchantKey,
            @RequestAttribute(name = ApiKeyFilter.MERCHANT_ATTRIBUTE, required = false) String merchantId) {
        return service.listPrices(id, limit, ApiMerchantScope.of(merchantKey, merchantId));
    }

    /** {@code trialDays} 可省略，省略按 14 天。 */
    public record CreatePlanRequest(
            String code, String name, long amountMinor, String currency, int periodDays, Integer trialDays) {}

    public record AddPriceRequest(long amountMinor, String currency, Instant effectiveFrom) {}

    public record IdResponse(String id) {}
}
