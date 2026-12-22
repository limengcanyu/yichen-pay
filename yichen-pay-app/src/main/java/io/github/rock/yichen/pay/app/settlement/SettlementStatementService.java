package io.github.rock.yichen.pay.app.settlement;

import java.util.List;

/**
 * 结算对账单用例（ADR 0096）。
 *
 * <p>生成是「把批次现状拍一张快照」；读是按 {@code scopeMerchantId} 切片，越权与不存在统一 404。</p>
 */
public interface SettlementStatementService {

    /**
     * 为批次生成一份对账单快照。
     *
     * <p>只允许 {@code CONFIRMED} / {@code SETTLED} / {@code REVERSED}：{@code DRAFT} 的数还会变，
     * {@code VOID} 已作废不对外。同一个批次可以生成多份（重发、补发），每份都是独立快照。</p>
     *
     * @param scopeMerchantId 登录用户所属商户；{@code null} 表示不限（平台管理员）
     */
    SettlementStatement.Detail generate(String batchId, String generatedBy, String scopeMerchantId);

    /** 某批次的全部对账单，生成时间倒序。 */
    List<SettlementStatement> list(String batchId, String scopeMerchantId, int limit);

    /** 对账单详情（头 + 明细）。 */
    SettlementStatement.Detail detail(String statementId, String scopeMerchantId);
}
