package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.rock.yichen.pay.app.AbstractPostgresIntegrationTest;
import java.sql.Connection;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.init.ScriptUtils;

/**
 * V37 回填脚本（ADR 0132）：结算凭证的 {@code subject_no} 补成批次号。
 *
 * <p>直接对着迁移文件执行，而不是在测试里抄一份 UPDATE——要钉的是「文件本身可重复执行、
 * 且只填空值」，抄一份只能证明抄的那份幂等。Flyway 已经在启动时跑过一次，所以这里的第二次、第三次
 * 执行等价于「线上重跑迁移」：不该有任何行被二次改动，更不该覆盖已有的归属。</p>
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "yichen.webhook.enabled=false",
            "yichen.refund.recovery-initial-delay-ms=3600000",
            "yichen.console.admin.username=admin",
            "yichen.console.admin.password=admin-pass"
        })
class JournalSubjectBackfillIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final String SCRIPT = "db/migration/V37__backfill_settlement_subject.sql";

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private DataSource dataSource;

    @Test
    @DisplayName("脚本补结算凭证的 subject_no，已有值不被覆盖")
    void backfillsSettlementSubject() throws Exception {
        String batchId = "STL-" + UUID.randomUUID();
        insertHead("JE-SETTLE-" + batchId, null);
        insertHead("JE-UNSETTLE-" + batchId, null);
        insertHead("JE-SETTLE-STL-MANUAL-KEEP", "STL-KEEP");

        runScript();

        assertEquals(batchId, subjectOf("JE-SETTLE-" + batchId), "出账凭证按前缀长度剥出批次号");
        assertEquals(batchId, subjectOf("JE-UNSETTLE-" + batchId), "冲红前缀更长，不能剥多也不能剥少");
        assertEquals("STL-KEEP", subjectOf("JE-SETTLE-STL-MANUAL-KEEP"), "已有归属不覆盖：脚本只填空值");
    }

    @Test
    @DisplayName("脚本可重复执行：第二次只补新出现的空值行")
    void rerunsWithoutTouchingBackfilledRows() throws Exception {
        String first = "STL-" + UUID.randomUUID();
        insertHead("JE-SETTLE-" + first, null);
        runScript();
        assertEquals(first, subjectOf("JE-SETTLE-" + first));

        // 模拟「回填之后又有人绕过应用写了一张没归属的结算凭证」
        String second = "STL-" + UUID.randomUUID();
        insertHead("JE-UNSETTLE-" + second, null);
        runScript();

        assertEquals(second, subjectOf("JE-UNSETTLE-" + second), "重跑要把新空值补上");
        assertEquals(first, subjectOf("JE-SETTLE-" + first), "已经补过的行保持原值");
    }

    // ---- 辅助 ----

    private void runScript() throws Exception {
        try (Connection connection = dataSource.getConnection()) {
            ScriptUtils.executeSqlScript(connection, new ClassPathResource(SCRIPT));
        }
    }

    private void insertHead(String entryNo, String subjectNo) {
        if (subjectNo == null) {
            jdbc.sql(
                            """
                            INSERT INTO journal_entry (entry_no, subject_no, occurred_at, created_at)
                            VALUES (:entryNo, NULL, now(), now())
                            """)
                    .param("entryNo", entryNo)
                    .update();
            return;
        }
        jdbc.sql(
                        """
                        INSERT INTO journal_entry (entry_no, subject_no, occurred_at, created_at)
                        VALUES (:entryNo, :subjectNo, now(), now())
                        """)
                .param("entryNo", entryNo)
                .param("subjectNo", subjectNo)
                .update();
    }

    private String subjectOf(String entryNo) {
        return jdbc.sql("SELECT subject_no FROM journal_entry WHERE entry_no = :entryNo")
                .param("entryNo", entryNo)
                .query(String.class)
                .single();
    }
}
