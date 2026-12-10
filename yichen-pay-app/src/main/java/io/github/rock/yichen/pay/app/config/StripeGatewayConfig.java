package io.github.rock.yichen.pay.app.config;

import io.github.rock.yichen.pay.adapter.stripe.StripePaymentGateway;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@ConditionalOnExpression(
        "T(io.github.rock.yichen.pay.app.config.ChannelSelection).includes('${yichen.gateways:fake}', 'stripe')")
public class StripeGatewayConfig {

    @Bean
    public StripePaymentGateway stripePaymentGateway(
            @Value("${yichen.stripe.secret-key}") String secretKey,
            @Value("${yichen.stripe.webhook-secret}") String webhookSecret,
            @Value("${yichen.stripe.base-url:https://api.stripe.com}") String baseUrl) {
        return new StripePaymentGateway(secretKey, webhookSecret, baseUrl);
    }
}
