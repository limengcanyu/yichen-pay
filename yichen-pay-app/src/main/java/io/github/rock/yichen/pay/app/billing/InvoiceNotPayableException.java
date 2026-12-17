package io.github.rock.yichen.pay.app.billing;

/** 账单当前状态不允许发起收款（例如尚未出账或已支付、已作废）。 */
public class InvoiceNotPayableException extends RuntimeException {

    public InvoiceNotPayableException(String invoiceId, String status) {
        super("账单当前状态不可收款: " + invoiceId + " (" + status + ")");
    }
}
