package io.github.rock.yichen.pay.core.port;

import io.github.rock.yichen.pay.core.billing.Plan;
import io.github.rock.yichen.pay.core.billing.PlanPrice;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** 套餐聚合持久化端口。价目版本见 ADR 0046。 */
public interface PlanRepository {

    Optional<Plan> findById(String id);

    /** 商户内按编码查询，用于按套餐创建订阅。 */
    Optional<Plan> findByMerchantAndCode(String merchantId, String code);

    /**
     * 按商户列出套餐，创建时间倒序；{@code merchantId} 为空时返回全平台。
     * <p>
     * 返回带归属与在售价的投影，避免列表逐行回查。
     */
    List<OwnedPlan> list(String merchantId, int limit);

    /**
     * 插入套餐并写入归属商户。{@code (merchant_id, code)} 冲突时返回 false，不抛异常。
     */
    boolean insert(Plan plan, String merchantId);

    /** 带版本条件更新，版本不匹配时抛 {@code OptimisticLockConflictException}。 */
    void update(Plan plan);

    /** 查询套餐归属商户。 */
    Optional<String> findMerchantId(String planId);

    /** 当前在售价目；没有在售价时返回空（仅可能出现在数据异常时）。 */
    Optional<PlanPrice> findActivePrice(String planId);

    /** 列出价目历史，按版本号倒序。 */
    List<PlanPrice> listPrices(String planId, int limit);

    /** 插入价目；{@code (plan_id, version_no)} 与唯一在售价冲突时抛 {@code OptimisticLockConflictException}。 */
    void insertPrice(PlanPrice price);

    /** 把在售价退役；已被并发退役时抛 {@code OptimisticLockConflictException}。 */
    void retirePrice(String priceId, Instant retiredAt);

    /** 下一个价目版本号：没有价目时为 1。 */
    int nextPriceVersion(String planId);

    /** 套餐、归属商户与在售价目。{@code activePrice} 可能为空。 */
    record OwnedPlan(Plan plan, String merchantId, PlanPrice activePrice) {}
}
