package io.github.rock.yichen.pay.app.reconciliation;

import io.github.rock.yichen.pay.app.infrastructure.persistence.JdbcReconciliationRepository;
import io.github.rock.yichen.pay.app.infrastructure.persistence.JdbcReconciliationRepository.LocalRecord;
import io.github.rock.yichen.pay.core.port.ChannelStatementPort;
import io.github.rock.yichen.pay.core.port.ChannelStatementPort.ChannelStatementRecord;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 按业务日比对本地成功流水与渠道流水，差异落差错工单。
 * <p>
 * 本地支付按创建时间归日，本地退款按创建时间归日；渠道流水按渠道路由时间归日。
 * 批次以 (biz_date, provider) 唯一，重复触发直接返回已存在的批次，不再重算。
 */
@Service
public class ReconciliationServiceImpl implements ReconciliationService {

    private static final String CHANNEL_SUCCESS = "SUCCEEDED";
    private static final String MATCHED = "MATCHED";
    private static final String OPEN = "OPEN";
    private static final String RESOLVED = "RESOLVED";

    private final JdbcReconciliationRepository repository;
    /** 按配置渠道选中的流水端口，对账期间不再切换。 */
    private final ChannelStatementPort statements;

    private final Clock clock;
    /** 业务日归属时区，决定每日对账的起止边界。 */
    private final ZoneId zone;

    public ReconciliationServiceImpl(
            JdbcReconciliationRepository repository,
            List<ChannelStatementPort> statements,
            Clock clock,
            @Value("${yichen.reconciliation.zone:Asia/Shanghai}") String zone,
            @Value("${yichen.reconciliation.provider:${yichen.gateway:fake}}") String provider) {
        this.repository = repository;
        this.statements = statements.stream()
                .filter(port -> port.provider().equals(provider))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("未找到对账流水渠道: " + provider));
        this.clock = clock;
        this.zone = ZoneId.of(zone);
    }

    @Override
    @Transactional
    public BatchSummary reconcile(LocalDate bizDate) {
        Objects.requireNonNull(bizDate, "业务日不能为空");
        String provider = statements.provider();

        var existing = repository.findBatch(bizDate, provider);
        if (existing.isPresent()) {
            return existing.get();
        }

        Instant from = bizDate.atStartOfDay(zone).toInstant();
        Instant to = bizDate.plusDays(1).atStartOfDay(zone).toInstant();
        List<ReconItem> items = classify(repository.loadLocalRecords(from, to), statements.fetch(from, to));

        int matched = (int)
                items.stream().filter(item -> MATCHED.equals(item.diffType())).count();
        Instant now = clock.instant();
        BatchSummary batch = new BatchSummary(
                newId("RB"), bizDate, provider, "COMPLETED", items.size(), matched, items.size() - matched, now, now);

        if (!repository.insertBatch(batch)) {
            // 并发触发：另一个事务已写入同一业务日的批次
            return repository.findBatch(bizDate, provider).orElseThrow(() -> new IllegalStateException("对账批次冲突后未找到批次"));
        }

        for (ReconItem item : items) {
            long itemId = repository.insertItem(batch.id(), item, now);
            if (!MATCHED.equals(item.diffType())) {
                repository.insertTicket(
                        new ReconTicket(newId("RT"), batch.id(), itemId, item.diffType(), OPEN, null, now, now));
            }
        }
        return batch;
    }

    @Override
    public BatchDetail queryBatch(String batchId) {
        return queryBatch(batchId, null);
    }

    @Override
    public BatchDetail queryBatch(String batchId, String merchantId) {
        BatchSummary batch =
                repository.findBatchById(batchId).orElseThrow(() -> new NoSuchElementException("对账批次不存在: " + batchId));
        List<ReconItem> items = repository.findItems(batchId, merchantId);
        if (merchantId != null && items.isEmpty()) {
            // 商户无权查看其他商户的批次，按不存在处理，避免探测
            throw new NoSuchElementException("对账批次不存在: " + batchId);
        }
        List<ReconTicket> tickets = repository.findTickets(batchId, merchantId);
        BatchSummary scoped = merchantId == null ? batch : scopedSummary(batch, items);
        return new BatchDetail(scoped, items, tickets);
    }

    /** 商户视角下汇总只统计本商户明细，避免暴露平台总量。 */
    private static BatchSummary scopedSummary(BatchSummary batch, List<ReconItem> items) {
        int matched = (int)
                items.stream().filter(item -> MATCHED.equals(item.diffType())).count();
        return new BatchSummary(
                batch.id(),
                batch.bizDate(),
                batch.provider(),
                batch.status(),
                items.size(),
                matched,
                items.size() - matched,
                batch.createdAt(),
                batch.completedAt());
    }

    @Override
    @Transactional
    public ReconTicket resolveTicket(String ticketId, String remark) {
        ReconTicket ticket =
                repository.findTicket(ticketId).orElseThrow(() -> new NoSuchElementException("差错工单不存在: " + ticketId));
        if (RESOLVED.equals(ticket.status())) {
            return ticket;
        }
        repository.resolveTicket(ticketId, remark, clock.instant());
        return repository.findTicket(ticketId).orElseThrow(() -> new NoSuchElementException("差错工单不存在: " + ticketId));
    }

    /**
     * 批量处理工单（ADR 0073）：**不加 {@code @Transactional}**——一条失败不能把整批回滚，
     * 否则运营看到「处理 20 条、失败 1 条」却等于一条都没处理，只能重来。
     */
    @Override
    public BatchResolveResult resolveTickets(List<String> ticketIds, String remark) {
        // 同一次请求里重复勾选不应算两条；LinkedHashSet 保留入参顺序，返回结果与用户看到的一致
        List<String> ids = List.copyOf(new LinkedHashSet<>(ticketIds));
        Map<String, ReconTicket> found = new HashMap<>();
        for (ReconTicket ticket : repository.findTicketsByIds(ids)) {
            found.put(ticket.id(), ticket);
        }
        Instant now = clock.instant();
        List<String> resolved = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        for (String id : ids) {
            ReconTicket ticket = found.get(id);
            if (ticket == null) {
                missing.add(id);
            } else if (RESOLVED.equals(ticket.status())) {
                skipped.add(id);
            } else {
                repository.resolveTicket(id, remark, now);
                resolved.add(id);
            }
        }
        return new BatchResolveResult(resolved, skipped, missing);
    }

    @Override
    @Transactional
    public BatchSummary rerunBatch(String batchId) {
        BatchSummary existing =
                repository.findBatchById(batchId).orElseThrow(() -> new NoSuchElementException("对账批次不存在: " + batchId));
        // 外键无级联，按依赖顺序删除旧批次，再对同一业务日复算
        repository.deleteTicketsByBatch(batchId);
        repository.deleteItemsByBatch(batchId);
        repository.deleteBatch(batchId);
        return reconcile(existing.bizDate());
    }

    private List<ReconItem> classify(List<LocalRecord> locals, List<ChannelStatementRecord> channels) {
        Map<String, LocalRecord> localByKey = new TreeMap<>();
        for (LocalRecord local : locals) {
            localByKey.putIfAbsent(key(local.kind(), local.bizNo()), local);
        }
        Map<String, ChannelStatementRecord> channelByKey = new TreeMap<>();
        for (ChannelStatementRecord channel : channels) {
            channelByKey.putIfAbsent(key(channel.kind(), channel.bizNo()), channel);
        }

        Set<String> keys = new TreeSet<>(localByKey.keySet());
        keys.addAll(channelByKey.keySet());

        List<ReconItem> items = new ArrayList<>(keys.size());
        for (String key : keys) {
            LocalRecord local = localByKey.get(key);
            ChannelStatementRecord channel = channelByKey.get(key);
            if (local == null) {
                items.add(new ReconItem(
                        0,
                        channel.kind().name(),
                        channel.bizNo(),
                        null,
                        null,
                        channel.amountMinor(),
                        null,
                        channel.status(),
                        channel.currency(),
                        "CHANNEL_ONLY"));
            } else if (channel == null) {
                items.add(new ReconItem(
                        0,
                        local.kind().name(),
                        local.bizNo(),
                        local.merchantId(),
                        local.amountMinor(),
                        null,
                        local.status(),
                        null,
                        local.currency(),
                        "LOCAL_ONLY"));
            } else {
                items.add(new ReconItem(
                        0,
                        local.kind().name(),
                        local.bizNo(),
                        local.merchantId(),
                        local.amountMinor(),
                        channel.amountMinor(),
                        local.status(),
                        channel.status(),
                        local.currency(),
                        diffType(local, channel)));
            }
        }
        return items;
    }

    private String diffType(LocalRecord local, ChannelStatementRecord channel) {
        if (local.amountMinor() != channel.amountMinor() || !local.currency().equalsIgnoreCase(channel.currency())) {
            return "AMOUNT_MISMATCH";
        }
        if (!CHANNEL_SUCCESS.equalsIgnoreCase(channel.status())) {
            return "STATUS_MISMATCH";
        }
        return MATCHED;
    }

    private String key(ChannelStatementPort.Kind kind, String bizNo) {
        return kind.name() + "|" + bizNo;
    }

    private String newId(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().replace("-", "");
    }
}
