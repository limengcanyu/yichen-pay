package io.github.rock.yichen.pay.app.console;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 商户 API Key 的持久化：仅保存摘要，明文在创建时由调用方返回一次。 */
@Repository
public class MerchantApiKeyRepository {

    private final JdbcClient jdbc;

    public MerchantApiKeyRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public record ApiKeyRecord(
            String id,
            String merchantId,
            String name,
            String keyPrefix,
            String status,
            Instant createdAt,
            Instant expiresAt,
            Instant revokedAt) {}

    /** 鉴权所需的密钥上下文；商户状态与过期时间由调用方分别判定，配额为空表示跟随全局。 */
    public record KeyAuth(String merchantId, String merchantStatus, Instant expiresAt, Integer rateLimitPerMinute) {}

    /** 按明文摘要查找 ACTIVE 密钥及其商户状态，过期判定交由鉴权过滤器完成。 */
    public Optional<KeyAuth> findActiveKey(String keyHash) {
        return jdbc.sql(
                        """
                        SELECT k.merchant_id, m.status AS merchant_status, k.expires_at,
                               m.rate_limit_per_minute
                        FROM merchant_api_key k
                        JOIN merchant m ON m.id = k.merchant_id
                        WHERE k.key_hash = :keyHash AND k.status = 'ACTIVE'
                        """)
                .param("keyHash", keyHash)
                .query((rs, rowNum) -> {
                    var expiresAt = rs.getTimestamp("expires_at");
                    return new KeyAuth(
                            rs.getString("merchant_id"),
                            rs.getString("merchant_status"),
                            expiresAt == null ? null : expiresAt.toInstant(),
                            rs.getObject("rate_limit_per_minute", Integer.class));
                })
                .optional();
    }

    /** 是否存在任意 ACTIVE 商户密钥，用于决定未配置全局密钥时是否仍开启鉴权。 */
    public boolean hasActiveKeys() {
        return jdbc.sql("SELECT COUNT(*) FROM merchant_api_key WHERE status = 'ACTIVE'")
                        .query(Long.class)
                        .single()
                > 0;
    }

    public List<ApiKeyRecord> listByMerchant(String merchantId) {
        return jdbc.sql(
                        """
                        SELECT id, merchant_id, name, key_prefix, status, created_at, expires_at, revoked_at
                        FROM merchant_api_key
                        WHERE merchant_id = :merchantId
                        ORDER BY created_at DESC
                        """)
                .param("merchantId", merchantId)
                .query((rs, rowNum) -> map(rs))
                .list();
    }

    public Optional<ApiKeyRecord> findById(String id) {
        return jdbc.sql(
                        """
                        SELECT id, merchant_id, name, key_prefix, status, created_at, expires_at, revoked_at
                        FROM merchant_api_key
                        WHERE id = :id
                        """)
                .param("id", id)
                .query((rs, rowNum) -> map(rs))
                .optional();
    }

    /** expiresAt 为空表示长期有效。 */
    public boolean insert(
            String id,
            String merchantId,
            String name,
            String keyPrefix,
            String keyHash,
            Instant createdAt,
            Instant expiresAt) {
        int rows = jdbc.sql(
                        """
                        INSERT INTO merchant_api_key (id, merchant_id, name, key_prefix, key_hash,
                                                      status, created_at, expires_at)
                        VALUES (:id, :merchantId, :name, :keyPrefix, :keyHash, 'ACTIVE', :createdAt, :expiresAt)
                        """)
                .param("id", id)
                .param("merchantId", merchantId)
                .param("name", name)
                .param("keyPrefix", keyPrefix)
                .param("keyHash", keyHash)
                .param("createdAt", OffsetDateTime.ofInstant(createdAt, ZoneOffset.UTC))
                .param("expiresAt", expiresAt == null ? null : OffsetDateTime.ofInstant(expiresAt, ZoneOffset.UTC))
                .update();
        return rows > 0;
    }

    /** 仅 ACTIVE 密钥可吊销；返回 false 表示不存在或已吊销。 */
    public boolean revoke(String id, Instant revokedAt) {
        int rows = jdbc.sql(
                        """
                        UPDATE merchant_api_key
                        SET status = 'REVOKED', revoked_at = :revokedAt
                        WHERE id = :id AND status = 'ACTIVE'
                        """)
                .param("id", id)
                .param("revokedAt", OffsetDateTime.ofInstant(revokedAt, ZoneOffset.UTC))
                .update();
        return rows > 0;
    }

    private static ApiKeyRecord map(java.sql.ResultSet rs) throws java.sql.SQLException {
        var expiresAt = rs.getTimestamp("expires_at");
        var revokedAt = rs.getTimestamp("revoked_at");
        return new ApiKeyRecord(
                rs.getString("id"),
                rs.getString("merchant_id"),
                rs.getString("name"),
                rs.getString("key_prefix"),
                rs.getString("status"),
                rs.getTimestamp("created_at").toInstant(),
                expiresAt == null ? null : expiresAt.toInstant(),
                revokedAt == null ? null : revokedAt.toInstant());
    }
}
