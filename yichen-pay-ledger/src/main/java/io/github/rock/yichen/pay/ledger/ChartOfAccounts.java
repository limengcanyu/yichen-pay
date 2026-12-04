package io.github.rock.yichen.pay.ledger;

import io.github.rock.yichen.pay.core.port.LedgerPort;

/**
 * 科目表。编码沿用常见的资产/负债段位，便于后续扩展。
 */
public final class ChartOfAccounts {

    /** 渠道应收：资产类，余额增加记借方。 */
    public static final LedgerAccount CHANNEL_RECEIVABLE =
            new LedgerAccount("1101", "渠道应收", LedgerPort.Direction.DEBIT);

    /** 商户待结算：负债类，余额增加记贷方。 */
    public static final LedgerAccount MERCHANT_PAYABLE =
            new LedgerAccount("2201", "商户待结算", LedgerPort.Direction.CREDIT);

    private ChartOfAccounts() {
    }
}
