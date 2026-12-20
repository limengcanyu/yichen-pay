package io.github.rock.yichen.pay.app.billing;

/**
 * 扣款停滞原因（ADR 0060）：一张仍需收款的账单为什么停在原地。
 *
 * <p>只服务展示与运营判断，不参与扣款任务的实际决策——任务仍是权威。
 */
public enum ChargeStallReason {
    /** 订阅暂停，扣款被冻结（ADR 0058）。 */
    PAUSED,
    /** 有在途扣款单（{@code PAYING}），等对账收口。 */
    IN_FLIGHT,
    /** 订阅没有 {@code ACTIVE} 支付方式。 */
    NO_PAYMENT_METHOD,
    /** 失败次数超过重试阶梯长度，已停止自动重试。 */
    EXHAUSTED,
    /** 还在阶梯等待期，任务会自动重试。 */
    RETRY_WAIT
}
