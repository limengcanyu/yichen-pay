package io.github.rock.yichen.pay.app.billing;

import io.github.rock.yichen.pay.core.billing.BillingPeriod;
import java.time.Instant;
import java.util.List;

/** 套餐用例：主数据维护、价目版本（ADR 0046）与按套餐创建订阅。 */
public interface PlanApplicationService {

    /**
     * 创建套餐，同时写入 v1 在售价目。
     *
     * @param merchantId 归属商户；为空时落到默认商户
     * @throws PlanDuplicateException 同一商户内编码已存在
     */
    String createPlan(CreatePlanCommand command, String merchantId);

    /** 查询套餐；{@code scopeMerchantId} 非空时不属于该商户按不存在处理。 */
    PlanDetail queryPlan(String id, String scopeMerchantId);

    /** 列出套餐；{@code scopeMerchantId} 为空表示全平台。 */
    List<PlanDetail> listPlans(String scopeMerchantId, int limit);

    /** 归档套餐：归档后不能再建新订阅、不能再改价，越权与不存在统一按不存在处理。 */
    PlanDetail archivePlan(String planId, String scopeMerchantId);

    /**
     * 改价：退役当前在售价、插入新版本并同步套餐投影，三步在同一事务内完成。
     * <p>
     * 不动存量订阅：续费出账按订阅金额快照（ADR 0046）。
     *
     * @throws PlanRepriceRejectedException 套餐已归档、币种变更或新价与当前价相同
     */
    PlanDetail addPrice(String planId, AddPriceCommand command, String scopeMerchantId);

    /** 列出价目历史，版本号倒序；越权与不存在统一按不存在处理。 */
    List<PlanPriceDetail> listPrices(String planId, int limit, String scopeMerchantId);

    /**
     * 按套餐创建订阅：账期与金额由在售价目推导，创建后为 {@code TRIALING}。
     *
     * @param merchantId      请求上下文中的商户，用于定位套餐
     * @param scopeMerchantId 调用方被限制的商户，非空时套餐必须属于它
     * @throws PlanNotUsableException 套餐已归档
     */
    String createSubscriptionFromPlan(
            CreateSubscriptionFromPlanCommand command, String merchantId, String scopeMerchantId);

    /**
     * 创建套餐的命令。
     *
     * @param period     账期规则：{@code DAY} 按天数、{@code MONTH} 按自然月（ADR 0049）
     * @param trialDays  为空时按 14 天
     */
    record CreatePlanCommand(
            String code, String name, long amountMinor, String currency, BillingPeriod period, Integer trialDays) {

        /** 兼容只描述等长天数的调用方。 */
        public CreatePlanCommand(
                String code, String name, long amountMinor, String currency, int periodDays, Integer trialDays) {
            this(code, name, amountMinor, currency, BillingPeriod.days(periodDays), trialDays);
        }
    }

    /** {@code startAt} 为空时取当前时刻。 */
    record CreateSubscriptionFromPlanCommand(String customerId, String planCode, Instant startAt) {}

    /** {@code effectiveFrom} 为空时取当前时刻；只作记录，不影响存量订阅。 */
    record AddPriceCommand(long amountMinor, String currency, Instant effectiveFrom) {}

    record PlanDetail(
            String id,
            String merchantId,
            String code,
            String name,
            long amountMinor,
            String currency,
            String periodUnit,
            int periodLength,
            int trialDays,
            String status,
            String priceId,
            Integer priceVersion,
            Instant priceEffectiveFrom,
            Instant createdAt,
            Instant updatedAt) {}

    record PlanPriceDetail(
            String id,
            String planId,
            int versionNo,
            long amountMinor,
            String currency,
            Instant effectiveFrom,
            String status,
            Instant retiredAt,
            Instant createdAt) {}
}
