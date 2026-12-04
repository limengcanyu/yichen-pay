package io.github.rock.yichen.pay.ledger;

import io.github.rock.yichen.pay.core.port.LedgerPort;

/**
 * 账本账户。normalBalance 表示余额增加的方向，资产类通常为借方，负债与权益类为贷方。
 */
public record LedgerAccount(String code, String name, LedgerPort.Direction normalBalance) {

    public LedgerAccount {
        if (code == null || code.isBlank()) {
            throw new IllegalArgumentException("账户编码不能为空");
        }
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("账户名称不能为空");
        }
        if (normalBalance == null) {
            throw new IllegalArgumentException("正常余额方向不能为空");
        }
    }
}
