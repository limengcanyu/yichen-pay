package io.github.rock.yichen.pay.app;

import io.github.rock.yichen.pay.core.money.Money;
import java.time.Instant;
import java.util.Map;

/**
 * 支付用例入口。M1 提供实现。
 */
public interface PaymentApplicationService {

    /** 创建支付单，返回支付单号。幂等键冲突时返回已存在的支付单号。 */
    default String createPayment(CreatePaymentCommand command) {
        return createPayment(command, null);
    }

    /**
     * 创建支付单并关联账单，返回支付单号。
     *
     * @param invoiceId 账单号，普通支付单为空；用于账单侧回写与在途单唯一约束
     */
    String createPayment(CreatePaymentCommand command, String invoiceId);

    /**
     * 用订阅已保存的支付方式直接扣款（免密），返回支付单号。
     * <p>
     * 渠道拒付时支付单落 {@code FAILED} 并照常返回单号，由调用方按重试策略决定是否再扣；
     * 账单已有在途单时直接返回该单号，不重复扣款。
     *
     * @throws io.github.rock.yichen.pay.core.port.ChannelException 渠道故障或结果未知
     */
    String chargeInvoice(ChargeCommand command);

    /**
     * 收口「结果未知」的扣款单：用原支付方式与原幂等键重放一次渠道调用，拿到确定结果后
     * 走正常回写路径（成功回写账单、失败落 {@code FAILED}）。重放不重复扣款，语义见 ADR 0035。
     *
     * @return 收口结果；单已不是 {@code PAYING} 时按当前状态返回，历史单缺支付方式时返回
     *         {@link SettlementOutcome#UNRESOLVABLE}
     */
    SettlementOutcome settleUnknownCharge(String paymentOrderId);

    /**
     * 只读回查收口：按渠道记录的关联单号反查扣款结果，不发起扣款、不需要幂等键。
     * <p>
     * 用于重放窗口外与缺支付方式的历史单（ADR 0036）；渠道不支持回查或查不到记录时返回
     * {@link SettlementOutcome#STILL_UNKNOWN}，不会把「未知」判成失败。
     */
    SettlementOutcome recoverUnknownCharge(String paymentOrderId);

    /** 发起退款，返回退款单号。 */
    String refund(RefundCommand command);

    /**
     * 手动重放一张卡在 {@code PROCESSING} 的退款单（ADR 0117）：按原退款单号调渠道，
     * 渠道幂等保证不会重复退款；不设「必须超处理超时」的门槛——手动重放的意义就是不等补偿任务。
     *
     * @param scopeMerchantId 非空时校验退款单归属，跨商户按不存在处理
     * @return 重放结果；单已不是 {@code PROCESSING}（终态）时返回 {@link RefundReplayOutcome#SKIPPED}
     */
    RefundReplayOutcome replayRefund(String refundId, String scopeMerchantId);

    /** 处理渠道异步通知，重复通知需幂等。 */
    void handleNotification(String provider, String rawBody, Map<String, String> headers);

    /** 查询支付单详情（不限制商户，供内部与后台使用）。 */
    PaymentDetail queryPayment(String paymentOrderId);

    /**
     * 关闭未支付的支付单（ADR 0083）。
     * <p>
     * 只处理 {@code CREATED} / {@code PAYING}：先在渠道侧取消，成功后才落本地 {@code CLOSED}；
     * {@code FAILED} / {@code CLOSED} 幂等返回当前单；已支付或退款中抛
     * {@link io.github.rock.yichen.pay.app.payment.PaymentCloseRejectedException}。
     *
     * @param merchantId 商户范围，为空表示不限制（平台密钥或开放模式）
     */
    PaymentDetail closePayment(String merchantId, String paymentOrderId);

    /** 按商户查询支付单详情，跨商户按不存在处理。 */
    PaymentDetail queryPayment(String merchantId, String paymentOrderId);

    /**
     * 免密扣款命令。{@code merchantOrderNo} 取账单号，{@code idempotencyKey} 由调用方按
     * 账单与尝试序号拼装（如 {@code PAY-<账单号>-A2}），保证同一尝试重放不重复扣款。
     */
    record ChargeCommand(
            String merchantOrderNo,
            String invoiceId,
            String provider,
            String token,
            Money amount,
            String idempotencyKey,
            String paymentMethodId) {}

    /** merchantId 为空时归入默认商户，兼容未开启多商户的调用方。 */
    record CreatePaymentCommand(
            String merchantId, String merchantOrderNo, Money amount, String subject, String idempotencyKey) {}

    /** merchantId 非空时校验支付单归属，跨商户按不存在处理。 */
    record RefundCommand(
            String merchantId, String paymentOrderId, Money amount, String idempotencyKey, String reason) {}

    /** 结果未知扣款单的收口结果。 */
    enum SettlementOutcome {
        /** 重放得到成功结果，账单已回写。 */
        SUCCEEDED,
        /** 重放得到失败结果，支付单已落 {@code FAILED}。 */
        FAILED,
        /** 重放仍未知，单保持 {@code PAYING}，下一轮再试。 */
        STILL_UNKNOWN,
        /** 不是扣款单、已不是 {@code PAYING}，或缺少支付方式无法安全重放。 */
        SKIPPED,
        /** 缺支付方式等历史数据，无法重放，需要人工核对。 */
        UNRESOLVABLE
    }

    /** 退款卡单手动重放的结果。 */
    enum RefundReplayOutcome {
        /** 渠道确认退款成功，退款单已落 {@code SUCCEEDED}，账本与事件同事务补齐。 */
        SUCCEEDED,
        /** 渠道给出失败结果或拒绝退款，退款单已落 {@code FAILED}，支付单已撤销退款。 */
        FAILED,
        /** 渠道仍无定论（可重试异常），单保持 {@code PROCESSING}，等补偿任务或下次手动重放。 */
        STILL_PROCESSING,
        /** 单已不是 {@code PROCESSING}，重放无意义。 */
        SKIPPED
    }

    record PaymentDetail(
            String id,
            String merchantOrderNo,
            long amountMinor,
            String currency,
            String status,
            String provider,
            String channelTradeNo,
            long refundedMinor,
            Instant createdAt,
            Instant updatedAt) {}
}
