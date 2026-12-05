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
