package io.github.rock.yichen.pay.app.webhook;

import io.github.rock.yichen.pay.app.infrastructure.persistence.JdbcOutboxRepository;
import io.github.rock.yichen.pay.app.infrastructure.persistence.JdbcOutboxRepository.OutboxRecord;
import java.time.Clock;
import java.util.NoSuchElementException;
import org.springframework.stereotype.Component;

/**
 * Webhook 死信重试：把 DEAD 事件重置为待投递，由 {@link WebhookDispatcher} 在下一轮扫描时重新发送。
 *
 * <p>重试只重置状态与尝试次数，不修改事件内容与签名密钥；是否可投递仍由投递器按当前商户配置判断。
 */
@Component
public class WebhookDeliveryRetryService {

    private static final String STATUS_DEAD = "DEAD";

    private final JdbcOutboxRepository outbox;
    private final Clock clock;

    public WebhookDeliveryRetryService(JdbcOutboxRepository outbox, Clock clock) {
        this.outbox = outbox;
        this.clock = clock;
    }

    /**
     * 重试指定事件，返回事件归属商户供调用方写审计。
     *
     * @param merchantScope 非空时只允许操作该商户的事件，越权与不存在都按 404 处理
     */
    public String retry(String id, String merchantScope) {
        OutboxRecord record = outbox.findById(id).orElseThrow(() -> notFound(id));
        if (merchantScope != null && !merchantScope.equals(record.merchantId())) {
            throw notFound(id);
        }
        if (!STATUS_DEAD.equals(record.status())) {
            throw new IllegalArgumentException("仅 DEAD 状态的投递可以重试: " + id);
        }
        if (!outbox.requeueDead(id, clock.instant())) {
            throw new IllegalArgumentException("投递状态已变化，请刷新后重试: " + id);
        }
        return record.merchantId();
    }

    private static NoSuchElementException notFound(String id) {
        return new NoSuchElementException("投递记录不存在: " + id);
    }
}
