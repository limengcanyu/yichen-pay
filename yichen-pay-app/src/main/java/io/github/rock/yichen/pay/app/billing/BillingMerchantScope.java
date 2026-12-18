package io.github.rock.yichen.pay.app.billing;

import java.util.NoSuchElementException;

/**
 * 订阅子树（订阅、账单、支付方式）的商户归属校验（ADR 0038）。
 * <p>
 * {@code scopeMerchantId} 为 null 表示调用方不受商户限制（平台全局密钥或开放模式）；
 * 非空时只允许访问同商户资源。越权与不存在返回同一个异常，避免通过状态码探测资源是否存在。
 */
final class BillingMerchantScope {

    private BillingMerchantScope() {}

    /**
     * 校验资源归属。
     *
     * @param actualMerchantId 资源实际归属的商户
     * @param scopeMerchantId  调用方被限制的商户，null 表示不限制
     * @param resource         资源名，用于错误文案
     * @param id               资源标识
     * @throws NoSuchElementException 商户不匹配
     */
    static void requireOwned(String actualMerchantId, String scopeMerchantId, String resource, String id) {
        if (scopeMerchantId != null && !scopeMerchantId.equals(actualMerchantId)) {
            throw new NoSuchElementException(resource + "不存在: " + id);
        }
    }
}
