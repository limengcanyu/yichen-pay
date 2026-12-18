package io.github.rock.yichen.pay.core.port;

import io.github.rock.yichen.pay.core.billing.Plan;
import java.util.List;
import java.util.Optional;

/** 套餐聚合持久化端口。 */
public interface PlanRepository {

    Optional<Plan> findById(String id);

    /** 商户内按编码查询，用于按套餐创建订阅。 */
    Optional<Plan> findByMerchantAndCode(String merchantId, String code);

    /**
     * 按商户列出套餐，创建时间倒序；{@code merchantId} 为空时返回全平台。
     * <p>
     * 返回带归属的投影，避免列表逐行回查商户。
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

    /** 套餐与其归属商户。 */
    record OwnedPlan(Plan plan, String merchantId) {}
}
