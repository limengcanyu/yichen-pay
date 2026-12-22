package io.github.rock.yichen.pay.app.settlement;

import java.time.LocalDate;
import java.util.Map;

/**
 * 出账前的对账差异闸门（ADR 0097）。
 *
 * <p>结算批次从账本取凭证，与渠道流水没有直接关系：一个期间内存在未闭合的对账差异时，
 * 账本自己是对的、渠道那边未必对，出账等于按一份没核过的数把钱划出去。所以出账前先看一眼
 * 同商户、同币种、同业务日区间内还开着多少张差异工单。</p>
 *
 * <p>只读、不做决定：拦还是放由 {@link SettlementDiffPolicy} 定，这里只负责把数取回来。</p>
 */
public interface SettlementDiffGate {

    /**
     * 统计业务日半开区间 {@code [from, to)} 内、该商户该币种的 {@code OPEN} 差异工单。
     *
     * <p>币种为 null 的对账明细也算进来（早期数据可能没记币种，漏掉等于给差异开后门）；
     * {@code RESOLVED} 是人工判断过「已解释清楚」，不再计入。</p>
     */
    OpenDiffs openDiffs(String merchantId, String currency, LocalDate from, LocalDate to);

    /**
     * @param total 未闭合工单总数
     * @param byType 按差异类型分组计数，键按差异类型稳定排序，便于报文与前端直出
     */
    record OpenDiffs(int total, Map<String, Integer> byType) {

        public static OpenDiffs none() {
            return new OpenDiffs(0, Map.of());
        }

        public boolean clean() {
            return total == 0;
        }
    }
}
