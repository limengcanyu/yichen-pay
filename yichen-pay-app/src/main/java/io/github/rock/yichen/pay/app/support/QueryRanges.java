package io.github.rock.yichen.pay.app.support;

/**
 * 查询参数的区间校验：区间以 {@code docs/openapi.yaml} 为单一来源，越界显式 400（ADR 0189）。
 *
 * <p>控制台与开放 API 共用：两侧的 {@code limit} / {@code size} / {@code page} 都从这里过一道，
 * 不再各写一份 {@code Math.min(Math.max(...))}。钳制与拒绝在 HTTP 上都是 200 之外看不出区别的
 * 东西——钳制让 {@code ?size=500} 静默拿到 100 条，调用方无从察觉少了数据。
 *
 * <p>抛 {@link IllegalArgumentException} 而不是 {@link org.springframework.web.server.ResponseStatusException}：
 * 前者由 {@code ApiExceptionHandler.badRequest} 映射成 400 且错误体带 {@code message}，后者会落到
 * 默认 {@code /error} 只返回 {@code "Bad Request"}——那样 400 成立了却说不清是哪个参数越界，
 * 等于把「静默」从状态码挪到了错误文案上。
 */
public final class QueryRanges {

    /** 契约里只有 {@code minimum} 没有 {@code maximum} 的参数，用这个常量表示「无上界」。 */
    public static final int NO_UPPER_BOUND = Integer.MAX_VALUE;

    private QueryRanges() {}

    /**
     * 校验 {@code value} 落在 {@code [min, max]} 内，越界抛 400 并说明合法区间。
     *
     * @param name 契约里的参数名，直接进错误文案，便于调用方定位
     * @param max {@link #NO_UPPER_BOUND} 表示无上界（契约只写了 {@code minimum}）
     */
    public static int requireRange(String name, int value, int min, int max) {
        if (value < min || (max != NO_UPPER_BOUND && value > max)) {
            String range = max == NO_UPPER_BOUND ? "不小于 " + min : "位于 " + min + " 到 " + max + " 之间";
            throw new IllegalArgumentException(name + " 必须" + range);
        }
        return value;
    }
}
