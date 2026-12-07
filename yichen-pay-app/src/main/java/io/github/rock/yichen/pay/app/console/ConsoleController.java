package io.github.rock.yichen.pay.app.console;

import io.github.rock.yichen.pay.app.reconciliation.ReconciliationService;
import io.github.rock.yichen.pay.app.security.ApiKeyHasher;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;

/**
 * 控制台接口：登录后按会话访问，数据按登录用户所属商户隔离。
 * 平台管理员可查看全部商户数据，并额外访问商户列表。
 */
@RestController
@RequestMapping("/api/console")
public class ConsoleController {

    private final AuthenticationManager authenticationManager;
    private final SecurityContextRepository securityContextRepository;
    private final ConsoleQueryRepository queryRepository;
    private final ConsoleAdminRepository adminRepository;
    private final MerchantApiKeyRepository merchantApiKeyRepository;
    private final PasswordEncoder passwordEncoder;
    private final ReconciliationService reconciliationService;
    private final Clock clock;

    public ConsoleController(AuthenticationManager authenticationManager,
                             SecurityContextRepository securityContextRepository,
                             ConsoleQueryRepository queryRepository,
                             ConsoleAdminRepository adminRepository,
                             MerchantApiKeyRepository merchantApiKeyRepository,
                             PasswordEncoder passwordEncoder,
                             ReconciliationService reconciliationService,
                             Clock clock) {
        this.authenticationManager = authenticationManager;
        this.securityContextRepository = securityContextRepository;
        this.queryRepository = queryRepository;
        this.adminRepository = adminRepository;
        this.merchantApiKeyRepository = merchantApiKeyRepository;
        this.passwordEncoder = passwordEncoder;
        this.reconciliationService = reconciliationService;
        this.clock = clock;
    }

    @PostMapping("/auth/login")
    public ConsoleViews.UserView login(@RequestBody ConsoleViews.LoginRequest request,
                                       HttpServletRequest httpRequest,
                                       HttpServletResponse httpResponse) {
        Authentication authentication = authenticationManager.authenticate(
                UsernamePasswordAuthenticationToken.unauthenticated(request.username(), request.password()));

        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
        httpRequest.getSession(true);
        securityContextRepository.saveContext(context, httpRequest, httpResponse);

        return ConsoleViews.UserView.from((ConsoleUser) authentication.getPrincipal());
    }

    @PostMapping("/auth/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(HttpServletRequest request) {
        SecurityContextHolder.clearContext();
        HttpSession session = request.getSession(false);
        if (session != null) {
            session.invalidate();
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

    @GetMapping("/payments")
    public ConsoleViews.PageResponse<ConsoleViews.PaymentRow> listPayments(
            @AuthenticationPrincipal ConsoleUser user,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String merchantOrderNo) {
        String merchantId = tenantScope(user);
        return queryRepository.listPayments(merchantId, blankToNull(status), blankToNull(merchantOrderNo),
                Math.max(page, 0), Math.min(Math.max(size, 1), 100));
    }

    @GetMapping("/payments/{id}")
    public ConsoleViews.PaymentRow getPayment(@AuthenticationPrincipal ConsoleUser user,
                                              @PathVariable String id) {
        String merchantId = tenantScope(user);
        return queryRepository.findPayment(id, merchantId)
                .orElseThrow(() -> new NoSuchElementException("支付单不存在: " + id));
    }

    @GetMapping("/merchants")
    public List<ConsoleViews.MerchantRow> listMerchants() {
        return queryRepository.listMerchants();
    }

    @PostMapping("/merchants")
    @ResponseStatus(HttpStatus.CREATED)
    public ConsoleViews.MerchantRow createMerchant(@RequestBody ConsoleViews.CreateMerchantRequest request) {
        String code = requireText(request.code(), "商户编码不能为空");
        String name = requireText(request.name(), "商户名称不能为空");
        String id = "MRC-" + UUID.randomUUID().toString().replace("-", "");
        if (!adminRepository.insertMerchant(id, code, name)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "商户编码已存在");
        }
        return new ConsoleViews.MerchantRow(id, code, name, "ACTIVE");
    }

    @GetMapping("/merchants/{merchantId}/api-keys")
    public List<ConsoleViews.ApiKeyRow> listApiKeys(@PathVariable String merchantId) {
        if (!adminRepository.merchantExists(merchantId)) {
            throw new NoSuchElementException("商户不存在: " + merchantId);
        }
        return merchantApiKeyRepository.listByMerchant(merchantId).stream()
                .map(key -> new ConsoleViews.ApiKeyRow(key.id(), key.merchantId(), key.name(),
                        key.keyPrefix(), key.status(), key.createdAt(), key.revokedAt()))
                .toList();
    }

    /** 创建后明文只在本响应中返回一次，服务端仅保存摘要。 */
    @PostMapping("/merchants/{merchantId}/api-keys")
    @ResponseStatus(HttpStatus.CREATED)
    public ConsoleViews.CreateApiKeyResponse createApiKey(
            @PathVariable String merchantId, @RequestBody ConsoleViews.CreateApiKeyRequest request) {
        if (!adminRepository.merchantExists(merchantId)) {
            throw new IllegalArgumentException("商户不存在: " + merchantId);
        }
        String name = requireText(request.name(), "密钥名称不能为空");
        String plaintext = ApiKeyHasher.generate();
        String keyPrefix = ApiKeyHasher.prefix(plaintext);
        String id = "KEY-" + UUID.randomUUID().toString().replace("-", "");
        Instant now = clock.instant();
        merchantApiKeyRepository.insert(id, merchantId, name, keyPrefix, ApiKeyHasher.sha256Hex(plaintext), now);
        return new ConsoleViews.CreateApiKeyResponse(id, merchantId, name, keyPrefix, "ACTIVE", now, plaintext);
    }

    @PostMapping("/api-keys/{id}/revoke")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revokeApiKey(@PathVariable String id) {
        if (!merchantApiKeyRepository.revoke(id, clock.instant())) {
            throw new NoSuchElementException("API Key 不存在或已吊销: " + id);
        }
    }

    @PostMapping("/users")
    @ResponseStatus(HttpStatus.CREATED)
    public ConsoleViews.UserRow createUser(@RequestBody ConsoleViews.CreateUserRequest request) {
        String merchantId = requireText(request.merchantId(), "商户不能为空");
        String username = requireText(request.username(), "用户名不能为空");
        String password = requireText(request.password(), "密码不能为空");
        if (!adminRepository.merchantExists(merchantId)) {
            throw new IllegalArgumentException("商户不存在: " + merchantId);
        }
        String id = "USR-" + UUID.randomUUID().toString().replace("-", "");
        if (!adminRepository.insertUser(id, merchantId, username, passwordEncoder.encode(password))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "用户名已存在");
        }
        return new ConsoleViews.UserRow(id, username, "MERCHANT_USER", merchantId, true);
    }

    @GetMapping("/users")
    public List<ConsoleViews.UserRow> listUsers(@AuthenticationPrincipal ConsoleUser user,
                                                @RequestParam(required = false) String merchantId) {
        String tenant = user.platformAdmin() ? blankToNull(merchantId) : tenantScope(user);
        return adminRepository.listUsers(tenant);
    }

    @GetMapping("/refunds")
    public ConsoleViews.PageResponse<ConsoleViews.RefundRow> listRefunds(
            @AuthenticationPrincipal ConsoleUser user,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String status) {
        return queryRepository.listRefunds(tenantScope(user), blankToNull(status),
                Math.max(page, 0), Math.min(Math.max(size, 1), 100));
    }

    @GetMapping("/reconciliation/batches")
    public ConsoleViews.PageResponse<ConsoleViews.ReconBatchRow> listReconciliationBatches(
            @AuthenticationPrincipal ConsoleUser user,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return queryRepository.listReconBatches(tenantScope(user), Math.max(page, 0),
                Math.min(Math.max(size, 1), 100));
    }

    @GetMapping("/reconciliation/batches/{batchId}")
    public ReconciliationService.BatchDetail getReconciliationBatch(
            @AuthenticationPrincipal ConsoleUser user, @PathVariable String batchId) {
        return reconciliationService.queryBatch(batchId, tenantScope(user));
    }

    /** 平台管理员视为无租户限制；商户用户必须绑定商户，否则拒绝，避免误查全量。 */
    private static String tenantScope(ConsoleUser user) {
        if (user.platformAdmin()) {
            return null;
        }
        if (user.merchantId() == null || user.merchantId().isBlank()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "账号未绑定商户");
        }
        return user.merchantId();
    }

    private static String requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
        return value;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
