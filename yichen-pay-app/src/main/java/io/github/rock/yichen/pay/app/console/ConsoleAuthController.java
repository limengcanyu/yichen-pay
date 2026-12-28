package io.github.rock.yichen.pay.app.console;

import io.github.rock.yichen.pay.app.security.ConsoleLoginAttemptLimiter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 控制台登录会话：登录、登出、当前用户与 CSRF 令牌。 */
@RestController
@RequestMapping("/api/console")
public class ConsoleAuthController {

    private final AuthenticationManager authenticationManager;
    private final SecurityContextRepository securityContextRepository;
    private final ConsoleLoginAttemptLimiter loginAttemptLimiter;
    private final ConsoleAuditRecorder auditRecorder;

    public ConsoleAuthController(
            AuthenticationManager authenticationManager,
            SecurityContextRepository securityContextRepository,
            ConsoleLoginAttemptLimiter loginAttemptLimiter,
            ConsoleAuditRecorder auditRecorder) {
        this.authenticationManager = authenticationManager;
        this.securityContextRepository = securityContextRepository;
        this.loginAttemptLimiter = loginAttemptLimiter;
        this.auditRecorder = auditRecorder;
    }

    @PostMapping("/auth/login")
    public ConsoleViews.UserView login(
            @RequestBody ConsoleViews.LoginRequest request,
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse) {
        String clientIp = httpRequest.getRemoteAddr();
        loginAttemptLimiter.ensureAllowed(clientIp);

        Authentication authentication;
        try {
            authentication = authenticationManager.authenticate(
                    UsernamePasswordAuthenticationToken.unauthenticated(request.username(), request.password()));
        } catch (AuthenticationException ex) {
            loginAttemptLimiter.recordFailure(clientIp);
            throw ex;
        }
        loginAttemptLimiter.reset(clientIp);

        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
        httpRequest.getSession(true);
        // 登录后换发会话 ID，阻断会话固定：攻击者预先植入的 ID 在认证后立即失效。
        httpRequest.changeSessionId();
        securityContextRepository.saveContext(context, httpRequest, httpResponse);

        ConsoleUser user = (ConsoleUser) authentication.getPrincipal();
        // 成功登录必须留痕（ADR 0195）：账号被借用时，审计是唯一能把「谁在什么时候进来」说清的地方。
        auditRecorder.record(
                authentication,
                AuditAction.CONSOLE_LOGIN,
                "CONSOLE_USER",
                user.id(),
                user.merchantId(),
                "ip=" + clientIp);
        return ConsoleViews.UserView.from(user);
    }

    @PostMapping("/auth/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(HttpServletRequest request) {
        // 先取认证再清上下文（ADR 0195）：clearContext 之后就拿不到是谁退出的。
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        ConsoleUser user = authentication != null && authentication.getPrincipal() instanceof ConsoleUser consoleUser
                ? consoleUser
                : null;
        SecurityContextHolder.clearContext();
        HttpSession session = request.getSession(false);
        if (session != null) {
            session.invalidate();
        }
        if (user != null) {
            // 未登录的登出不记录：那是幂等 no-op，没有 actor 可写。
            auditRecorder.record(
                    authentication,
                    AuditAction.CONSOLE_LOGOUT,
                    "CONSOLE_USER",
                    user.id(),
                    user.merchantId(),
                    "ip=" + request.getRemoteAddr());
        }
    }

    @GetMapping("/auth/me")
    public ConsoleViews.UserView me(@AuthenticationPrincipal ConsoleUser user) {
        return ConsoleViews.UserView.from(user);
    }

    /** 前端在登录前获取 CSRF 令牌；令牌同时写入 XSRF-TOKEN Cookie。 */
    @GetMapping("/auth/csrf")
    public ConsoleViews.CsrfResponse csrf(CsrfToken token) {
        return new ConsoleViews.CsrfResponse(token.getToken());
    }
}
