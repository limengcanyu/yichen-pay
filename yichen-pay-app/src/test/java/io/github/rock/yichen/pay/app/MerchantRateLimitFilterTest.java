package io.github.rock.yichen.pay.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.app.security.ApiKeyFilter;
import io.github.rock.yichen.pay.app.security.MerchantRateLimitFilter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/** 商户配额过滤器的关闭开关、桶容量与全局密钥豁免。 */
class MerchantRateLimitFilterTest {

    @Test
    @DisplayName("配额为 0 时关闭限流")
    void disabledWhenQuotaIsZero() throws Exception {
        MerchantRateLimitFilter filter = filter(0, 100);

        for (int i = 0; i < 10; i++) {
            MockFilterChain chain = new MockFilterChain();
            MockHttpServletResponse response = new MockHttpServletResponse();
            filter.doFilter(merchantRequest("MRC-A"), response, chain);

            assertNotNull(chain.getRequest());
            assertEquals(200, response.getStatus());
        }
    }

    @Test
    @DisplayName("同一商户超出配额返回 429，其他商户与全局密钥不受影响")
    void rejectsOnlyExceedingMerchant() throws Exception {
        MerchantRateLimitFilter filter = filter(2, 100);

        assertEquals(200, invoke(filter, merchantRequest("MRC-A")));
        assertEquals(200, invoke(filter, merchantRequest("MRC-A")));

        MockHttpServletResponse limited = new MockHttpServletResponse();
        filter.doFilter(merchantRequest("MRC-A"), limited, new MockFilterChain());
        assertEquals(429, limited.getStatus());
        assertEquals("30", limited.getHeader("Retry-After"));
        assertTrue(limited.getContentAsString().contains("商户请求超出配额"));

        assertEquals(200, invoke(filter, merchantRequest("MRC-B")));
        assertEquals(200, invoke(filter, globalKeyRequest()));
    }

    @Test
    @DisplayName("控制台接口与非支付路径不受商户配额约束")
    void skipsConsoleAndUnrelatedPaths() throws Exception {
        MerchantRateLimitFilter filter = filter(1, 100);

        MockHttpServletRequest console = merchantRequest("MRC-A");
        console.setRequestURI("/api/console/payments");
        assertEquals(200, invoke(filter, console));

        MockHttpServletRequest other = merchantRequest("MRC-A");
        other.setRequestURI("/actuator/health");
        assertEquals(200, invoke(filter, other));

        assertEquals(200, invoke(filter, merchantRequest("MRC-A")));
        assertEquals(429, invoke(filter, merchantRequest("MRC-A")));
    }

    private static MerchantRateLimitFilter filter(int quota, int maxClients) {
        return new MerchantRateLimitFilter(quota, maxClients, new SimpleMeterRegistry());
    }

    private static int invoke(MerchantRateLimitFilter filter, MockHttpServletRequest request) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        return response.getStatus();
    }

    private static MockHttpServletRequest merchantRequest(String merchantId) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/payments/PO-1");
        request.setAttribute(ApiKeyFilter.MERCHANT_ATTRIBUTE, merchantId);
        request.setAttribute(ApiKeyFilter.MERCHANT_KEY_ATTRIBUTE, Boolean.TRUE);
        return request;
    }

    private static MockHttpServletRequest globalKeyRequest() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/payments/PO-1");
        request.setAttribute(ApiKeyFilter.MERCHANT_ATTRIBUTE, "MRC-DEFAULT");
        assertNull(request.getAttribute(ApiKeyFilter.MERCHANT_KEY_ATTRIBUTE));
        return request;
    }
}
