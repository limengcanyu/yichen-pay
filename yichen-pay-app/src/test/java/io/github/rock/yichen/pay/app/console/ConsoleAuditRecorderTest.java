package io.github.rock.yichen.pay.app.console;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.rock.yichen.pay.app.audit.AuditLogRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;

/** {@link ConsoleAuditRecorder} 的枚举重载、列宽收敛与失败隔离（ADR 0171 / 0172）。 */
class ConsoleAuditRecorderTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-26T02:00:00Z"), ZoneOffset.UTC);

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();

    @Test
    void enumOverloadWritesConstantName() {
        CapturingRepository repository = new CapturingRepository();
        ConsoleAuditRecorder recorder = recorder(repository);

        recorder.record(admin(), AuditAction.PLAN_CREATE, "PLAN", "PLAN-1", "MRC-1", "新建套餐");

        assertThat(repository.actions).containsExactly("PLAN_CREATE");
        assertThat(repository.targetTypes).containsExactly("PLAN");
    }

    @Test
    void enumOverloadKeepsTargetAndMerchant() {
        CapturingRepository repository = new CapturingRepository();
        ConsoleAuditRecorder recorder = recorder(repository);

        recorder.record(admin(), AuditAction.WEBHOOK_DELIVERY_RETRY, "OUTBOX_EVENT", "77", "MRC-9", "重投死信");

        assertThat(repository.targetIds).containsExactly("77");
        assertThat(repository.merchantIds).containsExactly("MRC-9");
    }

    @Test
    void detailLongerThanLimitIsTruncated() {
        CapturingRepository repository = new CapturingRepository();
        ConsoleAuditRecorder recorder = recorder(repository);

        recorder.record(admin(), AuditAction.PLAN_ARCHIVE, "PLAN", "PLAN-2", "", "R".repeat(800));

        assertThat(repository.details).containsExactly("R".repeat(ConsoleAuditRecorder.DETAIL_MAX));
        assertThat(truncated("detail")).isEqualTo(1.0);
    }

    @Test
    void targetTypeAtColumnWidthIsKeptIntact() {
        CapturingRepository repository = new CapturingRepository();
        ConsoleAuditRecorder recorder = recorder(repository);
        // 顶格值是真实存在的：SETTLEMENT_MONTH_STATEMENT_BATCH 正好 32 字符（ADR 0172）
        String widest = "SETTLEMENT_MONTH_STATEMENT_BATCH";

        recorder.record(admin(), AuditAction.WEBHOOK_DELIVERY_RETRY, widest, "1", "", "顶格");

        assertThat(repository.targetTypes).containsExactly(widest);
        assertThat(meters.find("yichen.audit.truncated").counters()).isEmpty();
    }

    @Test
    void targetTypeBeyondColumnWidthIsTruncatedInsteadOfLosingAudit() {
        CapturingRepository repository = new CapturingRepository();
        ConsoleAuditRecorder recorder = recorder(repository);

        recorder.record(
                admin(), AuditAction.WEBHOOK_DELIVERY_RETRY, "SETTLEMENT_MONTH_STATEMENT_BATCH_X", "1", "", "超一格");

        // 关键：截断后仍然落库，不能让数据库抛 value too long 把整条审计吞掉
        assertThat(repository.targetTypes).containsExactly("SETTLEMENT_MONTH_STATEMENT_BATCH");
        assertThat(truncated("target_type")).isEqualTo(1.0);
    }

    @Test
    void repositoryFailureIsCounted() {
        ConsoleAuditRecorder recorder = recorder(failingRepository());

        recorder.record(admin(), AuditAction.SETTLEMENT_SETTLE, "SETTLEMENT", "ST-1", "", "出账");

        assertThat(meters.get("yichen.audit.write_failed").counter().count()).isEqualTo(1.0);
    }

    @Test
    void repositoryFailureDoesNotBreakMainFlow() {
        // 审计写失败只记日志：主流程已经成功，不能因为留痕失败把成功改判成失败
        recorder(failingRepository()).record(admin(), AuditAction.SETTLEMENT_SETTLE, "SETTLEMENT", "ST-1", "", "出账");
    }

    private ConsoleAuditRecorder recorder(AuditLogRepository repository) {
        return new ConsoleAuditRecorder(repository, CLOCK, meters);
    }

    private double truncated(String column) {
        return meters.get("yichen.audit.truncated")
                .tag("column", column)
                .counter()
                .count();
    }

    private static AuditLogRepository failingRepository() {
        return new AuditLogRepository(null) {
            @Override
            public void insert(
                    String actor,
                    String action,
                    String targetType,
                    String targetId,
                    String merchantId,
                    String detail,
                    Instant createdAt) {
                throw new IllegalStateException("数据库不可用");
            }
        };
    }

    private static UsernamePasswordAuthenticationToken admin() {
        return UsernamePasswordAuthenticationToken.authenticated("admin", "n/a", List.of());
    }

    private static final class CapturingRepository extends AuditLogRepository {
        private final List<String> actions = new ArrayList<>();
        private final List<String> targetTypes = new ArrayList<>();
        private final List<String> targetIds = new ArrayList<>();
        private final List<String> merchantIds = new ArrayList<>();
        private final List<String> details = new ArrayList<>();

        private CapturingRepository() {
            super(null);
        }

        @Override
        public void insert(
                String actor,
                String action,
                String targetType,
                String targetId,
                String merchantId,
                String detail,
                Instant createdAt) {
            actions.add(action);
            targetTypes.add(targetType);
            targetIds.add(targetId);
            merchantIds.add(merchantId);
            details.add(detail);
        }
    }
}
