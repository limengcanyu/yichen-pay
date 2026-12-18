package io.github.rock.yichen.pay.app.billing;

/**
 * 账单还有在途支付单时拒绝作废。
 * <p>
 * 回调回写对非 {@code OPEN} 账单是静默跳过，先作废再扣款会让资金与应收脱钩，所以要求先让在途单落定。
 */
public class InvoiceVoidRejectedException extends RuntimeException {

    public InvoiceVoidRejectedException(String invoiceId, String paymentOrderId, String status) {
        super("账单存在在途支付单，先处理后再作废: " + invoiceId + " (支付单 " + paymentOrderId + " 状态 " + status + ")");
    }
}
