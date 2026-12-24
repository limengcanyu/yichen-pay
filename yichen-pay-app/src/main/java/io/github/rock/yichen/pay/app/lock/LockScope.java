package io.github.rock.yichen.pay.app.lock;

/**
 * 一次等锁的「谁在等什么」（ADR 0136）。
 *
 * <p>标签按<b>驱动方</b>分，不按业务分：三者的处置完全不同。{@code api} 侧多半是多实例撞同一张单，
 * 扩缩容时要看；{@code console} 侧多半是人重复点击或另一个操作占着，提示到位即可；{@code recovery}
 * 侧最危险——定时任务每 60 秒一轮，每轮都超时意味着这一行长期被占，卡单永远不会收敛。</p>
 *
 * <p>取值固定为 5 种组合，标签基数不会随单据数增长。</p>
 */
public enum LockScope {
    /** 退款初次执行（业务请求驱动）。 */
    API_REFUND("api", "refund"),
    /** 控制台补账：锁支付单行。 */
    CONSOLE_PAYMENT("console", "payment"),
    /** 控制台红冲 / 手动重放：锁退款单行。 */
    CONSOLE_REFUND("console", "refund"),
    /** 只知道单号、按「支付单 → 退款单」试时超时：类型未知，不猜。 */
    CONSOLE_UNKNOWN("console", "unknown"),
    /** 定时补偿任务。 */
    RECOVERY_REFUND("recovery", "refund");

    private final String zone;
    private final String target;

    LockScope(String zone, String target) {
        this.zone = zone;
        this.target = target;
    }

    public String zone() {
        return zone;
    }

    public String target() {
        return target;
    }
}
