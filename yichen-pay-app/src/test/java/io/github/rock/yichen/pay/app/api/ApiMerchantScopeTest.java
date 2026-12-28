package io.github.rock.yichen.pay.app.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 开放 API 的商户范围口径（ADR 0038、ADR 0197）。纯函数，不碰数据库。
 */
class ApiMerchantScopeTest {

    @Test
    @DisplayName("平台全局密钥与开放模式都不受商户限制")
    void platformKeyAndOpenModeAreUnrestricted() {
        // 平台密钥也会带默认商户，只有 MERCHANT_KEY_ATTRIBUTE 才能说明「这是商户密钥」
        assertNull(ApiMerchantScope.of(null, "MRC-DEFAULT"));
        assertNull(ApiMerchantScope.of(Boolean.FALSE, "MRC-DEFAULT"));
    }

    @Test
    @DisplayName("商户密钥只看本商户")
    void merchantKeyIsScopedToOwnMerchant() {
        assertEquals("MRC-A", ApiMerchantScope.of(Boolean.TRUE, "MRC-A"));
    }

    @Test
    @DisplayName("商户密钥却没有商户标识：抛异常而不是放开成全平台")
    void merchantKeyWithoutMerchantFailsLoudly() {
        assertThrows(IllegalStateException.class, () -> ApiMerchantScope.of(Boolean.TRUE, null));
        assertThrows(IllegalStateException.class, () -> ApiMerchantScope.of(Boolean.TRUE, "  "));
    }
}
