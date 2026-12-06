package io.github.rock.yichen.pay.app.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

/**
 * 商户 API Key 的生成与摘要。
 *
 * <p>明文格式为 {@code mpk_} 前缀加 32 字节随机数的 Base64 URL 编码，只在创建时返回一次；
 * 数据库仅保存 SHA-256 十六进制摘要，泄露库表无法还原可用密钥。</p>
 */
public final class ApiKeyHasher {

    public static final String PREFIX = "mpk_";
    private static final int RANDOM_BYTES = 32;
    private static final int PREFIX_LENGTH = 12;
    private static final SecureRandom RANDOM = new SecureRandom();

    private ApiKeyHasher() {
    }

    public static String generate() {
        byte[] bytes = new byte[RANDOM_BYTES];
        RANDOM.nextBytes(bytes);
        return PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    public static String sha256Hex(String plaintext) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(plaintext.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("当前 JVM 不支持 SHA-256", ex);
        }
    }

    /** 展示用前缀，便于在列表中辨认密钥而无需暴露完整明文。 */
    public static String prefix(String plaintext) {
        return plaintext.substring(0, Math.min(PREFIX_LENGTH, plaintext.length()));
    }
}
