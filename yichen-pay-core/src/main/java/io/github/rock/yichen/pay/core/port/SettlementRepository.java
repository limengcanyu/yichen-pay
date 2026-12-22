package io.github.rock.yichen.pay.core.port;

import io.github.rock.yichen.pay.core.settlement.SettlementBatch;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/**
 * 结算批次持久化端口（ADR 0092）。
 *
 * <p>明细一次性随批次头写入、之后只读：批次是单据，不是可变聚合。汇总数由应用层从明细算好后落库，
 * 仓储不做二次计算，避免「同一笔数在两层用不同公式算」。</p>
 */
public interface SettlementRepository {

    /** 写批次头与明细（同一事务）。{@code settlement_item.entry_no} 唯一索引冲突由调用方翻译成业务冲突。 */
    void insert(SettlementBatch batch, List<SettlementBatch.Item> items);

    Optional<SettlementBatch> findById(String id);

    /** 按条件列批次，创建时间倒序。{@code merchantId} / {@code status} / {@code currency} 为 null 表示不限。 */
    List<SettlementBatch> list(String merchantId, String status, String currency, int limit);

    Optional<SettlementBatch> findByPeriod(
            String merchantId, String currency, LocalDate periodStart, LocalDate periodEnd);

    /** 乐观锁更新状态；版本不一致抛 {@code OptimisticLockConflictException}。 */
    void update(SettlementBatch batch);

    /**
     * 作废批次并释放它占用的凭证（同一事务）。
     *
     * <p>明细不删——作废的原因要能回查当时的明细；但凭证必须能重新结算，所以释放只打时间戳，
     * 由部分唯一索引保证「同一张凭证同时只被一份生效批次占用」。</p>
     */
    void voidAndRelease(SettlementBatch batch);

    /**
     * 冲红批次并释放它占用的凭证（同一事务，ADR 0095）。
     *
     * <p>与作废分开命名：冲红只允许从 {@code SETTLED} 发起，且要连反向凭证号一起落库。
     * 释放语义与作废相同——冲红意味着「这批数不算」，凭证必须能重新结算。</p>
     */
    void reverseAndRelease(SettlementBatch batch);

    List<SettlementBatch.Item> items(String batchId);

    /**
     * 区间内属于该商户该币种、但**已经被别的批次结算过**的凭证号（最多取若干条用于报错）。
     * 空表示可以生成。
     */
    List<String> settledEntryNos(String merchantId, String currency, Instant fromInclusive, Instant toExclusive);

    /**
     * 区间内可结算的凭证明细，按发生时间正序。
     *
     * <p>时间边界用瞬时而不是业务日：业务日到瞬时的换算依赖 {@code yichen.reconciliation.zone}，
     * 那是应用层配置，仓储只管「给我这个区间内的行」。</p>
     */
    List<SettlementBatch.Item> candidates(
            String merchantId, String currency, Instant fromInclusive, Instant toExclusive);
}
