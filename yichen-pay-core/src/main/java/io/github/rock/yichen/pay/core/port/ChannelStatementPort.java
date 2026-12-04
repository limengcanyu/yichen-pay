package io.github.rock.yichen.pay.core.port;

import java.time.Instant;
import java.util.List;

/**
 * 渠道资金流水端口。对账时按时间窗口拉取渠道侧的成功流水。
 * <p>
 * 只读取，不写渠道；真实渠道通过账单文件或余额流水接口实现。
 */
public interface ChannelStatementPort {

    /** 渠道唯一标识，如 stripe。 */
    String provider();

    /** 拉取 [fromInclusive, toExclusive) 内的渠道流水。 */
    List<ChannelStatementRecord> fetch(Instant fromInclusive, Instant toExclusive);

    enum Kind {
        PAYMENT, REFUND
    }

    /**
     * 一条渠道流水。{@code bizNo} 使用渠道侧交易号，与本地渠道交易号对应。
     */
    record ChannelStatementRecord(Kind kind, String bizNo, long amountMinor, String currency,
                                  String status, Instant occurredAt) {

        public ChannelStatementRecord {
            if (kind == null) {
                throw new IllegalArgumentException("流水类型不能为空");
            }
            if (bizNo == null || bizNo.isBlank()) {
                throw new IllegalArgumentException("渠道交易号不能为空");
            }
            if (amountMinor <= 0) {
                throw new IllegalArgumentException("流水金额必须大于 0");
            }
            if (currency == null || currency.isBlank()) {
                throw new IllegalArgumentException("币种不能为空");
            }
            if (status == null || status.isBlank()) {
                throw new IllegalArgumentException("流水状态不能为空");
            }
            if (occurredAt == null) {
                throw new IllegalArgumentException("流水时间不能为空");
            }
        }
    }
}
