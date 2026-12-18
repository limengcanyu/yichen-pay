package io.github.rock.yichen.pay.app.billing;

import java.time.Instant;
import java.util.List;

/** 套餐用例：主数据维护与按套餐创建订阅（ADR 0043）。不含改价与归档入口。 */
public interface PlanApplicationService {

    /**
     * 创建套餐。
     *
     * @param merchantId 归属商户；为空时落到默认商户
     * @throws PlanDuplicateException 同一商户内编码已存在
     */
    String createPlan(CreatePlanCommand command, String merchantId);

    /** 查询套餐；{@code scopeMerchantId} 非空时不属于该商户按不存在处理。 */
    PlanDetail queryPlan(String id, String scopeMerchantId);

    /** 列出套餐；{@code scopeMerchantId} 为空表示全平台。 */
    List<PlanDetail> listPlans(String scopeMerchantId, int limit);

    /** 归档套餐：归档后不能再建新订阅，越权与不存在统一按不存在处理。 */
    PlanDetail archivePlan(String planId, String scopeMerchantId);

    /**
     * 按套餐创建订阅：账期与金额由套餐推导，创建后为 {@code TRIALING}。
     *
     * @param merchantId      请求上下文中的商户，用于定位套餐
     * @param scopeMerchantId 调用方被限制的商户，非空时套餐必须属于它
     * @throws PlanNotUsableException 套餐已归档
     */
    String createSubscriptionFromPlan(
            CreateSubscriptionFromPlanCommand command, String merchantId, String scopeMerchantId);

    /** {@code trialDays} 为空时按 14 天。 */
    record CreatePlanCommand(
            String code, String name, long amountMinor, String currency, int periodDays, Integer trialDays) {}

    /** {@code startAt} 为空时取当前时刻。 */
    record CreateSubscriptionFromPlanCommand(String customerId, String planCode, Instant startAt) {}

    record PlanDetail(
            String id,
            String merchantId,
            String code,
            String name,
            long amountMinor,
            String currency,
            int periodDays,
            int trialDays,
            String status,
            Instant createdAt,
            Instant updatedAt) {}
}
