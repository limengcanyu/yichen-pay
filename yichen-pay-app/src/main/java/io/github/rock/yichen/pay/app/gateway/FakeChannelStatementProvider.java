package io.github.rock.yichen.pay.app.gateway;

import io.github.rock.yichen.pay.core.port.ChannelStatementPort;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 假渠道的资金流水。由 {@link FakePaymentGateway} 在支付/退款成功时写入，内存态，进程重启即清空。
 */
public class FakeChannelStatementProvider implements ChannelStatementPort {

    private final List<ChannelStatementRecord> records = new CopyOnWriteArrayList<>();

    @Override
    public String provider() {
        return "fake";
    }

    @Override
    public List<ChannelStatementRecord> fetch(Instant fromInclusive, Instant toExclusive) {
        return records.stream()
                .filter(record -> !record.occurredAt().isBefore(fromInclusive)
                        && record.occurredAt().isBefore(toExclusive))
                .toList();
    }

    /** 追加一条渠道流水，测试与演示用于模拟渠道单边账或金额差异。 */
    public void record(ChannelStatementRecord record) {
        records.add(Objects.requireNonNull(record, "渠道流水不能为空"));
    }

    public void clear() {
        records.clear();
    }
}
