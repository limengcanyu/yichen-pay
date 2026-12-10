package io.github.rock.yichen.pay.app.reconciliation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.app.infrastructure.persistence.JdbcChannelStatementRepository;
import io.github.rock.yichen.pay.core.port.ChannelStatementPort.ChannelStatementRecord;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * 验证渠道流水导入的幂等、区间过滤与对账联动。
 */
@SpringBootTest
@Testcontainers
class ChannelStatementImportIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    private ChannelStatementImportService importService;

    @Autowired
    private JdbcChannelStatementRepository repository;

    @Autowired
    private ReconciliationService reconciliation;

    @Autowired
    private JdbcClient jdbc;

    @BeforeEach
    void clean() {
        jdbc.sql(
                        """
                        TRUNCATE TABLE recon_diff_ticket, recon_item, recon_batch, channel_statement
                        RESTART IDENTITY CASCADE
                        """)
                .update();
    }

    @Test
    @DisplayName("重复导入同一流水幂等跳过，只新增一次")
    void importIsIdempotent() {
        List<ChannelStatementImportService.StatementInput> input = List.of(
                input("PAYMENT", "fake-ext-1", 10_000, Instant.now().truncatedTo(ChronoUnit.SECONDS)),
                input("REFUND", "fake-ext-2", 3_000, Instant.now().truncatedTo(ChronoUnit.SECONDS)));

        ChannelStatementImportService.ImportResult first = importService.importStatements("fake", input);
        ChannelStatementImportService.ImportResult second = importService.importStatements("fake", input);

        assertEquals(2, first.imported());
        assertEquals(0, first.skipped());
        assertEquals(0, second.imported());
        assertEquals(2, second.skipped());
        assertEquals("fake", first.provider());
    }

    @Test
    @DisplayName("按时间区间读取流水，区间外记录不参与")
    void fetchFiltersByRange() {
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        importService.importStatements(
                "fake",
                List.of(
                        input("PAYMENT", "fake-in", 5_000, now.minus(1, ChronoUnit.HOURS)),
                        input("PAYMENT", "fake-out", 5_000, now.minus(3, ChronoUnit.DAYS))));

        List<ChannelStatementRecord> records =
                repository.findBetween("fake", now.minus(1, ChronoUnit.DAYS), now.plus(1, ChronoUnit.HOURS));

        assertEquals(1, records.size());
        assertEquals("fake-in", records.get(0).bizNo());
    }

    @Test
    @DisplayName("导入的渠道单边流水会生成 CHANNEL_ONLY 差错工单")
    void importedStatementParticipatesInReconciliation() {
        importService.importStatements(
                "fake",
                List.of(input(
                        "PAYMENT", "fake-channel-only", 8_800, Instant.now().truncatedTo(ChronoUnit.SECONDS))));

        ReconciliationService.BatchSummary batch =
                reconciliation.reconcile(java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")));
        ReconciliationService.BatchDetail detail = reconciliation.queryBatch(batch.id());

        assertEquals(1, detail.items().size());
        assertEquals("CHANNEL_ONLY", detail.items().get(0).diffType());
        assertEquals(1, detail.tickets().size());
    }

    @Test
    @DisplayName("非法流水类型与金额被拒绝")
    void rejectsInvalidInput() {
        IllegalArgumentException badKind = assertThrows(
                IllegalArgumentException.class,
                () -> importService.importStatements(
                        "fake", List.of(input("UNKNOWN", "fake-x", 1_000, Instant.now()))));
        assertTrue(badKind.getMessage().contains("未知流水类型"));

        IllegalArgumentException badAmount = assertThrows(
                IllegalArgumentException.class,
                () -> importService.importStatements("fake", List.of(input("PAYMENT", "fake-x", 0, Instant.now()))));
        assertTrue(badAmount.getMessage().contains("金额"));
    }

    private ChannelStatementImportService.StatementInput input(
            String kind, String bizNo, long amountMinor, Instant occurredAt) {
        return new ChannelStatementImportService.StatementInput(
                kind, bizNo, amountMinor, "CNY", "SUCCEEDED", occurredAt);
    }
}
