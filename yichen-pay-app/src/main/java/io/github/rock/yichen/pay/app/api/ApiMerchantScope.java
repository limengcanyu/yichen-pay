package io.github.rock.yichen.pay.app.api;

import io.github.rock.yichen.pay.app.security.ApiKeyFilter;

/**
 * 开放 API 的商户范围解析（ADR 0038）。
 * <p>
 * 只有商户密钥才把访问限制在本商户：{@code ApiKeyFilter} 对平台全局密钥也会写入默认商户，
 * 用「属性是否为空」判断会把平台密钥误限制成只能看默认商户。{@code MERCHANT_KEY_ATTRIBUTE}
 * 仅在命中商户密钥时设置，因此以它为准；开放模式（未配置任何密钥）同样不受限。
 */
final class ApiMerchantScope {

    private ApiMerchantScope() {}

    /**
     * @param merchantKey 请求是否使用商户密钥，取自 {@link ApiKeyFilter#MERCHANT_KEY_ATTRIBUTE}
     * @param merchantId  请求上下文中的商户，取自 {@link ApiKeyFilter#MERCHANT_ATTRIBUTE}
     * @return 需要限制的商户；{@code null} 表示不限制
     */
    static String of(Boolean merchantKey, String merchantId) {
        return Boolean.TRUE.equals(merchantKey) ? merchantId : null;
    }
}
