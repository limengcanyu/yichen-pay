package io.github.rock.yichen.pay.app.console;

import io.github.rock.yichen.pay.app.security.ApiKeyHasher;
import io.github.rock.yichen.pay.app.support.ColumnWidths;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** 控制台商户治理：商户、配额、停用、账号与 API Key。 */
@RestController
@RequestMapping("/api/console")
public class ConsoleMerchantController {

    private final ConsoleQueryRepository queryRepository;
    private final ConsoleAdminRepository adminRepository;
    private final MerchantApiKeyRepository merchantApiKeyRepository;
    private final PasswordEncoder passwordEncoder;
    private final ConsoleAuditRecorder auditRecorder;
    private final Clock clock;

    public ConsoleMerchantController(
            ConsoleQueryRepository queryRepository,
            ConsoleAdminRepository adminRepository,
            MerchantApiKeyRepository merchantApiKeyRepository,
            PasswordEncoder passwordEncoder,
            ConsoleAuditRecorder auditRecorder,
            Clock clock) {
        this.queryRepository = queryRepository;
        this.adminRepository = adminRepository;
        this.merchantApiKeyRepository = merchantApiKeyRepository;
        this.passwordEncoder = passwordEncoder;
        this.auditRecorder = auditRecorder;
        this.clock = clock;
    }

    @GetMapping("/merchants")
    public List<ConsoleViews.MerchantRow> listMerchants() {
        return queryRepository.listMerchants();
    }

    @PostMapping("/merchants")
    @ResponseStatus(HttpStatus.CREATED)
    public ConsoleViews.MerchantRow createMerchant(
            @RequestBody ConsoleViews.CreateMerchantRequest request, Authentication authentication) {
        String code = ColumnWidths.requireWithin(
                ColumnWidths.MERCHANT_CODE, ConsoleSupport.requireText(request.code(), "商户编码不能为空"));
        String name = ColumnWidths.requireWithin(
                ColumnWidths.MERCHANT_NAME, ConsoleSupport.requireText(request.name(), "商户名称不能为空"));
        String id = "MRC-" + UUID.randomUUID().toString().replace("-", "");
        if (!adminRepository.insertMerchant(id, code, name)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "商户编码已存在");
        }
        // 建档必须留痕（ADR 0195）：此后该商户的一切流水都挂在它名下。
        auditRecorder.record(
                authentication, AuditAction.MERCHANT_CREATE, "MERCHANT", id, id, "code=" + code + ", name=" + name);
        return new ConsoleViews.MerchantRow(id, code, name, "ACTIVE", null);
    }

    /** 停用或恢复商户；停用后该商户的 API Key 调用开放接口立即被拒。 */
    @PostMapping("/merchants/{merchantId}/status")
    public ConsoleViews.MerchantRow updateMerchantStatus(
            @PathVariable("merchantId") String merchantId,
            @RequestBody ConsoleViews.UpdateMerchantStatusRequest request,
            Authentication authentication) {
        String status = ConsoleSupport.requireText(request.status(), "商户状态不能为空");
        if (!"ACTIVE".equals(status) && !"SUSPENDED".equals(status)) {
            throw new IllegalArgumentException("商户状态只能是 ACTIVE 或 SUSPENDED");
        }
        String owner = ConsoleSupport.requireMerchant(adminRepository, merchantId);
        if (!adminRepository.updateMerchantStatus(owner, status)) {
            // 判过存在还影响 0 行：这是真异常，不是「商户不存在」（ADR 0193）
            throw new IllegalStateException("商户状态更新未命中: " + owner);
        }
        auditRecorder.record(
                authentication, AuditAction.MERCHANT_STATUS_UPDATE, "MERCHANT", owner, owner, "status=" + status);
        return adminRepository.findMerchant(owner).orElseThrow(() -> new IllegalStateException("商户查询失败: " + owner));
    }

    /** 配置商户独立配额；为空或 0 表示跟随全局配置，负数非法。 */
    @PostMapping("/merchants/{merchantId}/quota")
    public ConsoleViews.MerchantRow updateMerchantQuota(
            @PathVariable("merchantId") String merchantId,
            @RequestBody ConsoleViews.UpdateMerchantQuotaRequest request,
            Authentication authentication) {
        Integer quota = request.rateLimitPerMinute();
        if (quota != null && quota < 0) {
            throw new IllegalArgumentException("商户配额不能为负数");
        }
        Integer normalized = quota == null || quota == 0 ? null : quota;
        String owner = ConsoleSupport.requireMerchant(adminRepository, merchantId);
        if (!adminRepository.updateMerchantQuota(owner, normalized)) {
            // 判过存在还影响 0 行：这是真异常，不是「商户不存在」（ADR 0193）
            throw new IllegalStateException("商户配额更新未命中: " + owner);
        }
        auditRecorder.record(
                authentication,
                AuditAction.MERCHANT_QUOTA_UPDATE,
                "MERCHANT",
                owner,
                owner,
                "rateLimitPerMinute=" + (normalized == null ? "global" : normalized));
        return adminRepository.findMerchant(owner).orElseThrow(() -> new IllegalStateException("商户查询失败: " + owner));
    }

    @GetMapping("/merchants/{merchantId}/api-keys")
    public List<ConsoleViews.ApiKeyRow> listApiKeys(@PathVariable("merchantId") String merchantId) {
        return toApiKeyRows(
                merchantApiKeyRepository.listByMerchant(ConsoleSupport.requireMerchant(adminRepository, merchantId)));
    }

    /** 商户用户查看本商户密钥；平台管理员按商户查询，见上方接口。 */
    @GetMapping("/api-keys")
    public List<ConsoleViews.ApiKeyRow> listOwnApiKeys(@AuthenticationPrincipal ConsoleUser user) {
        String merchantId = ConsoleSupport.tenantScope(user);
        if (merchantId == null) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "平台管理员请按商户查询密钥");
        }
        return toApiKeyRows(merchantApiKeyRepository.listByMerchant(merchantId));
    }

    /** 创建后明文只在本响应中返回一次，服务端仅保存摘要。 */
    @PostMapping("/merchants/{merchantId}/api-keys")
    @ResponseStatus(HttpStatus.CREATED)
    public ConsoleViews.CreateApiKeyResponse createApiKey(
            @PathVariable("merchantId") String merchantId,
            @RequestBody ConsoleViews.CreateApiKeyRequest request,
            Authentication authentication) {
        String owner = ConsoleSupport.requireMerchant(adminRepository, merchantId);
        String name = ColumnWidths.requireWithin(
                ColumnWidths.API_KEY_NAME, ConsoleSupport.requireText(request.name(), "密钥名称不能为空"));
        Instant now = clock.instant();
        Instant expiresAt = ConsoleSupport.requireFutureOrNull(request.expiresAt(), now);
        String plaintext = ApiKeyHasher.generate();
        String keyPrefix = ApiKeyHasher.prefix(plaintext);
        String id = "KEY-" + UUID.randomUUID().toString().replace("-", "");
        merchantApiKeyRepository.insert(id, owner, name, keyPrefix, ApiKeyHasher.sha256Hex(plaintext), now, expiresAt);
        auditRecorder.record(authentication, AuditAction.API_KEY_ISSUE, "API_KEY", id, owner, "name=" + name);
        return new ConsoleViews.CreateApiKeyResponse(id, owner, name, keyPrefix, "ACTIVE", now, expiresAt, plaintext);
    }

    /** 轮换密钥：吊销旧密钥后按原商户与名称签发新密钥，旧密钥立即失效。 */
    @PostMapping("/api-keys/{keyId}/rotate")
    @Transactional
    public ConsoleViews.CreateApiKeyResponse rotateApiKey(
            @PathVariable("keyId") String keyId,
            @RequestBody(required = false) ConsoleViews.RotateApiKeyRequest request,
            @AuthenticationPrincipal ConsoleUser user,
            Authentication authentication) {
        MerchantApiKeyRepository.ApiKeyRecord existing = merchantApiKeyRepository
                .findById(keyId)
                .orElseThrow(() -> new NoSuchElementException("API Key 不存在: " + keyId));
        requireKeyOwner(user, existing.merchantId(), keyId);
        if (!"ACTIVE".equals(existing.status())) {
            throw new IllegalArgumentException("仅 ACTIVE 状态的密钥可以轮换: " + keyId);
        }
        Instant now = clock.instant();
        Instant expiresAt = ConsoleSupport.requireFutureOrNull(request == null ? null : request.expiresAt(), now);
        if (!merchantApiKeyRepository.revoke(keyId, now)) {
            throw new NoSuchElementException("API Key 不存在或已吊销: " + keyId);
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
        auditRecorder.record(
                authentication,
                AuditAction.API_KEY_ROTATE,
                "API_KEY",
                keyId,
                existing.merchantId(),
                "newKeyId=" + newId);
        return new ConsoleViews.CreateApiKeyResponse(
                newId, existing.merchantId(), existing.name(), keyPrefix, "ACTIVE", now, expiresAt, plaintext);
    }

    @PostMapping("/api-keys/{keyId}/revoke")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revokeApiKey(
            @PathVariable("keyId") String keyId,
            @AuthenticationPrincipal ConsoleUser user,
            Authentication authentication) {
        MerchantApiKeyRepository.ApiKeyRecord existing = merchantApiKeyRepository
                .findById(keyId)
                .orElseThrow(() -> new NoSuchElementException("API Key 不存在: " + keyId));
        requireKeyOwner(user, existing.merchantId(), keyId);
        if (!merchantApiKeyRepository.revoke(keyId, clock.instant())) {
            throw new NoSuchElementException("API Key 不存在或已吊销: " + keyId);
        }
        auditRecorder.record(authentication, AuditAction.API_KEY_REVOKE, "API_KEY", keyId, existing.merchantId(), "");
    }

    @PostMapping("/users")
    @ResponseStatus(HttpStatus.CREATED)
    public ConsoleViews.UserRow createUser(
            @RequestBody ConsoleViews.CreateUserRequest request, Authentication authentication) {
        String merchantId = ConsoleSupport.requireMerchant(
                adminRepository, ConsoleSupport.requireText(request.merchantId(), "商户不能为空"));
        String username = ColumnWidths.requireWithin(
                ColumnWidths.USER_USERNAME, ConsoleSupport.requireText(request.username(), "用户名不能为空"));
        String password = ConsoleSupport.requireText(request.password(), "密码不能为空");
        String id = "USR-" + UUID.randomUUID().toString().replace("-", "");
        if (!adminRepository.insertUser(id, merchantId, username, passwordEncoder.encode(password))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "用户名已存在");
        }
        // 开账号必须留痕（ADR 0195）；detail 只写用户名与角色，密码绝不进审计。
        auditRecorder.record(
                authentication,
                AuditAction.CONSOLE_USER_CREATE,
                "CONSOLE_USER",
                id,
                merchantId,
                "username=" + username + ", role=MERCHANT_USER");
        return new ConsoleViews.UserRow(id, username, "MERCHANT_USER", merchantId, true);
    }

    @GetMapping("/users")
    public List<ConsoleViews.UserRow> listUsers(
            @AuthenticationPrincipal ConsoleUser user, @RequestParam(required = false) String merchantId) {
        String tenant =
                user.platformAdmin() ? ConsoleSupport.blankToNull(merchantId) : ConsoleSupport.tenantScope(user);
        return adminRepository.listUsers(tenant);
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

    /** 平台管理员可操作全部密钥；商户用户只能操作本商户密钥，越权按不存在处理。 */
    private static void requireKeyOwner(ConsoleUser user, String keyMerchantId, String keyId) {
        if (user.platformAdmin()) {
            return;
        }
        if (user.merchantId() == null || !user.merchantId().equals(keyMerchantId)) {
            throw new NoSuchElementException("API Key 不存在: " + keyId);
        }
    }
}
