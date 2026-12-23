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

    /**
     * 批量出单（ADR 0101）：对一批商户逐个调用 {@link #generate}，只编排不重写口径。
     *
     * <p>{@code merchantIds} 省略（{@code null} 或空）时，按 {@code SettlementMonthlyQuery} 的归月规则
     * 枚举该月该币种有资金流的全部商户——批量能想到的商户与月报看得见的商户永远是同一批。
     * 逐户四态：新建 / 复用 / 跳过（无资金流）/ 失败（单户异常不中断整批）。</p>
     *
     * @param merchantIds 指定商户；{@code null} 或空表示枚举
     * @param limit       枚举上限（同时是显式列表的长度上限）
     */
    SettlementMonthStatement.Batch generateBatch(
            String currency, YearMonth month, List<String> merchantIds, String generatedBy, int limit);

    /** 同商户、同月、同币种的历史单据，生成时间倒序。 */
    List<SettlementMonthStatement> list(
            String merchantId, String month, String currency, String scopeMerchantId, int limit);

    /** 单据详情（头 + 事件行）。 */
    SettlementMonthStatement.Detail detail(String statementId, String scopeMerchantId);

    /**
     * 出单覆盖概览（ADR 0103）：这个月该出的单与已出的单并列，一行一商户。
     *
     * <p>「应有单」用月报同一段归月 SQL、「已出单」用单据列表同一段查询——本方法只做对齐，
     * 不判断金额也不重新归月。排序异常优先（缺失 / 多版本 / 额外 / 已覆盖），
     * 行数达到 {@code limit} 时 {@code truncated=true}，不当作错误。</p>
     *
     * @param merchantId 只看一家；{@code null} 表示全部
     */
    SettlementMonthStatement.Coverage coverage(String currency, YearMonth month, String merchantId, int limit);

    /**
     * 漂移自检（ADR 0105）：把单据快照的五个数与「按当期数据重算」的结果逐项对照。
     *
     * <p>重算复用 {@link SettlementMonthlyQuery} 的归月 SQL，区间取快照里的
     * {@code monthStart}/{@code monthEndExclusive}（不按 {@code month} 重新推边界），时区取当前配置。
     * 只读、不写审计、不修正快照——要改数字走冲红 + 重新出单。</p>
     *
     * @param scopeMerchantId 登录用户所属商户；{@code null} 表示不限（平台管理员），越权与不存在统一 404
     */
    SettlementMonthStatement.Drift drift(String statementId, String scopeMerchantId);

    /**
     * 整月漂移体检（ADR 0107）：把这个月该币种已出的单据逐份跑一遍 {@link #drift}，只留不一致的。
     *
     * <p>只扫「已经出了的单」，不碰「该出没出」——后者是 {@link #coverage} 的职责。同一商户的多版本单
     * 共享一次重算（重算按商户与区间聚合，与单据版本无关）。排序 {@code GONE} 在前：整批没了比数字变了
     * 更急。只读、不写审计、不修正快照。</p>
     *
     * @param merchantId 只看一家；{@code null} 表示当月该币种全部
     * @param limit      扫描上限，同时也是返回行的上限（达到即 {@code truncated}）
     */
    SettlementMonthStatement.DriftScan driftScan(String currency, YearMonth month, String merchantId, int limit);
}
