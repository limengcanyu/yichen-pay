package io.github.rock.yichen.pay.app.billing;

import java.util.Arrays;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 把扣款尝试的投影字段折算成一个停滞原因（ADR 0060）。
 *
 * <p>入参全部是 {@code ConsoleQueryRepository} 已经查得到的标量，这里只做优先级折叠，
 * 不查库、不判断渠道异常；判定顺序与 {@link SubscriptionChargeJob#runAt} 的短路顺序一致。
 */
@Component
public class ChargeStallReasonResolver {

    /** 重试阶梯长度即「失败次数超过它就算耗尽」，与扣款任务共用同一配置键。 */
    private final List<Integer> retryStages;

    public ChargeStallReasonResolver(
            @Value("${yichen.billing.charge.retry-delays-days:1,3,5,7}") String retryDelaysDays) {
        this.retryStages = parseStages(retryDelaysDays);
    }

    /**
     * @param invoiceStatus 账单状态，非 {@code OPEN} 不需要归因
     * @param subscriptionStatus 订阅状态
     * @param failedAttempts 该账单累计失败次数
     * @param inFlightAttempts 该账单在途（{@code PAYING}）单数
     * @param hasPaymentMethod 订阅是否有 {@code ACTIVE} 支付方式
     * @return 原因枚举名，或 {@code null} 表示无需归因
     */
    public String resolve(
            String invoiceStatus,
            String subscriptionStatus,
            int failedAttempts,
            int inFlightAttempts,
            boolean hasPaymentMethod) {
        if (!"OPEN".equals(invoiceStatus) || "CANCELED".equals(subscriptionStatus)) {
            return null;
        }
        // 与 ADR 0058 一致：暂停判断排在阶梯之前，暂停期间运营只需决定是否恢复
        if ("PAUSED".equals(subscriptionStatus)) {
            return ChargeStallReason.PAUSED.name();
        }
        if (inFlightAttempts > 0) {
            return ChargeStallReason.IN_FLIGHT.name();
        }
        if (!hasPaymentMethod) {
            return ChargeStallReason.NO_PAYMENT_METHOD.name();
        }
        if (failedAttempts > retryStages.size()) {
            return ChargeStallReason.EXHAUSTED.name();
        }
        return failedAttempts > 0 ? ChargeStallReason.RETRY_WAIT.name() : null;
    }

    /** 解析并校验阶梯配置：正整数、去空项，与扣款任务共用，避免两处各写一份。 */
    public static List<Integer> parseStages(String raw) {
        List<Integer> parsed = Arrays.stream(raw.split(","))
                .map(String::trim)
                .filter(item -> !item.isEmpty())
                .map(Integer::valueOf)
                .filter(days -> days > 0)
                .toList();
        if (parsed.isEmpty()) {
            throw new IllegalArgumentException("扣款重试间隔配置不能为空: " + raw);
        }
        return parsed;
    }
}
