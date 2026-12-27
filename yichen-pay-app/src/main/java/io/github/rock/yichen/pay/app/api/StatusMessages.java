package io.github.rock.yichen.pay.app.api;

import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;

/**
 * 状态码 → 用户可见的中文默认消息（ADR 0191）。
 *
 * <p>契约 {@code ErrorResponse.message} 是必填，但有些错误路径只带状态码、没有一句可展示的话
 * （例如 {@code ResponseStatusException} 只给了状态码，Spring 兜底 {@code /error} 只有原生字段）。
 * 这里集中给出兜底文案，避免各出口各写一份、也避免把英文 status text 直接回显给用户。
 */
public final class StatusMessages {

    private StatusMessages() {}

    public static String defaultMessage(HttpStatusCode status) {
        int code = status.value();
        if (code == HttpStatus.BAD_REQUEST.value()) {
            return "请求参数不合法";
        }
        if (code == HttpStatus.UNAUTHORIZED.value()) {
            return "未授权，请先完成身份验证";
        }
        if (code == HttpStatus.FORBIDDEN.value()) {
            return "无权访问该资源";
        }
        if (code == HttpStatus.NOT_FOUND.value()) {
            return "资源不存在";
        }
        if (code == HttpStatus.METHOD_NOT_ALLOWED.value()) {
            return "请求方法不支持";
        }
        if (code == HttpStatus.CONFLICT.value()) {
            return "资源状态冲突";
        }
        if (code == HttpStatus.PAYLOAD_TOO_LARGE.value()) {
            return "请求体超过允许大小";
        }
        if (code == HttpStatus.TOO_MANY_REQUESTS.value()) {
            return "请求过于频繁，请稍后重试";
        }
        if (code == HttpStatus.BAD_GATEWAY.value()) {
            return "支付渠道暂时不可用，请稍后重试";
        }
        if (code >= 500) {
            return "服务器内部错误";
        }
        return "请求未能完成";
    }
}
