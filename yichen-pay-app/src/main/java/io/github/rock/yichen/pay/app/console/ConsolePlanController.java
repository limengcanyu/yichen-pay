package io.github.rock.yichen.pay.app.console;

import io.github.rock.yichen.pay.app.billing.PlanApplicationService;
import io.github.rock.yichen.pay.app.billing.PlanApplicationService.CreatePlanCommand;
import io.github.rock.yichen.pay.app.billing.PlanApplicationService.PlanDetail;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 控制台套餐管理（ADR 0044）：列表、创建与归档。
 * <p>
 * 套餐是商户自有主数据，登录即可读写，商户用户按登录商户切片、越权统一 404；
 * 平台管理员可在创建时指定归属商户，不指定则落默认商户。创建与归档写审计。
 */
@RestController
@RequestMapping("/api/console/plans")
public class ConsolePlanController {

    private final ConsoleQueryRepository queryRepository;
    private final PlanApplicationService plans;
    private final ConsoleAuditRecorder auditRecorder;

    public ConsolePlanController(
            ConsoleQueryRepository queryRepository, PlanApplicationService plans, ConsoleAuditRecorder auditRecorder) {
        this.queryRepository = queryRepository;
        this.plans = plans;
        this.auditRecorder = auditRecorder;
    }

    /** 套餐分页列表：商户用户只看本商户，管理员可传 merchantId 收窄。 */
    @GetMapping
    public ConsoleViews.PageResponse<ConsoleViews.PlanRow> list(
            @AuthenticationPrincipal ConsoleUser user,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String merchantId) {
        String scope = ConsoleSupport.tenantScope(user);
        return queryRepository.listPlans(
                ConsoleSupport.blankToNull(status),
                scope != null ? scope : ConsoleSupport.blankToNull(merchantId),
                ConsoleSupport.page(page),
                ConsoleSupport.pageSize(size));
    }

    /** 创建套餐：归属取登录商户；管理员可显式指定，编码在本商户内重复返回 409。 */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public PlanDetail create(
            @RequestBody ConsoleViews.CreatePlanConsoleRequest request,
            @AuthenticationPrincipal ConsoleUser user,
            Authentication authentication) {
        String scope = ConsoleSupport.tenantScope(user);
        String owner = scope != null ? scope : ConsoleSupport.blankToNull(request.merchantId());
        String planId = plans.createPlan(
                new CreatePlanCommand(
                        request.code(),
                        request.name(),
                        request.amountMinor(),
                        request.currency(),
                        request.periodDays(),
                        request.trialDays()),
                owner);
        PlanDetail detail = plans.queryPlan(planId, scope);
        auditRecorder.record(
                authentication,
                "PLAN_CREATE",
                "PLAN",
                planId,
                detail.merchantId(),
                "控制台创建套餐，编码=" + detail.code() + "，金额=" + detail.amountMinor() + "，账期=" + detail.periodDays() + "天，试用="
                        + detail.trialDays() + "天");
        return detail;
    }

    /** 归档套餐：归档后不能再建新订阅，已归档再归档是非法迁移（400）。 */
    @PostMapping("/{planId}/archive")
    public PlanDetail archive(
            @PathVariable String planId, @AuthenticationPrincipal ConsoleUser user, Authentication authentication) {
        String scope = ConsoleSupport.tenantScope(user);
        PlanDetail detail = plans.archivePlan(planId, scope);
        auditRecorder.record(
                authentication, "PLAN_ARCHIVE", "PLAN", planId, detail.merchantId(), "控制台归档套餐，编码=" + detail.code());
        return detail;
    }
}
