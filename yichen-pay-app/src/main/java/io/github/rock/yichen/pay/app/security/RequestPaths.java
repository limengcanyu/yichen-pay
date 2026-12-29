package io.github.rock.yichen.pay.app.security;

import jakarta.servlet.http.HttpServletRequest;

/**
 * 请求路径的唯一口径：**相对 context-path 的路径**（ADR 0202）。
 * <p>
 * {@code HttpServletRequest#getRequestURI()} 返回含 context-path 的完整路径，Spring Security 的
 * {@code requestMatchers} 匹配的是 servletPath 域（不含 context-path）。四个自研过滤器此前都用
 * {@code getRequestURI()} 判前缀，而 {@code server.servlet.context-path} 一直是空，两个口径恰好同值，
 * 于是「不一致」这件事从没被任何测试或脚本碰到。
 * <p>
 * 这个键一旦非空（应用挂在 {@code /pay} 下），{@code getRequestURI()} 变成 {@code /pay/api/payments}，
 * {@link ApiPaths#matches} 判不中，{@code shouldNotFilter} 返回 {@code true}——开放 API 的 API Key
 * 鉴权、IP 限流、商户配额、Actuator 运维密钥保护同时静默关闭，而 Security 那条
 * {@code anyRequest().permitAll()} 本来就不管 {@code /api/**}。
 * <p>
 * 不用 {@code getServletPath()}：它返回什么取决于容器如何映射 {@code DispatcherServlet}（Boot 注册在
 * {@code /}），是容器行为而不是规范写死的值；自己剥 {@code getContextPath()} 才是 Servlet 规范里的确定关系。
 */
public final class RequestPaths {

    private RequestPaths() {}

    /**
     * 剥掉 context-path 并规范化后的路径，始终以 {@code /} 开头、无重复斜杠、无尾部斜杠（根为 {@code /}）。
     * <p>
     * 前缀相关的一切判定（{@link ApiPaths}、{@link ActuatorPaths}）只接受这个返回值。
     */
    public static String path(HttpServletRequest request) {
        if (request == null) {
            return "/";
        }
        return relative(request.getRequestURI(), request.getContextPath());
    }

    /** 同上，入参是裸 URI 与 context-path，便于单测与过滤器之外调用。 */
    public static String relative(String requestUri, String contextPath) {
        String path = requestUri == null ? "" : requestUri;
        String context = contextPath == null ? "" : contextPath;
        if (!context.isEmpty() && !"/".equals(context)) {
            String prefix = context.endsWith("/") ? context.substring(0, context.length() - 1) : context;
            if (path.equals(prefix)) {
                path = "";
            } else if (path.startsWith(prefix + "/")) {
                path = path.substring(prefix.length());
            }
            // 不以该前缀开头时不猜：按原样返回，让判据自然判不中（宁可 401/404 也不要错放）
        }
        return normalize(path);
    }

    private static String normalize(String path) {
        if (path == null || path.isEmpty()) {
            return "/";
        }
        StringBuilder sb = new StringBuilder(path.length() + 1);
        if (path.charAt(0) != '/') {
            sb.append('/');
        }
        boolean lastSlash = false;
        for (int i = 0; i < path.length(); i++) {
            char c = path.charAt(i);
            if (c == '/') {
                if (lastSlash) {
                    continue;
                }
                lastSlash = true;
            } else {
                lastSlash = false;
            }
            sb.append(c);
        }
        if (sb.length() > 1 && sb.charAt(sb.length() - 1) == '/') {
            sb.setLength(sb.length() - 1);
        }
        return sb.toString();
    }
}
