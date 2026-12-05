package io.github.rock.yichen.pay.app.config;

import io.github.rock.yichen.pay.app.gateway.FakeChannelStatementProvider;
import io.github.rock.yichen.pay.app.gateway.FakePaymentGateway;
import io.github.rock.yichen.pay.app.infrastructure.persistence.JdbcChannelStatementRepository;
import io.github.rock.yichen.pay.core.port.PaymentGateway;
import io.github.rock.yichen.pay.core.routing.GatewayRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

@Configuration
public class AppConfig {

    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }

    /**
     * Boot 4 默认注册 Jackson 3 的 ObjectMapper，而 outbox 负载沿用 Jackson 2 序列化，
     * 这里显式提供 Jackson 2 实例供仓储注入。
     */
    @Bean
    public com.fasterxml.jackson.databind.ObjectMapper jackson2ObjectMapper() {
        return new com.fasterxml.jackson.databind.ObjectMapper()
                .findAndRegisterModules();
    }

    @Bean
    @ConditionalOnExpression("T(io.github.rock.yichen.pay.app.config.ChannelSelection).includes('${yichen.gateways:fake}', 'fake')")
    public FakeChannelStatementProvider fakeChannelStatementProvider(JdbcChannelStatementRepository repository) {
        return new FakeChannelStatementProvider(repository);
    }

    @Bean
    @ConditionalOnExpression("T(io.github.rock.yichen.pay.app.config.ChannelSelection).includes('${yichen.gateways:fake}', 'fake')")
    public FakePaymentGateway fakePaymentGateway(FakeChannelStatementProvider statements) {
        return new FakePaymentGateway(statements);
    }

    /**
     * 收集所有渠道适配器。默认渠道由 {@code yichen.gateway} 指定，启用的渠道由
     * {@code yichen.gateways} 控制；缺省时二者都回退到 {@code fake}。
     */
    @Bean
    public GatewayRegistry gatewayRegistry(ObjectProvider<PaymentGateway> gateways,
                                           @Value("${yichen.gateway:fake}") String preferredProvider) {
        return new GatewayRegistry(preferredProvider, gateways.orderedStream().toList());
    }
}
