package io.github.rock.yichen.pay.app.config;

import io.github.rock.yichen.pay.app.gateway.FakeChannelStatementProvider;
import io.github.rock.yichen.pay.app.gateway.FakePaymentGateway;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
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
    @ConditionalOnProperty(name = "yichen.gateway", havingValue = "fake", matchIfMissing = true)
    public FakeChannelStatementProvider fakeChannelStatementProvider() {
        return new FakeChannelStatementProvider();
    }

    @Bean
    @ConditionalOnProperty(name = "yichen.gateway", havingValue = "fake", matchIfMissing = true)
    public FakePaymentGateway fakePaymentGateway(FakeChannelStatementProvider statements) {
        return new FakePaymentGateway(statements);
    }
}
