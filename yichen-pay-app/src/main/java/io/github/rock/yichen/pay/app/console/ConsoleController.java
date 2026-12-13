package io.github.rock.yichen.pay.app.console;

import io.github.rock.yichen.pay.app.audit.AuditLogRepository;
import io.github.rock.yichen.pay.app.reconciliation.ChannelStatementImportService;
import io.github.rock.yichen.pay.app.reconciliation.ReconciliationService;
import io.github.rock.yichen.pay.app.security.ApiKeyHasher;
import io.github.rock.yichen.pay.app.webhook.MerchantWebhookConfigRepository;
import io.github.rock.yichen.pay.app.webhook.WebhookDeliveryRetryService;
import io.github.rock.yichen.pay.app.webhook.WebhookProperties;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * 控制台接口：登录后按会话访问，数据按登录用户所属商户隔离。
 * 平台管理员可查看全部商户数据，并额外访问商户列表。
 */
@RestController
@RequestMapping("/api/console")
public class ConsoleController {

    private static final Logger LOG = LoggerFactory.getLogger(ConsoleController.class);
    private static final int AUDIT_DETAIL_MAX_LENGTH = 500;

    private final AuthenticationManager authenticationManager;
    private final SecurityContextRepository securityContextRepository;
    private final ConsoleQueryRepository queryRepository;
    private final ConsoleAdminRepository adminRepository;
    private final MerchantApiKeyRepository merchantApiKeyRepository;
    private final MerchantWebhookConfigRepository webhookConfigRepository;
    private final WebhookDeliveryRetryService webhookDeliveryRetryService;
    private final WebhookProperties webhookProperties;
    private final PasswordEncoder passwordEncoder;
    private final ReconciliationService reconciliationService;
    private final ChannelStatementImportService statementImportService;
    private final AuditLogRepository auditLogRepository;
    /** 控制台对账展示与 CSV 导出的业务日时区。 */
    private final ZoneId reconciliationZone;

    private final Clock clock;

    public ConsoleController(
            AuthenticationManager authenticationManager,
            SecurityContextRepository securityContextRepository,
            ConsoleQueryRepository queryRepository,
            ConsoleAdminRepository adminRepository,
            MerchantApiKeyRepository merchantApiKeyRepository,
            MerchantWebhookConfigRepository webhookConfigRepository,
            WebhookDeliveryRetryService webhookDeliveryRetryService,
            WebhookProperties webhookProperties,
            PasswordEncoder passwordEncoder,
            ReconciliationService reconciliationService,
            ChannelStatementImportService statementImportService,
            AuditLogRepository auditLogRepository,
            @Value("${yichen.reconciliation.zone:Asia/Shanghai}") String reconciliationZone,
            Clock clock) {
        this.authenticationManager = authenticationManager;
        this.securityContextRepository = securityContextRepository;
        this.queryRepository = queryRepository;
        this.adminRepository = adminRepository;
        this.merchantApiKeyRepository = merchantApiKeyRepository;
        this.webhookConfigRepository = webhookConfigRepository;
        this.webhookDeliveryRetryService = webhookDeliveryRetryService;
        this.webhookProperties = webhookProperties;
        this.passwordEncoder = passwordEncoder;
        this.reconciliationService = reconciliationService;
        this.statementImportService = statementImportService;
        this.auditLogRepository = auditLogRepository;
        this.reconciliationZone = ZoneId.of(reconciliationZone);
        this.clock = clock;
    }

    @PostMapping("/auth/login")
    public ConsoleViews.UserView login(
            @RequestBody ConsoleViews.LoginRequest request,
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
        return queryRepository.listPayments(
                merchantId,
                blankToNull(status),
                blankToNull(merchantOrderNo),
                Math.max(page, 0),
                Math.min(Math.max(size, 1), 100));
    }

    @GetMapping("/payments/{id}")
    public ConsoleViews.PaymentRow getPayment(@AuthenticationPrincipal ConsoleUser user, @PathVariable String id) {
        String merchantId = tenantScope(user);
        return queryRepository
                .findPayment(id, merchantId)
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
        return new ConsoleViews.MerchantRow(id, code, name, "ACTIVE", null);
    }

    /** 停用或恢复商户；停用后该商户的 API Key 调用开放接口立即被拒。 */
    @PostMapping("/merchants/{merchantId}/status")
    public ConsoleViews.MerchantRow updateMerchantStatus(
            @PathVariable String merchantId,
            @RequestBody ConsoleViews.UpdateMerchantStatusRequest request,
            Authentication authentication) {
        String status = requireText(request.status(), "商户状态不能为空");
        if (!"ACTIVE".equals(status) && !"SUSPENDED".equals(status)) {
            throw new IllegalArgumentException("商户状态只能是 ACTIVE 或 SUSPENDED");
        }
        if (!adminRepository.updateMerchantStatus(merchantId, status)) {
            throw new NoSuchElementException("商户不存在: " + merchantId);
        }
        audit(authentication, "MERCHANT_STATUS_UPDATE", "MERCHANT", merchantId, merchantId, "status=" + status);
        return adminRepository
                .findMerchant(merchantId)
                .orElseThrow(() -> new IllegalStateException("商户查询失败: " + merchantId));
    }

    /** 配置商户独立配额；为空或 0 表示跟随全局配置，负数非法。 */
    @PostMapping("/merchants/{merchantId}/quota")
    public ConsoleViews.MerchantRow updateMerchantQuota(
            @PathVariable String merchantId,
            @RequestBody ConsoleViews.UpdateMerchantQuotaRequest request,
            Authentication authentication) {
        Integer quota = request.rateLimitPerMinute();
        if (quota != null && quota < 0) {
            throw new IllegalArgumentException("商户配额不能为负数");
        }
        Integer normalized = quota == null || quota == 0 ? null : quota;
        if (!adminRepository.updateMerchantQuota(merchantId, normalized)) {
            throw new NoSuchElementException("商户不存在: " + merchantId);
        }
        audit(
                authentication,
                "MERCHANT_QUOTA_UPDATE",
                "MERCHANT",
                merchantId,
                merchantId,
                "rateLimitPerMinute=" + (normalized == null ? "global" : normalized));
        return adminRepository
                .findMerchant(merchantId)
                .orElseThrow(() -> new IllegalStateException("商户查询失败: " + merchantId));
    }

    @GetMapping("/merchants/{merchantId}/api-keys")
    public List<ConsoleViews.ApiKeyRow> listApiKeys(@PathVariable String merchantId) {
        if (!adminRepository.merchantExists(merchantId)) {
            throw new NoSuchElementException("商户不存在: " + merchantId);
        }
        return toApiKeyRows(merchantApiKeyRepository.listByMerchant(merchantId));
    }

    /** 商户用户查看本商户密钥；平台管理员按商户查询，见上方接口。 */
    @GetMapping("/api-keys")
    public List<ConsoleViews.ApiKeyRow> listOwnApiKeys(@AuthenticationPrincipal ConsoleUser user) {
        String merchantId = tenantScope(user);
        if (merchantId == null) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "平台管理员请按商户查询密钥");
        }
        return toApiKeyRows(merchantApiKeyRepository.listByMerchant(merchantId));
    }

    private static List<ConsoleViews.ApiKeyRow> toApiKeyRows(List<MerchantApiKeyRepository.ApiKeyRecord> keys) {
        return keys.stream()
                .map(key -> new ConsoleViews.ApiKeyRow(
                        key.id(),
                        key.merchantId(),
                        key.name(),
                        key.keyPrefix(),
                        key.status(),
                        key.createdAt(),
                        key.expiresAt(),
                        key.revokedAt()))
                .toList();
    }

    /** 创建后明文只在本响应中返回一次，服务端仅保存摘要。 */
    @PostMapping("/merchants/{merchantId}/api-keys")
    @ResponseStatus(HttpStatus.CREATED)
    public ConsoleViews.CreateApiKeyResponse createApiKey(
            @PathVariable String merchantId,
            @RequestBody ConsoleViews.CreateApiKeyRequest request,
            Authentication authentication) {
        if (!adminRepository.merchantExists(merchantId)) {
            throw new IllegalArgumentException("商户不存在: " + merchantId);
        }
        String name = requireText(request.name(), "密钥名称不能为空");
        Instant now = clock.instant();
        Instant expiresAt = requireFutureOrNull(request.expiresAt(), now);
        String plaintext = ApiKeyHasher.generate();
        String keyPrefix = ApiKeyHasher.prefix(plaintext);
        String id = "KEY-" + UUID.randomUUID().toString().replace("-", "");
        merchantApiKeyRepository.insert(
                id, merchantId, name, keyPrefix, ApiKeyHasher.sha256Hex(plaintext), now, expiresAt);
        audit(authentication, "API_KEY_ISSUE", "API_KEY", id, merchantId, "name=" + name);
        return new ConsoleViews.CreateApiKeyResponse(
                id, merchantId, name, keyPrefix, "ACTIVE", now, expiresAt, plaintext);
    }

    /** 轮换密钥：吊销旧密钥后按原商户与名称签发新密钥，旧密钥立即失效。 */
    @PostMapping("/api-keys/{id}/rotate")
    @Transactional
    public ConsoleViews.CreateApiKeyResponse rotateApiKey(
            @PathVariable String id,
            @RequestBody(required = false) ConsoleViews.RotateApiKeyRequest request,
            @AuthenticationPrincipal ConsoleUser user,
            Authentication authentication) {
        MerchantApiKeyRepository.ApiKeyRecord existing = merchantApiKeyRepository
                .findById(id)
                .orElseThrow(() -> new NoSuchElementException("API Key 不存在: " + id));
        requireKeyOwner(user, existing.merchantId(), id);
        if (!"ACTIVE".equals(existing.status())) {
            throw new IllegalArgumentException("仅 ACTIVE 状态的密钥可以轮换: " + id);
        }
        Instant now = clock.instant();
        Instant expiresAt = requireFutureOrNull(request == null ? null : request.expiresAt(), now);
        if (!merchantApiKeyRepository.revoke(id, now)) {
            throw new NoSuchElementException("API Key 不存在或已吊销: " + id);
        }
        String plaintext = ApiKeyHasher.generate();
        String keyPrefix = ApiKeyHasher.prefix(plaintext);
        String newId = "KEY-" + UUID.randomUUID().toString().replace("-", "");
        merchantApiKeyRepository.insert(
                newId,
                existing.merchantId(),
                existing.name(),
                keyPrefix,
                ApiKeyHasher.sha256Hex(plaintext),
                now,
                expiresAt);
        audit(authentication, "API_KEY_ROTATE", "API_KEY", id, existing.merchantId(), "newKeyId=" + newId);
        return new ConsoleViews.CreateApiKeyResponse(
                newId, existing.merchantId(), existing.name(), keyPrefix, "ACTIVE", now, expiresAt, plaintext);
    }

    @PostMapping("/api-keys/{id}/revoke")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revokeApiKey(
            @PathVariable String id, @AuthenticationPrincipal ConsoleUser user, Authentication authentication) {
        MerchantApiKeyRepository.ApiKeyRecord existing = merchantApiKeyRepository
                .findById(id)
                .orElseThrow(() -> new NoSuchElementException("API Key 不存在: " + id));
        requireKeyOwner(user, existing.merchantId(), id);
        if (!merchantApiKeyRepository.revoke(id, clock.instant())) {
            throw new NoSuchElementException("API Key 不存在或已吊销: " + id);
        }
        audit(authentication, "API_KEY_REVOKE", "API_KEY", id, existing.merchantId(), "");
    }

    /** 平台管理员可操作全部密钥；商户用户只能操作本商户密钥，越权按不存在处理。 */
    private static void requireKeyOwner(ConsoleUser user, String keyMerchantId, String keyId) {
        if (user.platformAdmin()) {
            return;
        }
        if (user.merchantId() == null || !user.merchantId().equals(keyMerchantId)) {
            throw new NoSuchElementException("API Key 不存在: " + keyId);
        }
    }

    /** 商户 Webhook 配置；secret 不回显，只返回是否已配置。 */
    @GetMapping("/merchants/{merchantId}/webhook")
    public ConsoleViews.WebhookConfigView getWebhookConfig(@PathVariable String merchantId) {
        requireMerchant(merchantId);
        return webhookConfigRepository
                .find(merchantId)
                .map(ConsoleController::toWebhookView)
                .orElse(new ConsoleViews.WebhookConfigView(merchantId, null, false, false, null, null));
    }

    /** 首次配置必须提供密钥；后续更新密钥留空表示沿用原密钥。 */
    @PutMapping("/merchants/{merchantId}/webhook")
    public ConsoleViews.WebhookConfigView updateWebhookConfig(
            @PathVariable String merchantId,
            @RequestBody ConsoleViews.UpdateWebhookConfigRequest request,
            Authentication authentication) {
        requireMerchant(merchantId);
        String endpoint = requireText(request.endpoint(), "Webhook 地址不能为空");
        if (!endpoint.startsWith("http://") && !endpoint.startsWith("https://")) {
            throw new IllegalArgumentException("Webhook 地址必须以 http:// 或 https:// 开头");
        }
        var existing = webhookConfigRepository.find(merchantId).orElse(null);
        String secret = request.secret();
        if (secret == null || secret.isBlank()) {
            if (existing == null || existing.secret().isBlank()) {
                throw new IllegalArgumentException("首次配置必须填写签名密钥");
            }
            secret = existing.secret();
        }
        boolean enabled = request.enabled() == null || request.enabled();
        webhookConfigRepository.upsert(merchantId, endpoint, secret, enabled, clock.instant());
        audit(
                authentication,
                "WEBHOOK_CONFIG_UPDATE",
                "MERCHANT_WEBHOOK",
                merchantId,
                merchantId,
                "enabled=" + enabled);
        return webhookConfigRepository
                .find(merchantId)
                .map(ConsoleController::toWebhookView)
                .orElseThrow(() -> new IllegalStateException("Webhook 配置保存失败: " + merchantId));
    }

    /** 投递积压概览：按状态计数、最老待投递时间与是否达到告警阈值；商户用户只看本商户。 */
    @GetMapping("/webhook/deliveries/summary")
    public ConsoleViews.WebhookDeliverySummary webhookDeliverySummary(@AuthenticationPrincipal ConsoleUser user) {
        ConsoleViews.WebhookDeliverySummary summary = queryRepository.webhookDeliverySummary(tenantScope(user));
        long oldestSeconds = summary.oldestPendingCreatedAt() == null
                ? 0
                : Math.max(
                        Duration.between(summary.oldestPendingCreatedAt(), clock.instant())
                                .getSeconds(),
                        0);
        boolean pendingBreach = webhookProperties.getAlertPendingSeconds() > 0
                && oldestSeconds >= webhookProperties.getAlertPendingSeconds();
        boolean deadBreach = webhookProperties.getAlertDeadThreshold() > 0
                && summary.dead() >= webhookProperties.getAlertDeadThreshold();
        return new ConsoleViews.WebhookDeliverySummary(
                summary.pending(),
                summary.sending(),
                summary.sent(),
                summary.dead(),
                summary.oldestPendingCreatedAt(),
                pendingBreach || deadBreach);
    }

    /** 平台管理员看全量，商户用户只看本商户事件的投递状态。 */
    @GetMapping("/webhook/deliveries")
    public ConsoleViews.PageResponse<ConsoleViews.WebhookDeliveryRow> listWebhookDeliveries(
            @AuthenticationPrincipal ConsoleUser user,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String status) {
        return queryRepository.listWebhookDeliveries(
                tenantScope(user), blankToNull(status), Math.max(page, 0), Math.min(Math.max(size, 1), 100));
    }

    /** 重新投递 DEAD 事件；商户用户只能重试本商户事件，越权按不存在处理。 */
    @PostMapping("/webhook/deliveries/{id}/retry")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void retryWebhookDelivery(
            @PathVariable String id, @AuthenticationPrincipal ConsoleUser user, Authentication authentication) {
        String merchantId = webhookDeliveryRetryService.retry(id, tenantScope(user));
        audit(authentication, "WEBHOOK_DELIVERY_RETRY", "OUTBOX_EVENT", id, merchantId, "手动重新入队");
    }

    private void requireMerchant(String merchantId) {
        if (!adminRepository.merchantExists(merchantId)) {
            throw new NoSuchElementException("商户不存在: " + merchantId);
        }
    }

    private static ConsoleViews.WebhookConfigView toWebhookView(MerchantWebhookConfigRepository.WebhookConfig config) {
        return new ConsoleViews.WebhookConfigView(
                config.merchantId(),
                config.endpoint(),
                config.enabled(),
                !config.secret().isBlank(),
                config.createdAt(),
                config.updatedAt());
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
    public List<ConsoleViews.UserRow> listUsers(
            @AuthenticationPrincipal ConsoleUser user, @RequestParam(required = false) String merchantId) {
        String tenant = user.platformAdmin() ? blankToNull(merchantId) : tenantScope(user);
        return adminRepository.listUsers(tenant);
    }

    @GetMapping("/refunds")
    public ConsoleViews.PageResponse<ConsoleViews.RefundRow> listRefunds(
            @AuthenticationPrincipal ConsoleUser user,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String status) {
        return queryRepository.listRefunds(
                tenantScope(user), blankToNull(status), Math.max(page, 0), Math.min(Math.max(size, 1), 100));
    }

    @GetMapping("/reconciliation/batches")
    public ConsoleViews.PageResponse<ConsoleViews.ReconBatchRow> listReconciliationBatches(
            @AuthenticationPrincipal ConsoleUser user,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return queryRepository.listReconBatches(tenantScope(user), Math.max(page, 0), Math.min(Math.max(size, 1), 100));
    }

    @GetMapping("/reconciliation/batches/{batchId}")
    public ReconciliationService.BatchDetail getReconciliationBatch(
            @AuthenticationPrincipal ConsoleUser user, @PathVariable String batchId) {
        return reconciliationService.queryBatch(batchId, tenantScope(user));
    }

    /** 平台管理员手动触发指定业务日对账；同一业务日重复触发返回已有批次。 */
    @PostMapping("/reconciliation/batches")
    public ReconciliationService.BatchSummary reconcileReconciliationBatch(
            @RequestParam("bizDate") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate bizDate,
            Authentication authentication) {
        ReconciliationService.BatchSummary summary = reconciliationService.reconcile(bizDate);
        audit(authentication, "RECON_BATCH_TRIGGER", "RECON_BATCH", summary.id(), "", "bizDate=" + bizDate);
        return summary;
    }

    /** 平台管理员查看指定业务日的渠道流水，provider 为空表示全部渠道。 */
    @GetMapping("/reconciliation/statements")
    public ConsoleViews.PageResponse<ConsoleViews.ChannelStatementRow> listChannelStatements(
            @RequestParam("bizDate") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate bizDate,
            @RequestParam(required = false) String provider,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        Instant from = bizDate.atStartOfDay(reconciliationZone).toInstant();
        Instant to = bizDate.plusDays(1).atStartOfDay(reconciliationZone).toInstant();
        return queryRepository.listChannelStatements(
                from, to, blankToNull(provider), Math.max(page, 0), Math.min(Math.max(size, 1), 100));
    }

    /** 平台管理员导入渠道流水，以 (provider, kind, bizNo) 幂等。 */
    @PostMapping("/reconciliation/statements")
    public ChannelStatementImportService.ImportResult importChannelStatements(
            @RequestParam(required = false) String provider,
            @RequestBody List<ChannelStatementImportService.StatementInput> statements,
            Authentication authentication) {
        ChannelStatementImportService.ImportResult result =
                statementImportService.importStatements(provider, statements);
        audit(
                authentication,
                "RECON_STATEMENT_IMPORT",
                "CHANNEL_STATEMENT",
                provider == null ? "" : provider,
                "",
                "imported=" + result.imported() + ",skipped=" + result.skipped());
        return result;
    }

    /** 平台管理员重跑批次：删除旧批次后按同一业务日复算，用于补录流水后闭合差异。 */
    @PostMapping("/reconciliation/batches/{batchId}/rerun")
    public ReconciliationService.BatchSummary rerunReconciliationBatch(
            @PathVariable String batchId, Authentication authentication) {
        ReconciliationService.BatchSummary summary = reconciliationService.rerunBatch(batchId);
        audit(authentication, "RECON_BATCH_RERUN", "RECON_BATCH", batchId, "", "newBatchId=" + summary.id());
        return summary;
    }

    /** 平台管理员处理差错工单；已处理的工单重复提交不会再次变更。 */
    @PostMapping("/reconciliation/tickets/{ticketId}/resolve")
    public ReconciliationService.ReconTicket resolveReconciliationTicket(
            @PathVariable String ticketId,
            @RequestBody ConsoleViews.ResolveTicketRequest request,
            Authentication authentication) {
        ReconciliationService.ReconTicket ticket = reconciliationService.resolveTicket(ticketId, request.remark());
        audit(
                authentication,
                "RECON_TICKET_RESOLVE",
                "RECON_TICKET",
                ticketId,
                "",
                request.remark() == null ? "" : request.remark());
        return ticket;
    }

    /** 平台管理员查询审计日志，可按操作人、动作与商户过滤。 */
    @GetMapping("/audit-logs")
    public ConsoleViews.PageResponse<ConsoleViews.AuditLogRow> listAuditLogs(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String actor,
            @RequestParam(required = false) String action,
            @RequestParam(required = false) String merchantId) {
        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), 100);
        AuditLogRepository.AuditLogPage result = auditLogRepository.list(
                blankToNull(actor), blankToNull(action), blankToNull(merchantId), safePage, safeSize);
        List<ConsoleViews.AuditLogRow> rows = result.items().stream()
                .map(entry -> new ConsoleViews.AuditLogRow(
                        entry.id(),
                        entry.actor(),
                        entry.action(),
                        entry.targetType(),
                        entry.targetId(),
                        entry.merchantId(),
                        entry.detail(),
                        entry.createdAt()))
                .toList();
        return new ConsoleViews.PageResponse<>(rows, result.total(), safePage, safeSize);
    }

    /**
     * 审计为尽力而为：动作已成功时审计失败只记错误日志，不反向失败主流程。
     */
    private void audit(
            Authentication authentication,
            String action,
            String targetType,
            String targetId,
            String merchantId,
            String detail) {
        try {
            auditLogRepository.insert(
                    authentication.getName(),
                    action,
                    targetType,
                    targetId,
                    merchantId,
                    truncate(detail),
                    clock.instant());
        } catch (RuntimeException e) {
            LOG.error("写入审计日志失败: action={}, targetId={}", action, targetId, e);
        }
    }

    private static String truncate(String detail) {
        if (detail == null) {
            return "";
        }
        return detail.length() <= AUDIT_DETAIL_MAX_LENGTH ? detail : detail.substring(0, AUDIT_DETAIL_MAX_LENGTH);
    }

    /** 导出批次明细 CSV，按登录用户租户范围切片；带 BOM 便于 Excel 识别 UTF-8。 */
    @GetMapping("/reconciliation/batches/{batchId}/items.csv")
    public ResponseEntity<byte[]> exportReconciliationItems(
            @AuthenticationPrincipal ConsoleUser user, @PathVariable String batchId) {
        ReconciliationService.BatchDetail detail = reconciliationService.queryBatch(batchId, tenantScope(user));
        String filename = "reconciliation-" + batchId + ".csv";
        return ResponseEntity.ok()
                .header(
                        HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment()
                                .filename(filename, StandardCharsets.UTF_8)
                                .build()
                                .toString())
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .body(toCsv(detail.items()).getBytes(StandardCharsets.UTF_8));
    }

    private static String toCsv(List<ReconciliationService.ReconItem> items) {
        StringBuilder csv = new StringBuilder("\uFEFF");
        csv.append("类型,渠道交易号,商户号,本地金额(分),渠道金额(分),币种,本地状态,渠道状态,差异类型\n");
        for (ReconciliationService.ReconItem item : items) {
            csv.append(csvCell(item.kind()))
                    .append(',')
                    .append(csvCell(item.bizNo()))
                    .append(',')
                    .append(csvCell(item.merchantId()))
                    .append(',')
                    .append(csvCell(
                            item.localAmountMinor() == null
                                    ? null
                                    : item.localAmountMinor().toString()))
                    .append(',')
                    .append(csvCell(
                            item.channelAmountMinor() == null
                                    ? null
                                    : item.channelAmountMinor().toString()))
                    .append(',')
                    .append(csvCell(item.currency()))
                    .append(',')
                    .append(csvCell(item.localStatus()))
                    .append(',')
                    .append(csvCell(item.channelStatus()))
                    .append(',')
                    .append(csvCell(item.diffType()))
                    .append('\n');
        }
        return csv.toString();
    }

    private static String csvCell(String value) {
        if (value == null) {
            return "";
        }
        if (value.indexOf(',') >= 0
                || value.indexOf('"') >= 0
                || value.indexOf('\n') >= 0
                || value.indexOf('\r') >= 0) {
            return '"' + value.replace("\"", "\"\"") + '"';
        }
        return value;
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

    /** 密钥过期时间可空；非空时必须晚于当前时间，避免签发即失效的密钥。 */
    private static Instant requireFutureOrNull(Instant expiresAt, Instant now) {
        if (expiresAt != null && !expiresAt.isAfter(now)) {
            throw new IllegalArgumentException("过期时间必须晚于当前时间");
        }
        return expiresAt;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
