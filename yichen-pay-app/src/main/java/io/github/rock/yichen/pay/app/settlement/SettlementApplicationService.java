package io.github.rock.yichen.pay.app.settlement;

import io.github.rock.yichen.pay.core.settlement.SettlementBatch;
import java.time.LocalDate;
import java.util.List;

/**
 * 结算批次用例（ADR 0092）。
 *
 * <p>生成与确认只单据化、不动钱；出账（{@code settle}）是本模块唯一真实改动账本余额的动作，
 * 只允许从 {@code CONFIRMED} 发起，且不调用渠道打款。</p>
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

    /**
     * 出账：{@code CONFIRMED → SETTLED}。
     *
     * <p>写一张 {@code JE-SETTLE-<批次号>} 凭证（借 {@code 2201} / 贷 {@code 1101}）并登记结算时间。
     * <b>本用例不调用渠道打款</b>：钱由运营线下划出，这里只是把资金流出记到账上（ADR 0093）。
     * 净额为负（商户倒欠平台）拒绝出账，净额为 0 直接置为已结算、不产生凭证。</p>
     */
    SettlementBatch settle(String batchId, String scopeMerchantId);

    /**
     * 冲红：{@code SETTLED → REVERSED}（ADR 0095）。
     *
     * <p>写一张反向凭证 {@code JE-UNSETTLE-<批次号>}（借 {@code 1101} / 贷 {@code 2201}，金额取批次净额），
     * 并释放区间与明细，使同区间可以重新生成一批正确的批次。净额为 0 的批次没有凭证可反向，只转状态。
     * 出账之后这是唯一的纠错路径：不改历史分录、不作废。</p>
     */
    SettlementBatch reverse(String batchId, String reason, String scopeMerchantId);

    /** 作废批次并释放占用的凭证：{@code DRAFT|CONFIRMED → VOID}。 */
    SettlementBatch voidBatch(String batchId, String reason, String scopeMerchantId);

    /** 批次头 + 明细；越权与不存在都抛 {@code NoSuchElementException}（404）。 */
    SettlementBatch.Created detail(String batchId, String scopeMerchantId);

    /** 批次列表，创建时间倒序。{@code merchantId} / {@code status} / {@code currency} 为 null 表示不限。 */
    List<SettlementBatch> list(String merchantId, String status, String currency, int limit);

    /** 生成参数。{@code currency} 必须是 3 位 ISO 代码；期间为业务日半开区间 {@code [start, end)}。 */
    record GenerateSettlementCommand(String merchantId, String currency, LocalDate periodStart, LocalDate periodEnd) {}
}
