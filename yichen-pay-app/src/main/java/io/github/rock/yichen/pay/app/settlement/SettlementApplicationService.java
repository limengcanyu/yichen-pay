package io.github.rock.yichen.pay.app.settlement;

import io.github.rock.yichen.pay.core.settlement.SettlementBatch;
import java.time.LocalDate;
import java.util.List;

/**
 * 结算批次用例（ADR 0092）。
 *
 * <p>本步骤只单据化：生成、确认、作废、查询。出账与打款在 M62-2，届时只允许从 {@code CONFIRMED} 发起。</p>
 */
public interface SettlementApplicationService {

    /**
     * 按「商户 + 币种 + 业务日半开区间」生成批次。
     *
     * @param command 生成参数
     * @param scopeMerchantId 租户范围；非空时只允许为该商户生成，越权按 404 拒绝
     */
    SettlementBatch.Created generate(GenerateSettlementCommand command, String scopeMerchantId);

    /** 运营确认这批数：{@code DRAFT → CONFIRMED}。 */
    SettlementBatch confirm(String batchId, String scopeMerchantId);

    /** 作废批次并释放占用的凭证：{@code DRAFT|CONFIRMED → VOID}。 */
    SettlementBatch voidBatch(String batchId, String reason, String scopeMerchantId);

    /** 批次头 + 明细；越权与不存在都抛 {@code NoSuchElementException}（404）。 */
    SettlementBatch.Created detail(String batchId, String scopeMerchantId);

    /** 批次列表，创建时间倒序。{@code merchantId} / {@code status} / {@code currency} 为 null 表示不限。 */
    List<SettlementBatch> list(String merchantId, String status, String currency, int limit);

    /** 生成参数。{@code currency} 必须是 3 位 ISO 代码；期间为业务日半开区间 {@code [start, end)}。 */
    record GenerateSettlementCommand(String merchantId, String currency, LocalDate periodStart, LocalDate periodEnd) {}
}
