package io.github.rock.yichen.pay.app.billing;

/** 该笔扣款尝试当前不允许手动重扣（非失败状态、订阅已取消或缺少有效支付方式）。 */
public class ChargeNotRetryableException extends RuntimeException {

    public ChargeNotRetryableException(String message) {
        super(message);
    }
}
