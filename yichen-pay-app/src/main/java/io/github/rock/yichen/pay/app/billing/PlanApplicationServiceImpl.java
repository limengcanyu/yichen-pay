package io.github.rock.yichen.pay.app.billing;

import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.CreateSubscriptionCommand;
import io.github.rock.yichen.pay.app.support.ColumnWidths;
import io.github.rock.yichen.pay.core.billing.BillingPeriod;
import io.github.rock.yichen.pay.core.billing.PeriodUnit;
import io.github.rock.yichen.pay.core.billing.Plan;
import io.github.rock.yichen.pay.core.billing.PlanPrice;
import io.github.rock.yichen.pay.core.money.Money;
import io.github.rock.yichen.pay.core.port.PlanRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Currency;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PlanApplicationServiceImpl implements PlanApplicationService {

    private static final Logger log = LoggerFactory.getLogger(PlanApplicationServiceImpl.class);

    private static final int DEFAULT_LIST_LIMIT = 50;
    private static final int MAX_LIST_LIMIT = 200;
    private static final int DEFAULT_TRIAL_DAYS = 14;

    private final PlanRepository plans;
    private final SubscriptionApplicationService subscriptions;
    private final Clock clock;
    /** 调用方没有携带商户时的兜底归属。 */
    private final String defaultMerchantId;
    /** 自然月账期推进使用的时区。 */
    private final ZoneId zone;

    public PlanApplicationServiceImpl(
            PlanRepository plans,
            SubscriptionApplicationService subscriptions,
            Clock clock,
            @Value("${yichen.console.default-merchant-id:MRC-DEFAULT}") String defaultMerchantId,
            @Value("${yichen.billing.zone:Asia/Shanghai}") String zone) {
        this.plans = plans;
        this.subscriptions = subscriptions;
        this.clock = clock;
        this.defaultMerchantId = defaultMerchantId;
        this.zone = ZoneId.of(zone);
    }

    @Override
    @Transactional
    public String createPlan(CreatePlanCommand command, String merchantId) {
        ColumnWidths.requireWithin(ColumnWidths.PLAN_CODE, command.code());
        ColumnWidths.requireWithin(ColumnWidths.PLAN_NAME, command.name());
        Instant now = clock.instant();
        Money amount = Money.ofMinor(command.amountMinor(), Currency.getInstance(command.currency()));
        Plan plan = Plan.create(
                "PLAN-" + UUID.randomUUID(),
                command.code(),
                command.name(),
                amount,
                command.period(),
                command.trialDays() == null ? DEFAULT_TRIAL_DAYS : command.trialDays(),
                now);
        if (!plans.insert(plan, resolveMerchantId(merchantId))) {
            throw new PlanDuplicateException(plan.code());
        }
        // 建套餐即写入 v1 在售价目：保证「在售套餐一定有在售价」这个前提成立（ADR 0046）
        plans.insertPrice(
                PlanPrice.create("PRC-" + UUID.randomUUID(), plan.id(), 1, plan.amount(), plan.createdAt(), now));
        return plan.id();
    }

    @Override
    public PlanDetail queryPlan(String id, String scopeMerchantId) {
        Plan plan = plans.findById(id).orElseThrow(() -> new NoSuchElementException("套餐不存在: " + id));
        String merchantId = plans.findMerchantId(id).orElse(defaultMerchantId);
        BillingMerchantScope.requireOwned(merchantId, scopeMerchantId, "套餐", id);
        return toDetail(plan, merchantId, plans.findActivePrice(id).orElse(null));
    }

    @Override
    public List<PlanDetail> listPlans(String scopeMerchantId, int limit) {
        return plans.list(scopeMerchantId, clamp(limit)).stream()
                .map(owned -> toDetail(owned.plan(), owned.merchantId(), owned.activePrice()))
                .toList();
    }

    @Override
    public PlanDetail archivePlan(String id, String scopeMerchantId) {
        Plan plan = requireOwnedPlan(id, scopeMerchantId);
        String merchantId = plans.findMerchantId(id).orElse(defaultMerchantId);
        plan.archive(clock.instant());
        plans.update(plan);
        return toDetail(plan, merchantId, plans.findActivePrice(id).orElse(null));
    }

    @Override
    @Transactional
    public PlanDetail addPrice(String planId, AddPriceCommand command, String scopeMerchantId) {
        Plan plan = requireOwnedPlan(planId, scopeMerchantId);
        String merchantId = plans.findMerchantId(planId).orElse(defaultMerchantId);
        if (!plan.usableForNewSubscription()) {
            throw new PlanRepriceRejectedException("套餐已归档，不能改价: " + plan.code());
        }
        Money amount = Money.ofMinor(command.amountMinor(), Currency.getInstance(command.currency()));
        if (!amount.currency().equals(plan.amount().currency())) {
            throw new PlanRepriceRejectedException(
                    "套餐币种不可变更: " + plan.amount().currency().getCurrencyCode());
        }
        Instant now = clock.instant();
        PlanPrice current = plans.findActivePrice(planId).orElse(null);
        if (current != null) {
            if (current.amount().equals(amount)) {
                throw new PlanRepriceRejectedException("新价与当前在售价相同: " + plan.code());
            }
            current.retire(now);
            plans.retirePrice(current.id(), now);
        } else {
            log.warn("套餐缺少在售价目，按首版价目补齐: planId={}, code={}", planId, plan.code());
        }
        PlanPrice next = PlanPrice.create(
                "PRC-" + UUID.randomUUID(),
                planId,
                plans.nextPriceVersion(planId),
                amount,
                command.effectiveFrom() == null ? now : command.effectiveFrom(),
                now);
        plans.insertPrice(next);
        // plan 行的金额是投影，唯一真相是 plan_price 里 retired_at IS NULL 的那行
        plan.reprice(amount, now);
        plans.update(plan);
        return toDetail(plan, merchantId, next);
    }

    @Override
    public List<PlanPriceDetail> listPrices(String planId, int limit, String scopeMerchantId) {
        requireOwnedPlan(planId, scopeMerchantId);
        return plans.listPrices(planId, clamp(limit)).stream()
                .map(PlanApplicationServiceImpl::toPriceDetail)
                .toList();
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
        // 金额抄在售价目；价目缺失（仅数据异常）时回退套餐投影，宁可开单也不阻断业务
        PlanPrice price = plans.findActivePrice(plan.id()).orElse(null);
        if (price == null) {
            log.warn("套餐缺少在售价目，按套餐投影建订阅: planId={}, code={}", plan.id(), plan.code());
        }
        Money amount = price == null ? plan.amount() : price.amount();
        return subscriptions.createSubscription(new CreateSubscriptionCommand(
                command.customerId(),
                plan.code(),
                amount.minorUnits(),
                amount.currency().getCurrencyCode(),
                periodStart,
                plan.period().nextEnd(periodStart, zone),
                now.plus(plan.trialDays(), ChronoUnit.DAYS),
                owner,
                price == null ? null : price.id(),
                plan.period(),
                anchorDay(plan.period(), periodStart)));
    }

    /**
     * 自然月账期的锚定日取账期开始日的日号；天数账期不需要锚定。
     */
    private Integer anchorDay(BillingPeriod period, Instant periodStart) {
        if (period.unit() != PeriodUnit.MONTH) {
            return null;
        }
        return periodStart.atZone(zone).getDayOfMonth();
    }

    /** 定位套餐并校验归属；越权与不存在统一按不存在处理。 */
    private Plan requireOwnedPlan(String planId, String scopeMerchantId) {
        Plan plan = plans.findById(planId).orElseThrow(() -> new NoSuchElementException("套餐不存在: " + planId));
        String merchantId = plans.findMerchantId(planId).orElse(defaultMerchantId);
        BillingMerchantScope.requireOwned(merchantId, scopeMerchantId, "套餐", planId);
        return plan;
    }

    private String resolveMerchantId(String merchantId) {
        return merchantId == null || merchantId.isBlank() ? defaultMerchantId : merchantId;
    }

    private static PlanDetail toDetail(Plan plan, String merchantId, PlanPrice activePrice) {
        return new PlanDetail(
                plan.id(),
                merchantId,
                plan.code(),
                plan.name(),
                plan.amount().minorUnits(),
                plan.amount().currency().getCurrencyCode(),
                plan.period().unit().name(),
                plan.period().length(),
                plan.trialDays(),
                plan.status().name(),
                activePrice == null ? null : activePrice.id(),
                activePrice == null ? null : activePrice.versionNo(),
                activePrice == null ? null : activePrice.effectiveFrom(),
                plan.createdAt(),
                plan.updatedAt());
    }

    private static PlanPriceDetail toPriceDetail(PlanPrice price) {
        return new PlanPriceDetail(
                price.id(),
                price.planId(),
                price.versionNo(),
                price.amount().minorUnits(),
                price.amount().currency().getCurrencyCode(),
                price.effectiveFrom(),
                price.status().name(),
                price.retiredAt(),
                price.createdAt());
    }

    private int clamp(int limit) {
        if (limit <= 0) {
            return DEFAULT_LIST_LIMIT;
        }
        return Math.min(limit, MAX_LIST_LIMIT);
    }
}
