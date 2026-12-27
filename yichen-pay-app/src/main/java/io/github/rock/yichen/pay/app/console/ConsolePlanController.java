package io.github.rock.yichen.pay.app.console;

import io.github.rock.yichen.pay.app.api.PlanController;
import io.github.rock.yichen.pay.app.billing.PlanApplicationService;
import io.github.rock.yichen.pay.app.billing.PlanApplicationService.AddPriceCommand;
import io.github.rock.yichen.pay.app.billing.PlanApplicationService.CreatePlanCommand;
import io.github.rock.yichen.pay.app.billing.PlanApplicationService.PlanDetail;
import io.github.rock.yichen.pay.app.billing.PlanApplicationService.PlanPriceDetail;
import io.github.rock.yichen.pay.app.billing.PlanPriceMigrationService;
import io.github.rock.yichen.pay.app.billing.PlanPriceMigrationService.MigrateCommand;
import io.github.rock.yichen.pay.app.billing.PlanPriceMigrationService.MigrationBatchView;
import io.github.rock.yichen.pay.app.billing.PlanPriceMigrationService.MigrationResult;
import io.github.rock.yichen.pay.app.support.QueryRanges;
import java.util.List;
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
    private final PlanPriceMigrationService migrations;
    private final ConsoleAuditRecorder auditRecorder;
    private final ConsoleAdminRepository adminRepository;

    public ConsolePlanController(
            ConsoleQueryRepository queryRepository,
            PlanApplicationService plans,
            PlanPriceMigrationService migrations,
            ConsoleAuditRecorder auditRecorder,
            ConsoleAdminRepository adminRepository) {
        this.queryRepository = queryRepository;
        this.plans = plans;
        this.migrations = migrations;
        this.auditRecorder = auditRecorder;
        this.adminRepository = adminRepository;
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
        if (owner != null) {
            // 指定了归属就先判商户存在：否则 plan.merchant_id 外键违约会落成 500（ADR 0193）
            owner = ConsoleSupport.requireMerchant(adminRepository, owner);
        }
        String planId = plans.createPlan(
                new CreatePlanCommand(
                        request.code(),
                        request.name(),
                        request.amountMinor(),
                        request.currency(),
                        resolvePeriod(request.periodDays(), request.periodUnit(), request.periodLength()),
                        request.trialDays()),
                owner);
        PlanDetail detail = plans.queryPlan(planId, scope);
        auditRecorder.record(
                authentication,
                AuditAction.PLAN_CREATE,
                "PLAN",
                planId,
                detail.merchantId(),
                "控制台创建套餐，编码=" + detail.code() + "，金额=" + detail.amountMinor() + "，账期="
                        + detail.periodLength()
                        + ("MONTH".equals(detail.periodUnit()) ? " 个月" : " 天")
                        + "，试用="
                        + detail.trialDays()
                        + "天");
        return detail;
    }

    /** 归档套餐：归档后不能再建新订阅，已归档再归档是非法迁移（400）。 */
    @PostMapping("/{planId}/archive")
    public PlanDetail archive(
            @PathVariable("planId") String planId,
            @AuthenticationPrincipal ConsoleUser user,
            Authentication authentication) {
        String scope = ConsoleSupport.tenantScope(user);
        PlanDetail detail = plans.archivePlan(planId, scope);
        auditRecorder.record(
                authentication,
                AuditAction.PLAN_ARCHIVE,
                "PLAN",
                planId,
                detail.merchantId(),
                "控制台归档套餐，编码=" + detail.code());
        return detail;
    }

    /** 价目历史：版本号倒序，商户用户只能看本商户套餐。 */
    @GetMapping("/{planId}/prices")
    public List<PlanPriceDetail> listPrices(
            @PathVariable("planId") String planId,
            @RequestParam(defaultValue = "50") int limit,
            @AuthenticationPrincipal ConsoleUser user) {
        return plans.listPrices(
                planId, QueryRanges.requireRange("limit", limit, 1, 200), ConsoleSupport.tenantScope(user));
    }

    /**
     * 改价（ADR 0046）：写入新价目版本并退役旧版本，同一事务完成。
     * <p>
     * 不动存量订阅：续费出账按订阅金额快照，改价只影响之后新建的订阅。
     */
    @PostMapping("/{planId}/prices")
    @ResponseStatus(HttpStatus.CREATED)
    public PlanDetail addPrice(
            @PathVariable("planId") String planId,
            @RequestBody ConsoleViews.AddPlanPriceConsoleRequest request,
            @AuthenticationPrincipal ConsoleUser user,
            Authentication authentication) {
        String scope = ConsoleSupport.tenantScope(user);
        PlanDetail detail = plans.addPrice(
                planId, new AddPriceCommand(request.amountMinor(), request.currency(), request.effectiveFrom()), scope);
        auditRecorder.record(
                authentication,
                AuditAction.PLAN_REPRICE,
                "PLAN",
                planId,
                detail.merchantId(),
                "控制台改价，编码=" + detail.code() + "，新金额=" + detail.amountMinor() + "，价目版本=" + detail.priceVersion());
        return detail;
    }

    /** 迁移批次历史：版本倒序，商户用户只能看本商户套餐。 */
    @GetMapping("/{planId}/price-migrations")
    public List<MigrationBatchView> listMigrations(
            @PathVariable("planId") String planId,
            @RequestParam(defaultValue = "20") int limit,
            @AuthenticationPrincipal ConsoleUser user) {
        return migrations.listMigrations(
                planId, QueryRanges.requireRange("limit", limit, 1, 200), ConsoleSupport.tenantScope(user));
    }

    /**
     * 迁移存量订阅到新价目（ADR 0047）：只改订阅金额快照与来源价目，不动账期与已出账单。
     * <p>
     * 分批执行，返回 {@code remaining} 供运营判断是否还要再跑；重复调用幂等。
     */
    @PostMapping("/{planId}/price-migrations")
    public MigrationResult migratePrices(
            @PathVariable("planId") String planId,
            @RequestBody ConsoleViews.MigratePlanPriceConsoleRequest request,
            @AuthenticationPrincipal ConsoleUser user,
            Authentication authentication) {
        String scope = ConsoleSupport.tenantScope(user);
        MigrationResult result = migrations.migrate(
                planId, new MigrateCommand(request.fromPriceId(), request.toPriceId(), request.limit()), scope);
        String merchantId = plans.queryPlan(planId, scope).merchantId();
        auditRecorder.record(
                authentication,
                AuditAction.PLAN_PRICE_MIGRATE,
                "PLAN",
                planId,
                merchantId,
                "控制台迁移存量订阅，价目 v" + result.fromVersion() + "→v" + result.toVersion() + "，迁移=" + result.migrated()
                        + "，跳过=" + result.skipped() + "，剩余=" + result.remaining() + "，批次=" + result.migrationId());
        return result;
    }

    /** 账期解析与开放 API 保持一致：{@code periodUnit+periodLength} 优先，旧 {@code periodDays} 按天兜底。 */
    private static io.github.rock.yichen.pay.core.billing.BillingPeriod resolvePeriod(
            Integer periodDays, String periodUnit, Integer periodLength) {
        return PlanController.resolvePeriod(periodDays, periodUnit, periodLength);
    }
}
