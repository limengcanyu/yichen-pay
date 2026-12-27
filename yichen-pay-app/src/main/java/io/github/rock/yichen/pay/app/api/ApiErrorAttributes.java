package io.github.rock.yichen.pay.app.api;

import java.util.Map;
import org.springframework.boot.web.error.ErrorAttributeOptions;
import org.springframework.boot.webmvc.error.DefaultErrorAttributes;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.WebRequest;

/**
 * 让 Spring 兜底错误出口也带契约承诺的 {@code message}（ADR 0191）。
 *
 * <p>未映射路径的 404、方法不支持的 405、CSRF 拒绝的 403、未捕获异常的 500 都不经过
 * {@code ApiExceptionHandler}，直接由 Spring Boot 的 {@code /error} 渲染。它的原生 body 是
 * {@code {timestamp,status,error,path}}，没有 {@code message}，而契约 {@code ErrorResponse}
 * 把 {@code message} 列为必填；前端读不到 message 就退化成 axios 的英文串。
 *
 * <p>这里继承 {@link DefaultErrorAttributes} 并把 {@code message} 补上，原生字段全部保留
 * （契约没有 {@code additionalProperties: false}，多字段不违约）。Spring Boot 的错误处理自动配置是
 * {@code @ConditionalOnMissingBean(ErrorAttributes.class)}，声明本 Bean 即接管默认实现。
 */
@Component
public class ApiErrorAttributes extends DefaultErrorAttributes {

    private static final String NO_MESSAGE = "No message available";

    @Override
    public Map<String, Object> getErrorAttributes(WebRequest webRequest, ErrorAttributeOptions options) {
        Map<String, Object> attributes = super.getErrorAttributes(webRequest, options);
        Object existing = attributes.get("message");
        // DefaultErrorAttributes 在拿不到具体异常消息时会放英文占位串 "No message available"，
        // 对调用方等于没有 message；一并换成中文默认。
        if (existing == null || existing.toString().isBlank() || NO_MESSAGE.equals(existing.toString())) {
            attributes.put("message", StatusMessages.defaultMessage(statusOf(attributes)));
        }
        return attributes;
    }

    private static HttpStatusCode statusOf(Map<String, Object> attributes) {
        Object status = attributes.get("status");
        if (status instanceof Integer code) {
            return HttpStatusCode.valueOf(code);
        }
        return HttpStatus.INTERNAL_SERVER_ERROR;
    }
}
