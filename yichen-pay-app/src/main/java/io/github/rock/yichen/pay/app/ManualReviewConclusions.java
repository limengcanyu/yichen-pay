package io.github.rock.yichen.pay.app;

import java.util.List;
import java.util.Set;

/**
 * 人工结案的结论字面量，以及「哪些结论算终局」（ADR 0121）。
 *
 * <p>这层语义原来只活在 {@code ManualReviewService} 的校验与 V34 的 CHECK 约束里。M79 起它决定
 * 后台四条重放/回查候选是否还包含某张单，所以必须是一个地方说了算——SQL 里用参数传 {@link #TERMINAL}
 * 而不是在各处写字面量，否则四个仓储方法里漏改一个是不会报错的。</p>
 *
 * <p>为什么用结论推导而不是落一列 {@code stop_retry}：落库就有「结案时算出的值」与「结论对应的值」
 * 两处口径，撤销重结后还会留下过期布尔。撤销让单据自然回到候选集（{@code revoked_at IS NULL}），
 * 不需要任何补偿。</p>
 */
public final class ManualReviewConclusions {

    /** 渠道确实受理了：重放是幂等的，保留自动重放让它收敛。 */
    public static final String CHANNEL_CONFIRMED = "CHANNEL_CONFIRMED";

    /** 渠道确认没有这笔：重放永远无解。 */
    public static final String CHANNEL_ABSENT = "CHANNEL_ABSENT";

    /** 线下已另行处理：再发一次就是重复资金动作。 */
    public static final String MANUAL_SETTLED = "MANUAL_SETTLED";

    /** 信息不足的兜底：没有证据支持停，继续自动重放。 */
    public static final String OTHER = "OTHER";

    /** 全部结论，与 V34 的 {@code ck_manual_review_conclusion} 同源。 */
    public static final Set<String> ALL = Set.of(CHANNEL_CONFIRMED, CHANNEL_ABSENT, MANUAL_SETTLED, OTHER);

    /**
     * 终局结论：该单退出后台自动重放，直到结案被撤销。
     *
     * <p>顺序固定，SQL 参数展开时不依赖集合实现；只读不修改，可直接传进 {@code JdbcClient}。</p>
     */
    public static final List<String> TERMINAL = List.of(CHANNEL_ABSENT, MANUAL_SETTLED);

    private ManualReviewConclusions() {}

    /** 该结论是否终局；{@code null} 与未知值都当不终局。 */
    public static boolean isTerminal(String conclusion) {
        return TERMINAL.contains(conclusion);
    }
}
