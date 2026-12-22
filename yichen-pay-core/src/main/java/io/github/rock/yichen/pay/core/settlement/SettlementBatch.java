package io.github.rock.yichen.pay.core.settlement;

import io.github.rock.yichen.pay.core.payment.IllegalStateTransitionException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

/**
 * 结算批次（ADR 0092）：把「商户待结算净额」单据化，逐凭证明细固定在批次里。
 * <p>
 * 本聚合刻意不动钱：不产生凭证、不改 {@code 2201} 余额、不承接打款。它的价值是让「欠多少」从一次查询
 * 变成一份不会被重算改变、可逐笔追溯的单据。
 * <p>
 * 净额是 {@code paid - refunded} 的派生值，不落库也不可单独赋值——三个数分别存就有三种互相不一致的可能。
 * 净额可以为负：退款按凭证发生时间归期，本期的退款可能对应上期收的钱。
 */
public final class SettlementBatch {

    /** 批次号，平台内全局唯一。 */
    private final String id;
    /** 归属商户；结算的是这个商户的钱。 */
    private final String merchantId;
    /** 结算币种；跨币种不合并（{@code amount_minor} 跨币种相加没有意义，同 ADR 0090）。 */
    private final String currency;
    /** 期间起始业务日，含。 */
    private final LocalDate periodStart;
    /** 期间结束业务日，不含。 */
    private final LocalDate periodEnd;
    /** 期间内收款凭证合计。 */
    private final long paidMinor;
    /** 期间内退款凭证合计，正数。 */
    private final long refundedMinor;
    /** 明细凭证条数。 */
    private final int itemCount;
    /** 创建时间。 */
    private final Instant createdAt;
    /** 持久化乐观锁版本。 */
    private final long version;

    private SettlementStatus status;
    private Instant updatedAt;
    /** 作废原因；{@code status} 为 {@code VOID} 时必有值。 */
    private String voidReason;
    /** 出账时间；{@code status} 为 {@code SETTLED} 时必有值。 */
    private Instant settledAt;
    /** 结算凭证号；净额为 0 的批次没有资金可动，为 null。 */
    private String journalEntryNo;
    /** 冲红时间；{@code status} 为 {@code REVERSED} 时必有值（ADR 0095）。 */
    private Instant reversedAt;
    /** 冲红凭证号；净额为 0 的批次没有凭证可反向，为 null。 */
    private String reversalEntryNo;
    /** 冲红原因；{@code status} 为 {@code REVERSED} 时必有值。 */
    private String reversalReason;

    private SettlementBatch(
            String id,
            String merchantId,
            String currency,
            LocalDate periodStart,
            LocalDate periodEnd,
            long paidMinor,
            long refundedMinor,
            int itemCount,
            SettlementStatus status,
            String voidReason,
            Instant settledAt,
            String journalEntryNo,
            Instant reversedAt,
            String reversalEntryNo,
            String reversalReason,
            Instant createdAt,
            Instant updatedAt,
            long version) {
        this.id = requireText(id, "批次号");
        this.merchantId = requireText(merchantId, "商户");
        this.currency = requireText(currency, "币种");
        if (periodStart == null || periodEnd == null) {
            throw new IllegalArgumentException("结算期间不能为空");
        }
        if (!periodEnd.isAfter(periodStart)) {
            throw new IllegalArgumentException("结算期间必须是非空半开区间");
        }
        this.periodStart = periodStart;
        this.periodEnd = periodEnd;
        if (paidMinor < 0 || refundedMinor < 0) {
            throw new IllegalArgumentException("收款与退款合计都不能为负");
        }
        if (itemCount < 0) {
            throw new IllegalArgumentException("明细条数不能为负");
        }
        this.paidMinor = paidMinor;
        this.refundedMinor = refundedMinor;
        this.itemCount = itemCount;
        this.status = Objects.requireNonNull(status, "批次状态不能为空");
        this.voidReason = voidReason;
        this.settledAt = settledAt;
        this.journalEntryNo = journalEntryNo;
        this.reversedAt = reversedAt;
        this.reversalEntryNo = reversalEntryNo;
        this.reversalReason = reversalReason;
        this.createdAt = Objects.requireNonNull(createdAt, "创建时间不能为空");
        this.updatedAt = Objects.requireNonNull(updatedAt, "更新时间不能为空");
        this.version = version;
    }

    /** 生成新批次，初始为 {@code DRAFT}。汇总数由调用方从明细算好传入（同一事务内落库）。 */
    public static SettlementBatch draft(
            String id,
            String merchantId,
            String currency,
            LocalDate periodStart,
            LocalDate periodEnd,
            long paidMinor,
            long refundedMinor,
            int itemCount,
            Instant now) {
        return new SettlementBatch(
                id,
                merchantId,
                currency,
                periodStart,
                periodEnd,
                paidMinor,
                refundedMinor,
                itemCount,
                SettlementStatus.DRAFT,
                null,
                null,
                null,
                null,
                null,
                null,
                now,
                now,
                0L);
    }

    /** 从持久化状态恢复。 */
    public static SettlementBatch restore(
            String id,
            String merchantId,
            String currency,
            LocalDate periodStart,
            LocalDate periodEnd,
            long paidMinor,
            long refundedMinor,
            int itemCount,
            SettlementStatus status,
            String voidReason,
            Instant settledAt,
            String journalEntryNo,
            Instant reversedAt,
            String reversalEntryNo,
            String reversalReason,
            Instant createdAt,
            Instant updatedAt,
            long version) {
        return new SettlementBatch(
                id,
                merchantId,
                currency,
                periodStart,
                periodEnd,
                paidMinor,
                refundedMinor,
                itemCount,
                status,
                voidReason,
                settledAt,
                journalEntryNo,
                reversedAt,
                reversalEntryNo,
                reversalReason,
                createdAt,
                updatedAt,
                version);
    }

    /** 运营确认这批数。之后不允许再改，也只有它才允许进入出账（M62-2）。 */
    public void confirm(Instant now) {
        transitionTo(SettlementStatus.CONFIRMED, now);
    }

    /**
     * 作废：区间选错或重复生成。作废是状态，不删明细。
     *
     * <p>原因必填且不写进状态机：它解释「为什么这批数不算」，与 {@code invoice.void_reason} 同一取舍。</p>
     */
    public void voidBatch(String reason, Instant now) {
        String trimmed = requireText(reason, "作废原因").trim();
        if (trimmed.length() > 200) {
            throw new IllegalArgumentException("作废原因不能超过 200 字");
        }
        transitionTo(SettlementStatus.VOID, now);
        this.voidReason = trimmed;
    }

    /**
     * 出账：{@code CONFIRMED → SETTLED}，登记本金流出的凭证号与时间。
     *
     * <p>净额为 0 时没有资金可动，{@code journalEntryNo} 传 null（凭证里不允许零金额分录）；
     * 净额为负说明商户倒欠平台，本步骤不支持把它划出去，由用例层在调用前拒绝。</p>
     */
    public void settle(Instant now, String journalEntryNo) {
        if (netMinor() < 0) {
            throw new IllegalStateException("负净额批次不能出账: " + id);
        }
        if (netMinor() > 0 && (journalEntryNo == null || journalEntryNo.isBlank())) {
            throw new IllegalArgumentException("净额大于 0 的出账必须给出结算凭证号");
        }
        if (netMinor() == 0 && journalEntryNo != null) {
            throw new IllegalArgumentException("净额为 0 的出账不应产生凭证");
        }
        transitionTo(SettlementStatus.SETTLED, now);
        this.settledAt = now;
        this.journalEntryNo = journalEntryNo;
    }

    /**
     * 冲红：{@code SETTLED → REVERSED}，用反向凭证把出账抵消（ADR 0095）。
     *
     * <p>金额不在这里给：反向凭证固定取原结算凭证的金额，「冲掉多少」与「当初付了多少」永远相等。
     * 净额为 0 的批次出账时没有凭证，冲红自然也没有，{@code reversalEntryNo} 传 null。</p>
     *
     * <p>原因必填：与作废同一取舍，事后要能解释「为什么把这笔钱收回来」。</p>
     */
    public void reverse(String reason, Instant now, String reversalEntryNo) {
        // 状态先判：对 DRAFT 批次冲红是「状态不对」，不该被后面的字段校验抢成「参数不对」
        if (!status.canTransitionTo(SettlementStatus.REVERSED)) {
            throw new IllegalStateTransitionException(id, status, SettlementStatus.REVERSED);
        }
        String trimmed = requireText(reason, "冲红原因").trim();
        if (trimmed.length() > 200) {
            throw new IllegalArgumentException("冲红原因不能超过 200 字");
        }
        boolean hasSettlementEntry = journalEntryNo != null;
        if (hasSettlementEntry && (reversalEntryNo == null || reversalEntryNo.isBlank())) {
            throw new IllegalArgumentException("有结算凭证的批次冲红必须给出反向凭证号");
        }
        if (!hasSettlementEntry && reversalEntryNo != null) {
            throw new IllegalArgumentException("没有结算凭证的批次冲红不应产生凭证");
        }
        transitionTo(SettlementStatus.REVERSED, now);
        this.reversedAt = now;
        this.reversalEntryNo = reversalEntryNo;
        this.reversalReason = trimmed;
    }

    private void transitionTo(SettlementStatus next, Instant now) {
        if (!status.canTransitionTo(next)) {
            throw new IllegalStateTransitionException(id, status, next);
        }
        this.status = next;
        this.updatedAt = Objects.requireNonNull(now, "变更时间不能为空");
    }

    /** 净额（收款减退款）。可为负，见类注释。 */
    public long netMinor() {
        return paidMinor - refundedMinor;
    }

    /** 是否可以进入出账（M62-2 只用这一个判断，避免各处重复比较状态）。 */
    public boolean isSettleable() {
        return status == SettlementStatus.CONFIRMED;
    }

    public String id() {
        return id;
    }

    public String merchantId() {
        return merchantId;
    }

    public String currency() {
        return currency;
    }

    public LocalDate periodStart() {
        return periodStart;
    }

    public LocalDate periodEnd() {
        return periodEnd;
    }

    public long paidMinor() {
        return paidMinor;
    }

    public long refundedMinor() {
        return refundedMinor;
    }

    public int itemCount() {
        return itemCount;
    }

    public SettlementStatus status() {
        return status;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Instant updatedAt() {
        return updatedAt;
    }

    public long version() {
        return version;
    }

    public String voidReason() {
        return voidReason;
    }

    public Instant settledAt() {
        return settledAt;
    }

    public String journalEntryNo() {
        return journalEntryNo;
    }

    public Instant reversedAt() {
        return reversedAt;
    }

    public String reversalEntryNo() {
        return reversalEntryNo;
    }

    public String reversalReason() {
        return reversalReason;
    }

    /** 明细行：一条账本凭证（只读投影，不是实体）。 */
    public record Item(String entryNo, ItemKind kind, long amountMinor, String currency, Instant occurredAt) {

        public Item {
            requireText(entryNo, "凭证号");
            Objects.requireNonNull(kind, "明细类型不能为空");
            if (amountMinor <= 0) {
                throw new IllegalArgumentException("明细金额必须大于 0");
            }
            requireText(currency, "币种");
            Objects.requireNonNull(occurredAt, "发生时间不能为空");
        }
    }

    /** 明细类型；靠凭证号前缀区分（记账规则见 {@code PaymentPosting}）。 */
    public enum ItemKind {
        PAYMENT,
        REFUND
    }

    /** 生成结果：批次头 + 明细。明细一起返回，调用方不必再查一次。 */
    public record Created(SettlementBatch batch, List<Item> items) {

        public Created {
            Objects.requireNonNull(batch, "批次不能为空");
            items = List.copyOf(items);
        }
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + "不能为空");
        }
        return value;
    }
}
