package io.github.rock.yichen.pay.app.console;

/**
 * 人工补账 / 红冲等业务单行锁超时（ADR 0134）。
 *
 * <p>它不是「对方失败了」，而是「我这次没有排上队」：占着这一行的操作可能随后提交成功，人也可能
 * 已经重复点了好几次。所以这里只报冲突、不重试——要不要再点一次，由看着结果的人决定。
 *
 * <p>存在这个类型而不是直接抛 {@code ResponseStatusException}，是为了让「等锁超时」与「撞号 409」、
 * 「已冲过 409」在日志与测试里能分开：前两者是确定的事实，这一个只是暂时没排上。
 */
public class LedgerLockTimeoutException extends RuntimeException {

    private final String targetNo;
    private final long timeoutMs;

    public LedgerLockTimeoutException(String targetNo, long timeoutMs, Throwable cause) {
        super("该单据正被另一个操作占用（补账 / 红冲 / 渠道回调），请稍后重试: " + targetNo + "（等待上限 " + timeoutMs + " ms）", cause);
        this.targetNo = targetNo;
        this.timeoutMs = timeoutMs;
    }

    public String targetNo() {
        return targetNo;
    }

    public long timeoutMs() {
        return timeoutMs;
    }
}
