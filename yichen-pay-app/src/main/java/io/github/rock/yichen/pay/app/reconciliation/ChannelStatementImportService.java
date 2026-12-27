package io.github.rock.yichen.pay.app.reconciliation;

import io.github.rock.yichen.pay.app.infrastructure.persistence.JdbcChannelStatementRepository;
import io.github.rock.yichen.pay.app.support.ColumnWidths;
import io.github.rock.yichen.pay.core.port.ChannelStatementPort.ChannelStatementRecord;
import io.github.rock.yichen.pay.core.port.ChannelStatementPort.Kind;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 渠道流水导入。真实渠道账单或人工核对结果通过该入口落库，随后参与日终对账。
 * <p>
 * 以 (provider, kind, bizNo) 幂等：重复导入同一笔流水不会产生重复记录。
 */
@Service
public class ChannelStatementImportService {

    private final JdbcChannelStatementRepository repository;
    /** 导入请求未指定渠道时使用的默认渠道。 */
    private final String defaultProvider;

    public ChannelStatementImportService(
            JdbcChannelStatementRepository repository,
            @Value("${yichen.reconciliation.provider:${yichen.gateway:fake}}") String defaultProvider) {
        this.repository = repository;
        this.defaultProvider = defaultProvider;
    }

    @Transactional
    public ImportResult importStatements(String provider, List<StatementInput> inputs) {
        String resolvedProvider = provider == null || provider.isBlank() ? defaultProvider : provider.trim();
        Objects.requireNonNull(inputs, "流水列表不能为空");
        List<ChannelStatementRecord> records = inputs.stream()
                .map(input -> Objects.requireNonNull(input, "流水项不能为空").toRecord())
                .toList();
        int imported = repository.insertAll(resolvedProvider, records);
        return new ImportResult(resolvedProvider, imported, records.size() - imported);
    }

    public record StatementInput(
            String kind, String bizNo, Long amountMinor, String currency, String status, Instant occurredAt) {

        ChannelStatementRecord toRecord() {
            return new ChannelStatementRecord(
                    parseKind(kind),
                    ColumnWidths.requireWithin(ColumnWidths.STATEMENT_BIZ_NO, bizNo),
                    requireAmount(amountMinor),
                    currency,
                    status,
                    occurredAt);
        }

        private static Kind parseKind(String raw) {
            if (raw == null || raw.isBlank()) {
                throw new IllegalArgumentException("流水类型不能为空");
            }
            try {
                return Kind.valueOf(raw.trim().toUpperCase());
            } catch (IllegalArgumentException ex) {
                throw new IllegalArgumentException("未知流水类型: " + raw);
            }
        }

        private static long requireAmount(Long amount) {
            if (amount == null) {
                throw new IllegalArgumentException("流水金额不能为空");
            }
            return amount;
        }
    }

    public record ImportResult(String provider, int imported, int skipped) {}
}
