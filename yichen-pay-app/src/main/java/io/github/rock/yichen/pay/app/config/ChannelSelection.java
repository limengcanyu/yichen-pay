package io.github.rock.yichen.pay.app.config;

/**
 * 解析逗号分隔的启用渠道配置。
 * <p>
 * 使用按逗号分词后的精确匹配，避免 {@code skip-fake} 或 {@code fake-old} 之类的配置
 * 被子串判断误认为启用了 {@code fake}。
 */
public final class ChannelSelection {

    private ChannelSelection() {
    }

    /**
     * @param configured 逗号分隔的渠道配置，允许每项前后有空白
     * @param channel    待判断的渠道标识
     * @return 配置中是否存在与 {@code channel} 完全一致的渠道
     */
    public static boolean includes(String configured, String channel) {
        if (configured == null || channel == null || channel.isBlank()) {
            return false;
        }
        for (String candidate : configured.split(",")) {
            if (candidate.trim().equals(channel)) {
                return true;
            }
        }
        return false;
    }
}
