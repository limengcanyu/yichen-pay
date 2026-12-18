package io.github.rock.yichen.pay.app.billing;

import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.CreateSubscriptionCommand;
import io.github.rock.yichen.pay.core.billing.Plan;
import io.github.rock.yichen.pay.core.money.Money;
import io.github.rock.yichen.pay.core.port.PlanRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Currency;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class PlanApplicationServiceImpl implements PlanApplicationService {

    private static final int DEFAULT_LIST_LIMIT = 50;
    private static final int MAX_LIST_LIMIT = 200;
    private static final int DEFAULT_TRIAL_DAYS = 14;

    private final PlanRepository plans;
    private final SubscriptionApplicationService subscriptions;
    private final Clock clock;
    /** 调用方没有携带商户时的兜底归属。 */
    private final String defaultMerchantId;

    public PlanApplicationServiceImpl(
            PlanRepository plans,
            SubscriptionApplicationService subscriptions,
            Clock clock,
            @Value("${yichen.console.default-merchant-id:MRC-DEFAULT}") String defaultMerchantId) {
        this.plans = plans;
        this.subscriptions = subscriptions;
        this.clock = clock;
        this.defaultMerchantId = defaultMerchantId;
    }

    @Override
    public String createPlan(CreatePlanCommand command, String merchantId) {
        Instant now = clock.instant();
        Plan plan = Plan.create(
                "PLAN-" + UUID.randomUUID(),
                command.code(),
                command.name(),
                Money.ofMinor(command.amountMinor(), Currency.getInstance(command.currency())),
                command.periodDays(),
                command.trialDays() == null ? DEFAULT_TRIAL_DAYS : command.trialDays(),
                now);
        if (!plans.insert(plan, resolveMerchantId(merchantId))) {
            throw new PlanDuplicateException(plan.code());
        }
        return plan.id();
    }

    @Override
    public PlanDetail queryPlan(String id, String scopeMerchantId) {
        Plan plan = plans.findById(id).orElseThrow(() -> new NoSuchElementException("套餐不存在: " + id));
        String merchantId = plans.findMerchantId(id).orElse(defaultMerchantId);
        BillingMerchantScope.requireOwned(merchantId, scopeMerchantId, "套餐", id);
        return toDetail(plan, merchantId);
    }

    @Override
    public List<PlanDetail> listPlans(String scopeMerchantId, int limit) {
        return plans.list(scopeMerchantId, clamp(limit)).stream()
                .map(owned -> toDetail(owned.plan(), owned.merchantId()))
                .toList();
    }

    @Override
    public PlanDetail archivePlan(String id, String scopeMerchantId) {
        Plan plan = plans.findById(id).orElseThrow(() -> new NoSuchElementException("套餐不存在: " + id));
        String merchantId = plans.findMerchantId(id).orElse(defaultMerchantId);
        BillingMerchantScope.requireOwned(merchantId, scopeMerchantId, "套餐", id);
        plan.archive(clock.instant());
        plans.update(plan);
        return toDetail(plan, merchantId);
    }

    @Override
    public String createSubscriptionFromPlan(
            CreateSubscriptionFromPlanCommand command, String merchantId, String scopeMerchantId) {
        String owner = scopeMerchantId != null ? scopeMerchantId : resolveMerchantId(merchantId);
        Plan plan = plans.findByMerchantAndCode(owner, command.planCode())
                .orElseThrow(() -> new NoSuchElementException("套餐不存在: " + command.planCode()));
        if (!plan.usableForNewSubscription()) {
            throw new PlanNotUsableException(plan.code(), plan.status().name());
        }
        Instant now = clock.instant();
        Instant periodStart = command.startAt() == null ? now : command.startAt();
        return subscriptions.createSubscription(new CreateSubscriptionCommand(
                command.customerId(),
                plan.code(),
                plan.amount().minorUnits(),
                plan.amount().currency().getCurrencyCode(),
                periodStart,
                periodStart.plus(plan.periodDays(), ChronoUnit.DAYS),
                now.plus(plan.trialDays(), ChronoUnit.DAYS),
                owner));
    }

    private String resolveMerchantId(String merchantId) {
        return merchantId == null || merchantId.isBlank() ? defaultMerchantId : merchantId;
    }

    private static PlanDetail toDetail(Plan plan, String merchantId) {
        return new PlanDetail(
                plan.id(),
                merchantId,
                plan.code(),
                plan.name(),
                plan.amount().minorUnits(),
                plan.amount().currency().getCurrencyCode(),
                plan.periodDays(),
                plan.trialDays(),
                plan.status().name(),
                plan.createdAt(),
                plan.updatedAt());
    }

    private int clamp(int limit) {
        if (limit <= 0) {
            return DEFAULT_LIST_LIMIT;
        }
        return Math.min(limit, MAX_LIST_LIMIT);
    }
}
