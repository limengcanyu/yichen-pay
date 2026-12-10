package io.github.rock.yichen.pay.app.webhook;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 商户级 Webhook 配置。secret 需参与 HMAC 签名，因此按可逆明文保存，
 * 只在平台管理员的管理接口中写入，读取接口不回显。
 */
@Repository
public class MerchantWebhookConfigRepository {

    private final JdbcClient jdbc;

    public MerchantWebhookConfigRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public record WebhookConfig(
            String merchantId, String endpoint, String secret, boolean enabled, Instant createdAt, Instant updatedAt) {}

    public Optional<WebhookConfig> find(String merchantId) {
        return jdbc.sql(
                        """
                        SELECT merchant_id, endpoint, secret, enabled, created_at, updated_at
                        FROM merchant_webhook_config
                        WHERE merchant_id = :merchantId
                        """)
                .param("merchantId", merchantId)
                .query((rs, rowNum) -> new WebhookConfig(
                        rs.getString("merchant_id"),
                        rs.getString("endpoint"),
                        rs.getString("secret"),
                        rs.getBoolean("enabled"),
                        rs.getTimestamp("created_at").toInstant(),
                        rs.getTimestamp("updated_at").toInstant()))
                .optional();
    }

    public void upsert(String merchantId, String endpoint, String secret, boolean enabled, Instant now) {
        jdbc.sql(
                        """
                        INSERT INTO merchant_webhook_config (
                            merchant_id, endpoint, secret, enabled, created_at, updated_at)
                        VALUES (:merchantId, :endpoint, :secret, :enabled, :now, :now)
                        ON CONFLICT (merchant_id) DO UPDATE
                        SET endpoint = EXCLUDED.endpoint,
                            secret = EXCLUDED.secret,
                            enabled = EXCLUDED.enabled,
                            updated_at = EXCLUDED.updated_at
                        """)
                .param("merchantId", merchantId)
                .param("endpoint", endpoint)
                .param("secret", secret)
                .param("enabled", enabled)
                .param("now", OffsetDateTime.ofInstant(now, ZoneOffset.UTC))
                .update();
    }
}
