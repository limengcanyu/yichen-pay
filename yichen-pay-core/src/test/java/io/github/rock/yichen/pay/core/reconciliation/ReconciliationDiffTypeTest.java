package io.github.rock.yichen.pay.core.reconciliation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ReconciliationDiffTypeTest {

    @Test
    @DisplayName("五个取值与数据库 diff_type 列口径一致")
    void valuesMatchColumnLiteral() {
        Set<String> names =
                Arrays.stream(ReconciliationDiffType.values()).map(Enum::name).collect(Collectors.toSet());
        assertEquals(Set.of("MATCHED", "LOCAL_ONLY", "CHANNEL_ONLY", "AMOUNT_MISMATCH", "STATUS_MISMATCH"), names);
    }

    @Test
    @DisplayName("DIFFS 恰好是除 MATCHED 之外的四个类别")
    void diffsExcludesMatched() {
        assertEquals(4, ReconciliationDiffType.DIFFS.size());
        assertFalse(ReconciliationDiffType.DIFFS.contains(ReconciliationDiffType.MATCHED));
        for (ReconciliationDiffType type : ReconciliationDiffType.values()) {
            assertEquals(type != ReconciliationDiffType.MATCHED, ReconciliationDiffType.DIFFS.contains(type));
        }
    }

    @Test
    @DisplayName("name() 与契约里的字面量写法一致，不被 toString 覆盖改写")
    void nameIsStable() {
        assertEquals("MATCHED", ReconciliationDiffType.MATCHED.name());
        assertEquals("LOCAL_ONLY", ReconciliationDiffType.LOCAL_ONLY.name());
        assertEquals("CHANNEL_ONLY", ReconciliationDiffType.CHANNEL_ONLY.name());
        assertEquals("AMOUNT_MISMATCH", ReconciliationDiffType.AMOUNT_MISMATCH.name());
        assertEquals("STATUS_MISMATCH", ReconciliationDiffType.STATUS_MISMATCH.name());
    }
}
