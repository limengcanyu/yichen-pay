package io.github.rock.yichen.pay.app.settlement;

import java.time.YearMonth;
import java.util.List;

/**
 * 月度对账单用例（ADR 0100）。
 *
 * <p>生成是"把月报当前口径拍一张快照"；读按 {@code scopeMerchantId} 切片，越权与不存在统一 404。</p>
 */
public interface SettlementMonthStatementService {

    /**
     * 为「商户 + 币种 + 月份」生成一份月度对账单。
     *
     * <p>幂等由事件指纹（事件数、出账合计、冲红合计）保证：内容没变就返回既有那一份。
     * 该月该币种没有任何净额大于 0 的批次时 409——不产出一张全零的空单。</p>
     *
     * @param merchantId      出单商户，必填（一张对账单只写一个商户的账）
     * @param scopeMerchantId 登录用户所属商户；{@code null} 表示不限（平台管理员）
     */
    SettlementMonthStatement.Detail generate(
            String merchantId, String currency, YearMonth month, String generatedBy, String scopeMerchantId);

    /** 同商户、同月、同币种的历史单据，生成时间倒序。 */
    List<SettlementMonthStatement> list(
            String merchantId, String month, String currency, String scopeMerchantId, int limit);

    /** 单据详情（头 + 事件行）。 */
    SettlementMonthStatement.Detail detail(String statementId, String scopeMerchantId);
}
