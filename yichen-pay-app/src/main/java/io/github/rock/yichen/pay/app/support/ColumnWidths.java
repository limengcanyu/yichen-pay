package io.github.rock.yichen.pay.app.support;

import java.util.Map;

/**
 * 建表列宽的运行时镜像：请求体文本进入 {@code VARCHAR} 列之前必须在这里被拒绝，不许让数据库兜底（ADR 0192）。
 *
 * <p>背景：聚合里的 {@code requireText} 只判「非空」，长度上限唯一执行者是数据库列宽，而
 * {@code DataIntegrityViolationException} 没有处理器，超长请求会变成 500——调用方看到的是「服务端故障」，
 * 而真实原因是「订单号多了 1 个字符」，重试永远不会成功。
 *
 * <p>本类只做一件事：{@link #requireWithin(String, String)} 判上限。非空语义留在各聚合原有的
 * {@code requireText}（那里的中文消息是业务语句，不该被这里的「表.列」替掉）。
 *
 * <p>键是 {@code 表名.列名}，宽度必须与 Flyway 建表语句里的 {@code VARCHAR(n)} 一致：
 * {@code scripts/check_body_lengths.py} 双向核对 DDL、本表与契约的 {@code maxLength}。
 */
public final class ColumnWidths {

    /** 支付单商户订单号。 */
    public static final String PAYMENT_ORDER_MERCHANT_ORDER_NO = "payment_order.merchant_order_no";
    /** 支付单幂等键。 */
    public static final String PAYMENT_ORDER_IDEMPOTENCY_KEY = "payment_order.idempotency_key";
    /** 退款单幂等键。 */
    public static final String REFUND_ORDER_IDEMPOTENCY_KEY = "refund_order.idempotency_key";
    /** 订阅客户号。 */
    public static final String SUBSCRIPTION_CUSTOMER_ID = "subscription.customer_id";
    /** 订阅套餐编码。 */
    public static final String SUBSCRIPTION_PLAN_CODE = "subscription.plan_code";
    /** 套餐编码。 */
    public static final String PLAN_CODE = "plan.code";
    /** 套餐名称。 */
    public static final String PLAN_NAME = "plan.name";
    /** 支付方式 token。 */
    public static final String PAYMENT_METHOD_TOKEN = "subscription_payment_method.token";
    /** 支付方式卡品牌。 */
    public static final String PAYMENT_METHOD_BRAND = "subscription_payment_method.brand";
    /** 商户编码。 */
    public static final String MERCHANT_CODE = "merchant.code";
    /** 商户名称。 */
    public static final String MERCHANT_NAME = "merchant.name";
    /** API Key 名称。 */
    public static final String API_KEY_NAME = "merchant_api_key.name";
    /** 商户 Webhook 回调地址。 */
    public static final String WEBHOOK_ENDPOINT = "merchant_webhook_config.endpoint";
    /** 商户 Webhook 签名密钥。 */
    public static final String WEBHOOK_SECRET = "merchant_webhook_config.secret";
    /** 控制台用户账号。 */
    public static final String USER_USERNAME = "app_user.username";
    /** 渠道流水号。 */
    public static final String STATEMENT_BIZ_NO = "channel_statement.biz_no";
    /** 键 → 列宽，与 Flyway {@code VARCHAR(n)} 一一对应；只在这里写一次。 */
    private static final Map<String, Integer> WIDTHS = Map.ofEntries(
            Map.entry(PAYMENT_ORDER_MERCHANT_ORDER_NO, 64),
            Map.entry(PAYMENT_ORDER_IDEMPOTENCY_KEY, 128),
            Map.entry(REFUND_ORDER_IDEMPOTENCY_KEY, 128),
            Map.entry(SUBSCRIPTION_CUSTOMER_ID, 64),
            Map.entry(SUBSCRIPTION_PLAN_CODE, 64),
            Map.entry(PLAN_CODE, 64),
            Map.entry(PLAN_NAME, 128),
            Map.entry(PAYMENT_METHOD_TOKEN, 255),
            Map.entry(PAYMENT_METHOD_BRAND, 32),
            Map.entry(MERCHANT_CODE, 64),
            Map.entry(MERCHANT_NAME, 128),
            Map.entry(API_KEY_NAME, 128),
            Map.entry(WEBHOOK_ENDPOINT, 512),
            Map.entry(WEBHOOK_SECRET, 256),
            Map.entry(USER_USERNAME, 64),
            Map.entry(STATEMENT_BIZ_NO, 128));

    private ColumnWidths() {}

    /**
     * 校验文本不超过该列的宽度；{@code null} 放行（非空由调用方自己判）。
     *
     * @throws IllegalArgumentException 超宽（→ 400），消息含列名与实收长度
     * @throws IllegalStateException    列名没登记（编程错误，不是调用方的问题）
     */
    public static String requireWithin(String column, String value) {
        int width = WIDTHS.getOrDefault(column, -1);
        if (width < 0) {
            throw new IllegalStateException("未登记的列宽: " + column);
        }
        if (value != null && value.length() > width) {
            throw new IllegalArgumentException("字段超出列宽: " + column + " 最多 " + width + " 字，实收 " + value.length() + " 字");
        }
        return value;
    }

    /** 该列的宽度；列名未登记时抛 {@link IllegalStateException}。 */
    public static int widthOf(String column) {
        Integer width = WIDTHS.get(column);
        if (width == null) {
            throw new IllegalStateException("未登记的列宽: " + column);
        }
        return width;
    }
}
