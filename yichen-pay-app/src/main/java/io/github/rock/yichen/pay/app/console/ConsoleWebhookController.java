package io.github.rock.yichen.pay.app.console;

import io.github.rock.yichen.pay.app.support.ColumnWidths;
import io.github.rock.yichen.pay.app.webhook.MerchantWebhookConfigRepository;
import io.github.rock.yichen.pay.app.webhook.WebhookDeliveryRetryService;
import io.github.rock.yichen.pay.app.webhook.WebhookProperties;
import java.time.Clock;
import java.time.Duration;
import java.util.NoSuchElementException;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 控制台 Webhook：商户端点配置、投递概览与死信重试。 */
@RestController
@RequestMapping("/api/console")
public class ConsoleWebhookController {

    private final ConsoleAdminRepository adminRepository;
    private final ConsoleQueryRepository queryRepository;
    private final MerchantWebhookConfigRepository webhookConfigRepository;
    private final WebhookDeliveryRetryService webhookDeliveryRetryService;
    private final WebhookProperties webhookProperties;
    private final ConsoleAuditRecorder auditRecorder;
    private final Clock clock;

    public ConsoleWebhookController(
            ConsoleAdminRepository adminRepository,
            ConsoleQueryRepository queryRepository,
            MerchantWebhookConfigRepository webhookConfigRepository,
            WebhookDeliveryRetryService webhookDeliveryRetryService,
            WebhookProperties webhookProperties,
            ConsoleAuditRecorder auditRecorder,
            Clock clock) {
        this.adminRepository = adminRepository;
        this.queryRepository = queryRepository;
        this.webhookConfigRepository = webhookConfigRepository;
        this.webhookDeliveryRetryService = webhookDeliveryRetryService;
        this.webhookProperties = webhookProperties;
        this.auditRecorder = auditRecorder;
        this.clock = clock;
    }

    /** 商户 Webhook 配置；secret 不回显，只返回是否已配置。 */
    @GetMapping("/merchants/{merchantId}/webhook")
    public ConsoleViews.WebhookConfigView getWebhookConfig(@PathVariable("merchantId") String merchantId) {
        requireMerchant(merchantId);
        return webhookConfigRepository
                .find(merchantId)
                .map(ConsoleWebhookController::toWebhookView)
                .orElse(new ConsoleViews.WebhookConfigView(merchantId, null, false, false, null, null));
    }

    /** 首次配置必须提供密钥；后续更新密钥留空表示沿用原密钥。 */
    @PutMapping("/merchants/{merchantId}/webhook")
    public ConsoleViews.WebhookConfigView updateWebhookConfig(
            @PathVariable("merchantId") String merchantId,
            @RequestBody ConsoleViews.UpdateWebhookConfigRequest request,
            Authentication authentication) {
        requireMerchant(merchantId);
        String endpoint = ColumnWidths.requireWithin(
                ColumnWidths.WEBHOOK_ENDPOINT, ConsoleSupport.requireText(request.endpoint(), "Webhook 地址不能为空"));
        if (!endpoint.startsWith("http://") && !endpoint.startsWith("https://")) {
            throw new IllegalArgumentException("Webhook 地址必须以 http:// 或 https:// 开头");
        }
        var existing = webhookConfigRepository.find(merchantId).orElse(null);
        String secret = ColumnWidths.requireWithin(ColumnWidths.WEBHOOK_SECRET, request.secret());
        if (secret == null || secret.isBlank()) {
            if (existing == null || existing.secret().isBlank()) {
                throw new IllegalArgumentException("首次配置必须填写签名密钥");
            }
            secret = existing.secret();
        }
        boolean enabled = request.enabled() == null || request.enabled();
        webhookConfigRepository.upsert(merchantId, endpoint, secret, enabled, clock.instant());
        auditRecorder.record(
                authentication,
                AuditAction.WEBHOOK_CONFIG_UPDATE,
                "MERCHANT_WEBHOOK",
                merchantId,
                merchantId,
                "enabled=" + enabled);
        return webhookConfigRepository
                .find(merchantId)
                .map(ConsoleWebhookController::toWebhookView)
                .orElseThrow(() -> new IllegalStateException("Webhook 配置保存失败: " + merchantId));
    }

    /** 投递积压概览：按状态计数、最老待投递时间与是否达到告警阈值；商户用户只看本商户。 */
    @GetMapping("/webhook/deliveries/summary")
    public ConsoleViews.WebhookDeliverySummary webhookDeliverySummary(@AuthenticationPrincipal ConsoleUser user) {
        ConsoleViews.WebhookDeliverySummary summary =
                queryRepository.webhookDeliverySummary(ConsoleSupport.tenantScope(user));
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
                ConsoleSupport.tenantScope(user),
                ConsoleSupport.blankToNull(status),
                ConsoleSupport.page(page),
                ConsoleSupport.pageSize(size));
    }

    /** 重新投递 DEAD 事件；商户用户只能重试本商户事件，越权按不存在处理。 */
    @PostMapping("/webhook/deliveries/{deliveryId}/retry")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void retryWebhookDelivery(
            @PathVariable("deliveryId") String deliveryId,
            @AuthenticationPrincipal ConsoleUser user,
            Authentication authentication) {
        String merchantId = webhookDeliveryRetryService.retry(deliveryId, ConsoleSupport.tenantScope(user));
        auditRecorder.record(
                authentication, AuditAction.WEBHOOK_DELIVERY_RETRY, "OUTBOX_EVENT", deliveryId, merchantId, "手动重新入队");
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
}
