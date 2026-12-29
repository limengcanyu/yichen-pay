package io.github.rock.yichen.pay.app.console;

import io.github.rock.yichen.pay.app.security.ActuatorPaths;
import io.github.rock.yichen.pay.app.security.ApiPaths;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.stream.Stream;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;

/**
 * 控制台会话认证：账号密码登录，会话 Cookie + CSRF 保护。
 *
 * <p>开放 API（/api/payments 等）仍由 ApiKeyFilter 鉴权，渠道通知保持公开，
 * 因此这里对非控制台路径放行，并关闭这些路径的 CSRF 校验，避免影响服务端到服务端调用。</p>
 */
@Configuration
@EnableWebSecurity
public class ConsoleSecurityConfig {

    /**
     * CSRF 放行清单从 {@link ApiPaths} 与 {@link ActuatorPaths} 派生（ADR 0198 / 0199）：受鉴权保护的
     * 开放 API 走 API Key、渠道通知由适配器验签、Actuator 走运维密钥，都不该被控制台的 CSRF 拦成 403。
     */
    private String[] csrfFreePaths() {
        return Stream.concat(
                        Stream.concat(ApiPaths.PROTECTED.stream(), ApiPaths.PUBLIC.stream()),
                        Stream.of(actuatorPaths.base()))
                .map(prefix -> prefix + "/**")
                .toArray(String[]::new);
    }

    /**
     * 匿名可达清单同样从 {@link ApiPaths} 派生：唯一公开的开放 API 前缀由渠道适配器自己验签，
     * 这条安全链不再列第二遍。
     */
    private static String[] publicPaths() {
        return ApiPaths.PUBLIC.stream().map(prefix -> prefix + "/**").toArray(String[]::new);
    }

    private final ActuatorPaths actuatorPaths;

    public ConsoleSecurityConfig(ActuatorPaths actuatorPaths) {
        this.actuatorPaths = actuatorPaths;
    }

    @Bean
    public SecurityFilterChain consoleSecurityFilterChain(
            HttpSecurity http,
            SecurityContextRepository contextRepository,
            @Value("${server.servlet.session.cookie.same-site:Lax}") String cookieSameSite,
            @Value("${server.servlet.session.cookie.secure:false}") boolean cookieSecure)
            throws Exception {
        http.securityContext(security -> security.securityContextRepository(contextRepository))
                .csrf(csrf -> csrf.csrfTokenRepository(csrfTokenRepository(cookieSameSite, cookieSecure))
                        .csrfTokenRequestHandler(new CsrfTokenRequestAttributeHandler())
                        .ignoringRequestMatchers(csrfFreePaths()))
                .authorizeHttpRequests(auth -> auth.requestMatchers(
                                actuatorPaths.health(), actuatorPaths.health() + "/**")
                        .permitAll()
                        .requestMatchers(publicPaths())
                        .permitAll()
                        .requestMatchers("/api/console/auth/login", "/api/console/auth/csrf")
                        .permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/console/merchants", "/api/console/users")
                        .hasRole("PLATFORM_ADMIN")
                        .requestMatchers(HttpMethod.POST, "/api/console/merchants/*/status")
                        .hasRole("PLATFORM_ADMIN")
                        .requestMatchers(HttpMethod.POST, "/api/console/merchants/*/quota")
                        .hasRole("PLATFORM_ADMIN")
                        .requestMatchers(HttpMethod.GET, "/api/console/merchants")
                        .hasRole("PLATFORM_ADMIN")
                        .requestMatchers("/api/console/merchants/*/api-keys", "/api/console/merchants/*/webhook")
                        .hasRole("PLATFORM_ADMIN")
                        .requestMatchers(HttpMethod.GET, "/api/console/api-keys")
                        .authenticated()
                        .requestMatchers(
                                HttpMethod.POST, "/api/console/api-keys/*/rotate", "/api/console/api-keys/*/revoke")
                        .authenticated()
                        .requestMatchers("/api/console/api-keys/**")
                        .hasRole("PLATFORM_ADMIN")
                        .requestMatchers(
                                HttpMethod.POST,
                                "/api/console/reconciliation/batches",
                                "/api/console/reconciliation/batches/*/rerun",
                                "/api/console/reconciliation/tickets/*/resolve",
                                // 批量处理必须单独列：上一行只匹配一段路径，新路径会落到 /api/console/** 的
                                // authenticated()，等于让商户关掉任意工单（ADR 0073）
                                "/api/console/reconciliation/tickets/resolve")
                        .hasRole("PLATFORM_ADMIN")
                        .requestMatchers(
                                "/api/console/reconciliation/statements", "/api/console/reconciliation/rerun-logs")
                        .hasRole("PLATFORM_ADMIN")
                        .requestMatchers("/api/console/audit-logs")
                        .hasRole("PLATFORM_ADMIN")
                        // 订阅、账单与扣款尝试按商户切片对商户只读开放；重扣会真实发起渠道扣款，只允许平台管理员
                        .requestMatchers(
                                HttpMethod.GET,
                                "/api/console/billing/subscriptions",
                                "/api/console/billing/subscriptions/*",
                                "/api/console/billing/subscriptions/*/plan-quote",
                                "/api/console/billing/invoices",
                                "/api/console/billing/invoices/*",
                                "/api/console/billing/charge-attempts",
                                "/api/console/billing/charge-attempts/summary")
                        .authenticated()
                        // 取消、结束试用、暂停/恢复、手动出账、换卡、换套餐、账单作废与扣款回查是商户自助动作，
                        // 不扣钱；越权由用例层按 404 拒绝
                        .requestMatchers(HttpMethod.DELETE, "/api/console/billing/subscriptions/*/plan-change")
                        .authenticated()
                        .requestMatchers(
                                HttpMethod.POST,
                                "/api/console/billing/subscriptions/*/cancel",
                                "/api/console/billing/subscriptions/*/activate",
                                "/api/console/billing/subscriptions/*/pause",
                                "/api/console/billing/subscriptions/*/resume",
                                "/api/console/billing/subscriptions/*/invoices",
                                "/api/console/billing/subscriptions/*/payment-method",
                                "/api/console/billing/subscriptions/*/plan",
                                "/api/console/billing/invoices/*/void",
                                // 回查只读渠道、绝不再扣一次，与「立即回查」同档对商户开放（ADR 0116）
                                "/api/console/billing/charge-attempts/*/recover")
                        .authenticated()
                        // 关单是撤回未支付的单、不动钱，商户自助；越权由用例层按 404 拒绝（ADR 0083）
                        .requestMatchers(HttpMethod.POST, "/api/console/payments/*/close")
                        .authenticated()
                        // 退款卡单重放是商户自助动作：按原退款单号调渠道，渠道幂等不会重复退款，
                        // 后台补偿任务本来每分钟就做同一件事（ADR 0117）
                        .requestMatchers(HttpMethod.POST, "/api/console/refunds/*/replay")
                        .authenticated()
                        // 补账会真实写入账本凭证，比结案严一档，只给平台管理员（ADR 0123）。
                        // 必须排在下一条 manual-reviews/*/revoke 的 authenticated 组之前：Spring 按声明顺序匹配
                        .requestMatchers(HttpMethod.POST, "/api/console/manual-reviews/*/ledger-entry")
                        .hasRole("PLATFORM_ADMIN")
                        // 红冲同样动账本，与补账同档（ADR 0124）；单独前缀，也必须在 /** 之前
                        .requestMatchers(HttpMethod.POST, "/api/console/ledger/**")
                        .hasRole("PLATFORM_ADMIN")
                        // 凭证下钻是只读，但与 ledger-integrity 同档只给管理员：它是运营排查账务的工具，
                        // 分录明细不宜下放到商户（ADR 0131）
                        .requestMatchers(HttpMethod.GET, "/api/console/ledger/**")
                        .hasRole("PLATFORM_ADMIN")
                        // 人工结案只记「人核过了」，不动单据状态、不动钱，商户自助；
                        // 撤销同理，撤销后告警自动恢复（ADR 0119）
                        .requestMatchers(
                                HttpMethod.POST,
                                "/api/console/payments/*/manual-review",
                                "/api/console/refunds/*/manual-review",
                                "/api/console/manual-reviews/*/revoke")
                        .authenticated()
                        // 结算批次的生成、出账与作废是运营动作；列表、详情与确认对商户开放
                        // （确认只是「这批数我认了」，不扣钱、不动账本，越权由用例层按 404 拒绝，ADR 0092）
                        // 出账会真实改动账本余额，必须比确认严一档（ADR 0093）
                        .requestMatchers(
                                HttpMethod.POST,
                                "/api/console/settlements",
                                // 批量出单是跨商户的运营动作，商户用户走单份生成（ADR 0101 决策 4）
                                "/api/console/settlements/monthly/statements/batch",
                                "/api/console/settlements/*/void",
                                "/api/console/settlements/*/settle",
                                "/api/console/settlements/*/reverse")
                        .hasRole("PLATFORM_ADMIN")
                        // 出单覆盖（ADR 0103）与整月漂移体检（ADR 0107）都是跨商户的运营视图，只给平台管理员。
                        // 这两条此前只靠方法体里的 tenantScope 判断按 403 拒绝：coverage 的 matcher 被错写成
                        // POST，从未命中过；drift-scan 压根没有 matcher。门禁必须写成配置（ADR 0196），
                        // 方法体里的判断保留作纵深防御
                        .requestMatchers(
                                HttpMethod.GET,
                                "/api/console/settlements/monthly/statements/coverage",
                                "/api/console/settlements/monthly/statements/drift-scan")
                        .hasRole("PLATFORM_ADMIN")
                        // 账本一致性巡检刻意只给平台管理员（ADR 0063）：账本异常属平台运维职责，
                        // 修复必然要平台介入，因此不要把它补进上面的商户只读组
                        .requestMatchers("/api/console/billing/**")
                        .hasRole("PLATFORM_ADMIN")
                        // 下面这组写入口此前只靠末尾 `/api/console/**` 的 authenticated() 兜着：商户能用，
                        // 但配置里看不出有人审核过，新增写入口也会同样静默开放（ADR 0204）
                        .requestMatchers(HttpMethod.POST, "/api/console/auth/logout")
                        .authenticated()
                        // 回查只读渠道、绝不再扣一次，与 charge-attempts/*/recover 同档（ADR 0116）
                        .requestMatchers(HttpMethod.POST, "/api/console/payments/*/recover")
                        .authenticated()
                        // 套餐归商户：建、归档、追加价目、把存量订阅迁到新价目都由商户自助，越权由用例层 404
                        .requestMatchers(
                                HttpMethod.POST,
                                "/api/console/plans",
                                "/api/console/plans/*/archive",
                                "/api/console/plans/*/prices",
                                "/api/console/plans/*/price-migrations")
                        .authenticated()
                        // 确认只是「这批数我认了」，单份出单与单批快照是商户自助动作；
                        // 批量出单、出账、作废仍在上面的 PLATFORM_ADMIN 组（ADR 0092 / 0093 / 0101）
                        .requestMatchers(
                                HttpMethod.POST,
                                "/api/console/settlements/*/confirm",
                                "/api/console/settlements/*/statements",
                                "/api/console/settlements/monthly/statements")
                        .authenticated()
                        // 重试死信投递：管理员可重试全部，商户用户仅本商户（越权 404，ADR 0019）
                        .requestMatchers(HttpMethod.POST, "/api/console/webhook/deliveries/*/retry")
                        .authenticated()
                        // 兜底只管读：控制台下所有 GET / HEAD 放给登录用户（商户按租户切片，ADR 0196），
                        // 写方法必须自己有一条门禁；没声明的写方法一律 403，而不是静默对所有人开放（ADR 0204）
                        .requestMatchers(HttpMethod.GET, "/api/console/**")
                        .authenticated()
                        .requestMatchers(HttpMethod.HEAD, "/api/console/**")
                        .authenticated()
                        .requestMatchers("/api/console/**")
                        .denyAll()
                        .anyRequest()
                        .permitAll())
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED))
                .exceptionHandling(handler -> handler.authenticationEntryPoint((request, response, ex) ->
                                writeJson(response, HttpServletResponse.SC_UNAUTHORIZED, "未登录或会话已过期"))
                        .accessDeniedHandler((request, response, ex) ->
                                writeJson(response, HttpServletResponse.SC_FORBIDDEN, "无权访问")));
        return http.build();
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public SecurityContextRepository securityContextRepository() {
        return new HttpSessionSecurityContextRepository();
    }

    @Bean
    public AuthenticationManager authenticationManager(AuthenticationConfiguration configuration) throws Exception {
        return configuration.getAuthenticationManager();
    }

    private CookieCsrfTokenRepository csrfTokenRepository(String cookieSameSite, boolean cookieSecure) {
        CookieCsrfTokenRepository repository = CookieCsrfTokenRepository.withHttpOnlyFalse();
        repository.setCookieCustomizer(
                cookie -> cookie.sameSite(cookieSameSite).secure(cookieSecure).path("/"));
        return repository;
    }

    private static void writeJson(HttpServletResponse response, int status, String message) throws IOException {
        response.setStatus(status);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType("application/json");
        response.getWriter().write("{\"message\":\"" + message + "\"}");
    }
}
