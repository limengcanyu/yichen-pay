package io.github.rock.yichen.pay.app.billing;

import io.github.rock.yichen.pay.core.billing.Plan;
import io.github.rock.yichen.pay.core.billing.PlanPrice;
import io.github.rock.yichen.pay.core.billing.PlanPriceStatus;
import io.github.rock.yichen.pay.core.billing.Subscription;
import io.github.rock.yichen.pay.core.payment.OptimisticLockConflictException;
import io.github.rock.yichen.pay.core.port.PlanRepository;
import io.github.rock.yichen.pay.core.port.SubscriptionRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 存量订阅迁移到新价目（ADR 0047）。
 * <p>
 * 只改 {@code subscription.amount_minor} 与 {@code plan_price_id}：已出账单不重开、不按天折算、
 * 不动 {@code updated_at}（它是逾期宽限期的起点）。迁移对象用「商户 + 套餐编码 + 来源价目」
 * 定位，金额被人工改过且没有来源价目的订阅不会被命中。
 */
@Service
public class PlanPriceMigrationServiceImpl implements PlanPriceMigrationService {

    private static final Logger log = LoggerFactory.getLogger(PlanPriceMigrationServiceImpl.class);

    private static final int DEFAULT_LIMIT = 200;
    private static final int MAX_LIMIT = 1000;
    private static final int PRICE_SCAN_LIMIT = 200;

    private final PlanRepository plans;
    private final SubscriptionRepository subscriptions;
    private final PlanPriceMigrationRepository migrations;
    private final Clock clock;
    private final String defaultMerchantId;

    public PlanPriceMigrationServiceImpl(
            PlanRepository plans,
            SubscriptionRepository subscriptions,
            PlanPriceMigrationRepository migrations,
            Clock clock,
            @Value("${yichen.console.default-merchant-id:MRC-DEFAULT}") String defaultMerchantId) {
        this.plans = plans;
        this.subscriptions = subscriptions;
        this.migrations = migrations;
        this.clock = clock;
        this.defaultMerchantId = defaultMerchantId;
    }

    @Override
    @Transactional
    public MigrationResult migrate(String planId, MigrateCommand command, String scopeMerchantId) {
        // 请求体区间先于任何查库判定：越界与否不该取决于套餐是否存在（ADR 0189 / ADR 0192）
        int limit = requireLimit(command.limit());
        Plan plan = plans.findById(planId).orElseThrow(() -> new NoSuchElementException("套餐不存在: " + planId));
        String merchantId = plans.findMerchantId(planId).orElse(defaultMerchantId);
        BillingMerchantScope.requireOwned(merchantId, scopeMerchantId, "套餐", planId);

        if (!plan.usableForNewSubscription()) {
            throw new PlanPriceMigrationRejectedException("套餐已归档，不能迁移存量订阅: " + plan.code());
        }
        PlanPrice from = requireRetiredPrice(plan, command.fromPriceId());
        PlanPrice to = requireActivePrice(plan, command.toPriceId());
        if (from.id().equals(to.id())) {
            throw new PlanPriceMigrationRejectedException("来源价目与目标价目相同: " + plan.code());
        }
        if (!from.amount().currency().equals(to.amount().currency())) {
            throw new PlanPriceMigrationRejectedException("来源与目标价目币种不一致: " + plan.code());
        }

        Instant now = clock.instant();
        String migrationId = "PPM-" + UUID.randomUUID();
        List<Subscription> targets = subscriptions.findMigratable(
                merchantId, plan.code(), from.id(), from.amount().minorUnits(), limit);
        int migrated = 0;
        int skipped = 0;
        List<long[]> pendingItems = new java.util.ArrayList<>();
        List<String> pendingSubscriptionIds = new java.util.ArrayList<>();
        for (Subscription subscription : targets) {
            long previous = subscription.amount().minorUnits();
            try {
                subscription.reprice(to.amount());
                subscriptions.updatePrice(subscription, to.id());
            } catch (OptimisticLockConflictException e) {
                // 扫描到写回之间被其它动作改过，跳过让下一轮重新判定，不打断整批
                skipped++;
                log.info("迁移跳过并发冲突的订阅: subscriptionId={}", subscription.id());
                continue;
            }
            pendingSubscriptionIds.add(subscription.id());
            pendingItems.add(new long[] {previous, to.amount().minorUnits()});
            migrated++;
        }
        // 先落批次再落逐条台账：item 有指向批次的 FK
        migrations.insertBatch(migrationId, planId, from.id(), to.id(), merchantId, migrated, skipped, now);
        for (int i = 0; i < pendingSubscriptionIds.size(); i++) {
            long[] amounts = pendingItems.get(i);
            migrations.insertItem(
                    "PPMI-" + UUID.randomUUID(),
                    migrationId,
                    pendingSubscriptionIds.get(i),
                    amounts[0],
                    amounts[1],
                    now);
        }
        long remaining = subscriptions.countMigratable(
                merchantId, plan.code(), from.id(), from.amount().minorUnits());
        log.info(
                "价目迁移完成: planId={}, code={}, v{}→v{}, migrated={}, skipped={}, remaining={}",
                planId,
                plan.code(),
                from.versionNo(),
                to.versionNo(),
                migrated,
                skipped,
                remaining);
        return new MigrationResult(migrationId, planId, from.versionNo(), to.versionNo(), migrated, skipped, remaining);
    }

    @Override
    public List<MigrationBatchView> listMigrations(String planId, int limit, String scopeMerchantId) {
        String merchantId = plans.findMerchantId(planId).orElse(null);
        if (merchantId == null) {
            throw new NoSuchElementException("套餐不存在: " + planId);
        }
        BillingMerchantScope.requireOwned(merchantId, scopeMerchantId, "套餐", planId);
        return migrations.listByPlan(planId, limit).stream()
                .map(batch -> new MigrationBatchView(
                        batch.id(),
                        batch.planId(),
                        batch.fromPriceId(),
                        batch.toPriceId(),
                        batch.fromVersion(),
                        batch.toVersion(),
                        batch.merchantId(),
                        batch.migratedCount(),
                        batch.skippedCount(),
                        batch.createdAt()))
                .toList();
    }

    private PlanPrice requireRetiredPrice(Plan plan, String priceId) {
        if (priceId == null || priceId.isBlank()) {
            throw new PlanPriceMigrationRejectedException("必须指定来源价目: " + plan.code());
        }
        return plans.listPrices(plan.id(), PRICE_SCAN_LIMIT).stream()
                .filter(price -> price.id().equals(priceId))
                .findFirst()
                .filter(price -> price.status() == PlanPriceStatus.RETIRED)
                .orElseThrow(() -> new PlanPriceMigrationRejectedException("来源价目不存在于该套餐或仍在售: " + priceId));
    }

    private PlanPrice requireActivePrice(Plan plan, String priceId) {
        if (priceId == null || priceId.isBlank()) {
            throw new PlanPriceMigrationRejectedException("必须指定目标价目: " + plan.code());
        }
        PlanPrice active = plans.findActivePrice(plan.id())
                .orElseThrow(() -> new PlanPriceMigrationRejectedException("套餐缺少在售价目: " + plan.code()));
        if (!active.id().equals(priceId)) {
            throw new PlanPriceMigrationRejectedException("目标价目不是该套餐的在售价: " + priceId);
        }
        return active;
    }

    /**
     * 单批上限：省略取默认，给了就必须在 1..1000 内（ADR 0192）。
     *
     * <p>原来这里是 {@code clamp}——{@code 0} 被当成默认值、{@code 5000} 被截成 1000，返回 200。
     * 契约写的是 {@code minimum: 1, maximum: 1000}，钳制让「越界」看起来像「成功」，调用方
     * 无从知道自己拿到的是不是自己的批次大小。
     */
    private static int requireLimit(Integer limit) {
        if (limit == null) {
            return DEFAULT_LIMIT;
        }
        if (limit < 1 || limit > MAX_LIMIT) {
            throw new IllegalArgumentException("单批上限必须在 1.." + MAX_LIMIT + " 之间: " + limit);
        }
        return limit;
    }
}
