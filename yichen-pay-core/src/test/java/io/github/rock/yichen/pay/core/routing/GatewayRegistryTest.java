package io.github.rock.yichen.pay.core.routing;

import io.github.rock.yichen.pay.core.port.PaymentGateway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GatewayRegistryTest {

    @Test
    @DisplayName("路由顺序把默认渠道排在最前，其余保持注册顺序")
    void placesPreferredProviderFirst() {
        PaymentGateway fake = stub("fake");
        PaymentGateway stripe = stub("stripe");
        PaymentGateway adyen = stub("adyen");
        GatewayRegistry registry = new GatewayRegistry("stripe", List.of(fake, stripe, adyen));

        List<PaymentGateway> ordered = registry.routingOrder();

        assertEquals(List.of("stripe", "fake", "adyen"),
                ordered.stream().map(PaymentGateway::provider).toList());
        assertSame(stripe, ordered.get(0));
    }

    @Test
    @DisplayName("按渠道标识精确查找已注册渠道")
    void requiresRegisteredProvider() {
        PaymentGateway fake = stub("fake");
        GatewayRegistry registry = new GatewayRegistry("fake", List.of(fake));

        assertSame(fake, registry.require("fake"));
    }

    @Test
    @DisplayName("查找未注册渠道时抛出异常")
    void rejectsUnknownProvider() {
        GatewayRegistry registry = new GatewayRegistry("fake", List.of(stub("fake")));

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> registry.require("stripe"));

        assertTrue(ex.getMessage().contains("stripe"));
    }

    @Test
    @DisplayName("渠道标识重复时拒绝注册")
    void rejectsDuplicateProvider() {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> new GatewayRegistry("fake", List.of(stub("fake"), stub("fake"))));

        assertTrue(ex.getMessage().contains("重复"));
    }

    @Test
    @DisplayName("默认渠道未注册时拒绝启动")
    void rejectsMissingPreferredProvider() {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> new GatewayRegistry("stripe", List.of(stub("fake"))));

        assertTrue(ex.getMessage().contains("默认渠道未注册"));
    }

    @Test
    @DisplayName("渠道列表为空时拒绝注册")
    void rejectsEmptyRegistry() {
        assertThrows(IllegalArgumentException.class,
                () -> new GatewayRegistry("fake", List.of()));
    }

    @Test
    @DisplayName("providers 按注册顺序返回渠道标识")
    void listsProvidersInRegistrationOrder() {
        GatewayRegistry registry = new GatewayRegistry("fake",
                List.of(stub("fake"), stub("stripe"), stub("adyen")));

        assertEquals(List.of("fake", "stripe", "adyen"), registry.providers());
        assertEquals("fake", registry.preferredProvider());
    }

    private PaymentGateway stub(String provider) {
        return new StubGateway(provider);
    }

    private record StubGateway(String provider) implements PaymentGateway {

        @Override
        public ChannelOrder create(CreateRequest request) {
            throw new UnsupportedOperationException();
        }

        @Override
        public ChannelOrder query(String channelTradeNo) {
            throw new UnsupportedOperationException();
        }

        @Override
        public ChannelRefund refund(RefundRequest request) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void close(String channelTradeNo) {
            throw new UnsupportedOperationException();
        }

        @Override
        public ChannelNotification verifyAndParseNotification(String rawBody, java.util.Map<String, String> headers) {
            throw new UnsupportedOperationException();
        }
    }
}
