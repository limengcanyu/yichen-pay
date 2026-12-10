package io.github.rock.yichen.pay.core.port;

import java.time.Instant;
import java.util.Map;

/**
 * 事务内消息表端口。业务状态变更与事件写入必须在同一个数据库事务内完成，
 * 由后台投递器负责异步发送与重试。
 */
public interface OutboxPort {

    void append(OutboxMessage message);

    /**
     * @param merchantId 事件归属商户，作为 Webhook 投递路由键；为空表示未归属，投递时回退全局配置
     */
    record OutboxMessage(
            String id,
            String aggregateType,
            String aggregateId,
            String eventType,
            String merchantId,
            Map<String, Object> payload,
            Instant occurredAt) {

        public OutboxMessage {
            requireText(id, "事件号");
            requireText(aggregateType, "聚合类型");
            requireText(aggregateId, "聚合标识");
            requireText(eventType, "事件类型");
            if (payload == null) {
                throw new IllegalArgumentException("事件载荷不能为空");
            }
            if (occurredAt == null) {
                throw new IllegalArgumentException("事件发生时间不能为空");
            }
        }

        private static void requireText(String value, String field) {
            if (value == null || value.isBlank()) {
                throw new IllegalArgumentException(field + "不能为空");
            }
        }
    }
}
