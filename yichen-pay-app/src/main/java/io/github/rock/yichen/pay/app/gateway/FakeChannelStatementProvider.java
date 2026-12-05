package io.github.rock.yichen.pay.app.gateway;

import io.github.rock.yichen.pay.app.infrastructure.persistence.JdbcChannelStatementRepository;
import io.github.rock.yichen.pay.core.port.ChannelStatementPort;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * 假渠道的资金流水。由 {@link FakePaymentGateway} 在支付/退款成功时写入，
 * 持久化到 channel_statement，进程重启后仍可参与对账。
 */
public class FakeChannelStatementProvider implements ChannelStatementPort {

    private static final String PROVIDER = "fake";

    private final JdbcChannelStatementRepository repository;

    public FakeChannelStatementProvider(JdbcChannelStatementRepository repository) {
        this.repository = Objects.requireNonNull(repository, "渠道流水仓储不能为空");
    }

    @Override
    public String provider() {
        return PROVIDER;
    }

    @Override
    public List<ChannelStatementRecord> fetch(Instant fromInclusive, Instant toExclusive) {
        return repository.findBetween(PROVIDER, fromInclusive, toExclusive);
    }

    /** 追加一条渠道流水，测试与演示用于模拟渠道单边账或金额差异。 */
    public void record(ChannelStatementRecord record) {
        repository.insertAll(PROVIDER, List.of(Objects.requireNonNull(record, "渠道流水不能为空")));
    }

    /** 清空假渠道流水，供测试与演示重置使用。 */
    public void clear() {
        repository.deleteAll(PROVIDER);
    }
}
