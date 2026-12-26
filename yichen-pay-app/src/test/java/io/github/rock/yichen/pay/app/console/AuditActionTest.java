package io.github.rock.yichen.pay.app.console;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

/** {@link AuditAction} 的取值集合与命名形状（ADR 0171）。 */
class AuditActionTest {

    @Test
    void declaresFortyTwoActions() {
        // 42 是 ADR 0171 收敛时的真实动作数：改这个是刻意的决定，不是顺手加一个常量
        assertThat(AuditAction.values()).hasSize(42);
    }

    @Test
    void everyNameMatchesTheFrontendAndContractShape() {
        for (AuditAction action : AuditAction.values()) {
            assertThat(action.name()).matches("^[A-Z][A-Z0-9_]*$");
        }
    }

    @Test
    void everyNameFitsTheActionColumn() {
        // action 列是 VARCHAR(64)，超长会让数据库抛 value too long、整条审计被 catch 吞掉（ADR 0172）
        for (AuditAction action : AuditAction.values()) {
            assertThat(action.name().length()).isLessThanOrEqualTo(ConsoleAuditRecorder.ACTION_MAX);
        }
    }

    @Test
    void valueOfResolvesEveryWrittenName() {
        for (AuditAction action : AuditAction.values()) {
            assertThat(AuditAction.valueOf(action.name())).isEqualTo(action);
        }
    }

    @Test
    void manualReviewMarkCoversBothOrderKinds() {
        // 这个动作按单据类型分叉资源，是 check_audit_actions.py 的两条白名单之一
        assertThat(AuditAction.MANUAL_REVIEW_MARK).isNotNull();
        assertThat(AuditAction.MANUAL_REVIEW_REVOKE).isNotNull();
    }

    @Test
    void namesAreDistinct() {
        List<String> names = Arrays.stream(AuditAction.values()).map(Enum::name).toList();
        assertThat(names).doesNotHaveDuplicates();
    }
}
