package io.github.rock.yichen.pay.core.reconciliation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ReconTicketStatusTest {

    @Test
    @DisplayName("两个取值与数据库 status 列口径一致")
    void valuesMatchColumnLiteral() {
        Set<String> names =
                Arrays.stream(ReconTicketStatus.values()).map(Enum::name).collect(Collectors.toSet());
        assertEquals(Set.of("OPEN", "RESOLVED"), names);
    }

    @Test
    @DisplayName("OPEN 只能迁移到 RESOLVED，不能回退")
    void openOnlyGoesToResolved() {
        assertTrue(ReconTicketStatus.OPEN.canTransitionTo(ReconTicketStatus.RESOLVED));
        assertFalse(ReconTicketStatus.RESOLVED.canTransitionTo(ReconTicketStatus.OPEN));
        assertFalse(ReconTicketStatus.OPEN.canTransitionTo(ReconTicketStatus.OPEN));
    }

    @Test
    @DisplayName("RESOLVED 是终态，OPEN 不是")
    void resolvedIsTerminal() {
        assertTrue(ReconTicketStatus.RESOLVED.isTerminal());
        assertFalse(ReconTicketStatus.OPEN.isTerminal());
    }

    @Test
    @DisplayName("name() 与契约、指标标签的字面量一致")
    void nameIsStable() {
        assertEquals("OPEN", ReconTicketStatus.OPEN.name());
        assertEquals("RESOLVED", ReconTicketStatus.RESOLVED.name());
    }
}
