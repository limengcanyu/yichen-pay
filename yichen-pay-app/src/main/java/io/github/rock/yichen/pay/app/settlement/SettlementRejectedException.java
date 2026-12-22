package io.github.rock.yichen.pay.app.settlement;

/**
 * 结算批次被业务规则拒绝（409）：区间内凭证已被占用、区间内无可结算凭证、凭证条数过多等。
 *
 * <p>用 409 而不是 400：请求本身合法，是当前账本状态不允许这次生成或迁移。调用方要么改区间，
 * 要么先作废占用的批次（ADR 0092 决策 2）。</p>
 */
public class SettlementRejectedException extends RuntimeException {

    public SettlementRejectedException(String message) {
        super(message);
    }
}
