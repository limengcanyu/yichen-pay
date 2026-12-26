package io.github.rock.yichen.pay.app.console;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.rock.yichen.pay.app.audit.AuditLogRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;

/** {@link ConsoleAuditRecorder} 的枚举重载与失败隔离（ADR 0171）。 */
class ConsoleAuditRecorderTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-26T02:00:00Z"), ZoneOffset.UTC);

    @Test
    void enumOverloadWritesConstantName() {
        CapturingRepository repository = new CapturingRepository();
        ConsoleAuditRecorder recorder = new ConsoleAuditRecorder(repository, CLOCK);

        recorder.record(admin(), AuditAction.PLAN_CREATE, "PLAN", "PLAN-1", "MRC-1", "新建套餐");

        assertThat(repository.actions).containsExactly("PLAN_CREATE");
        assertThat(repository.targetTypes).containsExactly("PLAN");
    }

    @Test
    void enumOverloadKeepsTargetAndMerchant() {
        CapturingRepository repository = new CapturingRepository();
        ConsoleAuditRecorder recorder = new ConsoleAuditRecorder(repository, CLOCK);

        recorder.record(admin(), AuditAction.WEBHOOK_DELIVERY_RETRY, "OUTBOX_EVENT", "77", "MRC-9", "重投死信");

        assertThat(repository.targetIds).containsExactly("77");
        assertThat(repository.merchantIds).containsExactly("MRC-9");
    }

    @Test
    void detailLongerThanLimitIsTruncated() {
        CapturingRepository repository = new CapturingRepository();
        ConsoleAuditRecorder recorder = new ConsoleAuditRecorder(repository, CLOCK);

        recorder.record(admin(), AuditAction.PLAN_ARCHIVE, "PLAN", "PLAN-2", "", "R".repeat(800));

        assertThat(repository.details).containsExactly("R".repeat(500));
    }

    @Test
    void repositoryFailureDoesNotBreakMainFlow() {
        AuditLogRepository failing = new AuditLogRepository(null) {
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
        ConsoleAuditRecorder recorder = new ConsoleAuditRecorder(failing, CLOCK);

        // 审计写失败只记日志：主流程已经成功，不能因为留痕失败把成功改判成失败
        recorder.record(admin(), AuditAction.SETTLEMENT_SETTLE, "SETTLEMENT", "ST-1", "", "出账");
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
