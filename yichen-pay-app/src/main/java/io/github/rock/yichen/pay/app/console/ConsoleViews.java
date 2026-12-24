package io.github.rock.yichen.pay.app.console;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** 控制台接口的请求与响应模型。 */
public final class ConsoleViews {

    private ConsoleViews() {}

    public record LoginRequest(String username, String password) {}

    public record CsrfResponse(String token) {}

    public record PageResponse<T>(List<T> items, long total, int page, int size) {}

    public record UserView(String id, String username, String role, String merchantId, boolean platformAdmin) {

        public static UserView from(ConsoleUser user) {
            return new UserView(user.id(), user.username(), user.role(), user.merchantId(), user.platformAdmin());
        }
    }

    public record PaymentRow(
            String id,
            String merchantId,
            String merchantOrderNo,
            long amountMinor,
            String currency,
            String status,
            String provider,
            String channelTradeNo,
            long refundedMinor,
            Instant createdAt,
            Instant updatedAt,
            /** 人工结案标记（ADR 0119）；null 表示还没人核对过这张单。 */
            ManualReviewSummary manualReview) {}

    /**
     * 悬置支付单摘要（ADR 0113）。刻意分两个数：{@code withinWindow} 等自动任务即可，
     * {@code parked} 已超窗口、只能人工去渠道后台核对。
     *
     * <p>{@code unreviewed} 是 {@code parked} 里**还没有人工结案标记**的（ADR 0119）：告警和运营要处理的是
     * 这个数，{@code parked} 保留为客观量。</p>
     *
     * @param afterHours 安静期阈值，与自动任务共用配置
     * @param windowDays 回查窗口，超过即进 {@code parked}
     */
    public record StalledPaymentSummary(
            long withinWindow, long parked, long unreviewed, long afterHours, long windowDays, Instant stalledBefore) {}

    /** 手动回查结果（ADR 0113）：{@code outcome} 取任务同一套语义，{@code status} 为回查后的单状态。 */
    public record PaymentRecoverResult(String orderNo, String outcome, String status) {}

    /**
     * 支付详情（ADR 0066）：{@link PaymentRow} 的全部字段 + 该支付单的退款记录（倒序，上限 200 条）。
     *
     * <p>契约上是 {@code ConsolePayment} 的兼容扩展，原有字段一个不改。
     */
    public record PaymentDetailView(
            String id,
            String merchantId,
            String merchantOrderNo,
            long amountMinor,
            String currency,
            String status,
            String provider,
            String channelTradeNo,
            long refundedMinor,
            Instant createdAt,
            Instant updatedAt,
            List<RefundRow> refunds) {}

    /**
     * 按业务日的一行统计（ADR 0068）：当天支付成功笔数/金额、支付失败笔数、退款成功笔数/金额。
     *
     * <p>只给原始计数，不预先算比率——比率的分母口径留在展示层，口径变了不用改接口。
     */
    public record DailyStatRow(
            LocalDate date, long paidCount, long paidMinor, long failedCount, long refundedCount, long refundedMinor) {}

    /** 按日趋势区间：`days` 已补齐空日（0 也返回），前端不用补洞。 */
    public record DailyStatsView(LocalDate from, LocalDate to, List<DailyStatRow> days) {}

    /**
     * 对账差异按日一行（ADR 0070）。按 {@code biz_date} 归日而不是创建时间——批次可以被重跑，
     * 重跑不该把历史某天的差异搬到今天。
     *
     * <p>{@code openTickets} 是**当前快照**：历史日里后来被处理掉的工单不再计入，历史处置过程看审计日志。
     */
    public record ReconciliationDailyRow(
            LocalDate date,
            long batches,
            long matched,
            long localOnly,
            long channelOnly,
            long amountMismatch,
            long statusMismatch,
            long openTickets) {}

    /** 对账差异趋势区间：同样已补齐空日。 */
    public record ReconciliationDailyView(LocalDate from, LocalDate to, List<ReconciliationDailyRow> days) {}

    /** rateLimitPerMinute 为空表示跟随全局商户配额配置。 */
    public record MerchantRow(String id, String code, String name, String status, Integer rateLimitPerMinute) {}

    /** 配额为空或 0 表示跟随全局配置；负数非法。 */
    public record UpdateMerchantQuotaRequest(Integer rateLimitPerMinute) {}

    public record CreateMerchantRequest(String code, String name) {}

    /** 停用后该商户的 API Key 立即无法调用开放接口；仅支持 ACTIVE 与 SUSPENDED。 */
    public record UpdateMerchantStatusRequest(String status) {}

    /** 控制台换卡请求：字段与开放 API 的绑定请求一致，token 由渠道侧签发（ADR 0048）。 */
    public record BindPaymentMethodRequest(
            String provider, String token, String brand, String last4, Integer expMonth, Integer expYear) {}

    /** 控制台换套餐请求：只给目标套餐号，金额与账期由套餐在售价目推导（ADR 0051）。 */
    public record ChangePlanRequest(String planId) {}

    /** 账单作废原因，必填，去首尾空白后 1–200 字（ADR 0042）。 */
    public record VoidInvoiceRequest(String reason) {}

    public record ApiKeyRow(
            String id,
            String merchantId,
            String name,
            String keyPrefix,
            String status,
            Instant createdAt,
            Instant expiresAt,
            Instant revokedAt) {}

    /** expiresAt 为空表示长期有效，非空时必须晚于当前时间。 */
    public record CreateApiKeyRequest(String name, Instant expiresAt) {}

    /** 轮换时可选设置新密钥的过期时间；为空表示长期有效。 */
    public record RotateApiKeyRequest(Instant expiresAt) {}

    /** key 为一次性明文，只在创建响应中返回，之后无法再次获取。 */
    public record CreateApiKeyResponse(
            String id,
            String merchantId,
            String name,
            String keyPrefix,
            String status,
            Instant createdAt,
            Instant expiresAt,
            String key) {}

    public record CreateUserRequest(String merchantId, String username, String password) {}

    public record UserRow(String id, String username, String role, String merchantId, boolean enabled) {}

    public record RefundRow(
            String id,
            String paymentOrderId,
            String merchantId,
            String merchantOrderNo,
            long amountMinor,
            String currency,
            String status,
            String channelRefundNo,
            String failureReason,
            Instant createdAt,
            Instant updatedAt,
            /** 人工结案标记（ADR 0119）；null 表示还没人核对过这张单。 */
            ManualReviewSummary manualReview) {}

    /** 退款详情里的来源支付单摘要：完整信息点单号去支付详情，这里只回答「从哪笔钱里退的」。 */
    public record PaymentBrief(
            String id,
            String merchantOrderNo,
            long amountMinor,
            long refundedMinor,
            String currency,
            String status,
            String provider,
            String channelTradeNo,
            Instant createdAt) {}

    /**
     * 退款详情里的凭证摘要（ADR 0065）：只给凭证号、发生时间与借贷合计，不展开逐条分录。
     *
     * <p>退款处理中或失败时本来就没有凭证，所以详情里 {@code ledger} 为空表示「未入账」，
     * 不等于是账本异常——该不该有凭证由 ADR 0063 的巡检统一判定。
     */
    public record LedgerBrief(String entryNo, Instant occurredAt, long debitMinor, long creditMinor) {}

    public record RefundDetailView(
            String id,
            String paymentOrderId,
            String merchantId,
            String merchantOrderNo,
            long amountMinor,
            String currency,
            String status,
            String channelRefundNo,
            String failureReason,
            Instant createdAt,
            Instant updatedAt,
            PaymentBrief payment,
            LedgerBrief ledger,
            /** 人工结案标记（ADR 0119）；null 表示还没人核对过这张单。 */
            ManualReviewSummary manualReview) {

        /** 主查询先建出不带凭证的详情，再补上该退款的凭证摘要。 */
        public RefundDetailView withLedger(LedgerBrief ledger) {
            return new RefundDetailView(
                    id,
                    paymentOrderId,
                    merchantId,
                    merchantOrderNo,
                    amountMinor,
                    currency,
                    status,
                    channelRefundNo,
                    failureReason,
                    createdAt,
                    updatedAt,
                    payment,
                    ledger,
                    manualReview);
        }
    }

    public record ReconBatchRow(
            String id,
            LocalDate bizDate,
            String provider,
            String status,
            int totalCount,
            int matchedCount,
            int diffCount,
            Instant createdAt,
            Instant completedAt) {}

    /**
     * 差异工单行（ADR 0072）：跨批次列出，一次 join 带出业务日、渠道与两侧金额/状态，
     * 前端不需要再取明细就能判断这条差异是什么。
     */
    public record ReconTicketRow(
            String id,
            String batchId,
            LocalDate bizDate,
            String provider,
            long reconItemId,
            String kind,
            String bizNo,
            String merchantId,
            Long localAmountMinor,
            Long channelAmountMinor,
            String currency,
            String localStatus,
            String channelStatus,
            String diffType,
            String status,
            String remark,
            Instant createdAt,
            Instant updatedAt,
            /** 处理人；历史工单回填不到时为 null（ADR 0081）。 */
            String resolvedBy,
            /** 处置时间：与 `updatedAt` 解耦，重复处理不会改写。 */
            Instant resolvedAt) {}

    /** 渠道流水行；provider 为空表示平台视角不区分渠道。 */
    public record ChannelStatementRow(
            long id,
            String provider,
            String kind,
            String bizNo,
            long amountMinor,
            String currency,
            String status,
            Instant occurredAt,
            Instant createdAt) {}

    /** 审计日志行；merchantId 为空表示平台级操作。 */
    public record AuditLogRow(
            long id,
            String actor,
            String action,
            String targetType,
            String targetId,
            String merchantId,
            String detail,
            Instant createdAt) {}

    /** 差错工单处理请求；remark 为空表示仅标记已处理。 */
    public record ResolveTicketRequest(String remark) {}

    /** 批量处理工单（ADR 0073）：ids 去重后 1..200，remark trim 后 1..200 字（批量必须留依据）。 */
    public record ResolveTicketsRequest(List<String> ticketIds, String remark) {}

    /**
     * 工单处置时间线的一条（ADR 0075）：直接来自 `audit_log`，`action` 目前只有
     * `RECON_TICKET_RESOLVE`，`detail` 批量处理时带 `batch:` 前缀。
     */
    public record ReconTicketTimelineEntry(String action, String actor, String detail, Instant createdAt) {}

    /** 今日支付/退款统计（ADR 0077）：只统计半开区间内的创建时间，金额只算成功。 */
    public record OverviewOrderStats(long total, long succeeded, long failed, long succeededAmountMinor) {}

    /** 今日对账积压（ADR 0077）：只统计 `OPEN`，最老等待为 null 表示没有待处理。 */
    public record OverviewReconStats(long openTickets, Long oldestOpenSeconds) {}

    /** 账本巡检快照（ADR 0077）：扫描条数用于区分「没差异」与「没巡检」。 */
    public record OverviewLedgerStats(int checkedPayments, int checkedRefunds, long findings) {}

    /** Webhook 积压（ADR 0077）：只给待投递与死信，SENT 对首页没有意义。 */
    public record OverviewWebhookStats(long pending, long dead) {}

    /** 扣款停滞（ADR 0077）：与扣款尝试页同一口径（一张账单只落一个桶）。 */
    public record OverviewChargeStats(long stalledInvoices, long stalledAmountMinor) {}

    /**
     * 三类悬置（ADR 0115）：只数自动机制已经放弃的那部分——支付与扣款都取「超窗口」，
     * 退款取「发起超过处理超时」。三个数不合并，因为处置动作完全不同。
     */
    /**
     * 三类悬置的「还未处理」量（ADR 0115 / 0119）。
     *
     * <p>前三个是**未结案**口径（已剔除人工结案标记的单），后三个是其中**已人工结案**的客观数——
     * 一按结案就把数字抹掉会让事实消失，所以两个口径一起给。</p>
     */
    public record OverviewParkedStats(
            long payments,
            long charges,
            long refunds,
            long reviewedPayments,
            long reviewedCharges,
            long reviewedRefunds) {}

    /**
     * 一类手动介入的窗口内统计（ADR 0118）。
     *
     * <p>{@code attempts} 是审计条数（同一张单点三次算三次），{@code orders} 是被动过的单据张数，
     * {@code stillStuck} 是其中**当前仍在悬置状态**的张数——三个数回答的是不同问题，不能合并：
     * 次数涨而单据数不涨说明有人在反复点同一张，{@code stillStuck} 长期等于 {@code orders} 说明这类单
     * 靠按钮救不了。</p>
     */
    public record ManualActionStat(long attempts, long orders, long stillStuck) {}

    /**
     * 三类手动介入的效果回看（ADR 0118），窗口由调用方按配置算好传入。
     *
     * <p>数据来自审计表，动作口径就是三个已有的 action：普通支付回查、扣款未知回查、退款重放。</p>
     */
    public record OverviewManualActions(
            ManualActionStat paymentRecover, ManualActionStat chargeRecover, ManualActionStat refundReplay) {}

    /**
     * 控制台运营总览（ADR 0077 / 0115）：七个区块一次返回，全部复用各页面已有的只读投影。
     *
     * <p>口径耦合是已知成本：任何区块改了统计方式，必须同步这里与对应页面，否则首页与列表会互相打脸。
     */
    public record ConsoleOverviewView(
            Instant asOf,
            LocalDate bizDate,
            OverviewOrderStats payments,
            OverviewOrderStats refunds,
            OverviewReconStats recon,
            OverviewLedgerStats ledger,
            OverviewWebhookStats webhook,
            OverviewChargeStats charge,
            OverviewParkedStats parked,
            OverviewManualActions manualActions) {}

    /**
     * 工单对应的本地单据（ADR 0076）：只给跳转与确认身份所需的最小字段，不复刻单据详情。
     * {@code null} 表示本地没有这张单（`CHANNEL_ONLY` 天生如此），不是错误。
     */
    public record ReconLocalOrder(String kind, String orderNo, String status, Instant createdAt) {}

    /**
     * 工单详情（ADR 0075）：{@code ticket} 复用列表投影，{@code batch} 是**原始批次行**——不按商户重算
     * （批次汇总是全批次的，商户视角下的切片在批次列表接口里），{@code timeline} 按时间正序，
     * {@code localOrder} 是反查出的本地支付单/退款单（ADR 0076）。
     */
    public record ReconTicketDetail(
            ReconTicketRow ticket,
            ReconBatchRow batch,
            List<ReconTicketTimelineEntry> timeline,
            ReconLocalOrder localOrder) {}

    /**
     * 工单账龄分档（ADR 0074）：`bucket` 取 `LT_1D` / `D1_3` / `D3_7` / `GT_7`，四档固定全量返回，
     * 0 也在。金额按「本地侧优先、缺失取渠道侧」求和，两侧不相加（同一笔钱不能算两遍）。
     */
    public record ReconTicketAgingBucket(String bucket, long tickets, long amountMinor) {}

    /**
     * 工单积压快照（ADR 0074）：{@code oldestOpenSeconds} 无待处理工单时为 null，不是 0——
     * 0 会被读成「刚有一张」，null 才是「没有」。
     */
    public record ReconTicketAgingView(
            long openTickets, Long oldestOpenSeconds, List<ReconTicketAgingBucket> buckets) {}

    /** Webhook 配置视图；secret 只返回是否已配置，不回显明文。 */
    public record WebhookConfigView(
            String merchantId,
            String endpoint,
            boolean enabled,
            boolean secretConfigured,
            Instant createdAt,
            Instant updatedAt) {}

    /** secret 为空表示沿用已保存的密钥。 */
    public record UpdateWebhookConfigRequest(String endpoint, String secret, Boolean enabled) {}

    public record WebhookDeliveryRow(
            String id,
            String merchantId,
            String aggregateType,
            String aggregateId,
            String eventType,
            String status,
            int attempts,
            String lastError,
            Instant createdAt,
            Instant sentAt) {}

    /** 投递积压概览：各状态计数与最老待投递事件时间，按登录商户切片；alerting 表示是否达到告警阈值。 */
    public record WebhookDeliverySummary(
            long pending, long sending, long sent, long dead, Instant oldestPendingCreatedAt, boolean alerting) {}

    /** 扣款尝试：一条关联账单的支付单，attemptNo 为同一账单内按创建顺序的序号。 */
    public record ChargeAttemptRow(
            String paymentOrderId,
            String invoiceId,
            String subscriptionId,
            /** 订阅当前状态，前端据此标出暂停冻结（ADR 0059）。 */
            String subscriptionStatus,
            String customerId,
            int attemptNo,
            long amountMinor,
            String currency,
            String provider,
            String status,
            String channelTradeNo,
            String failureReason,
            /** 扣款停滞原因，见 ADR 0060；null 表示无需归因（账单已收口或从未失败）。 */
            String stallReason,
            Instant createdAt,
            Instant updatedAt,
            /** 人工结案标记（ADR 0119）；null 表示还没人核对过这张单。 */
            ManualReviewSummary manualReview) {}

    /** 停滞概览的一个分桶：原因枚举名 + 涉及待收账单数 + 金额合计（ADR 0062）。 */
    public record ChargeStallBucket(String reason, long invoices, long amountMinor) {}

    /**
     * 扣款停滞概览（ADR 0062）：按待收账单去重后按原因分桶，五个原因固定全量返回，0 也在。
     * 金额是命中账单的最小货币单位原始求和，归因为 {@code null} 的账单不计入。
     */
    public record ChargeStallSummaryView(
            long stalledInvoices, long stalledAmountMinor, List<ChargeStallBucket> buckets) {}

    /** 账本一致性差异：一张成功的支付、退款或已出账结算批次与它应有的凭证对不上（ADR 0063、0094）。 */
    public record LedgerIntegrityFinding(
            /** 单据类型：{@code PAYMENT} / {@code REFUND} / {@code SETTLEMENT}。 */
            String orderType,
            String orderId,
            String merchantId,
            /** 单据本应记入的金额（最小货币单位）。 */
            long expectedAmountMinor,
            /** 凭证借方合计；凭证缺失时为 0。 */
            long actualAmountMinor,
            String currency,
            /** 差异类型，见 {@link LedgerIntegrityIssue}。 */
            String issue,
            /**
             * 人可读的补充说明，金额类差异为 null。
             *
             * <p>{@code SETTLED_WITH_DIFFS} 用它写差异条数与类型（ADR 0098）：这类问题的「多少钱」
             * 已由上面两个金额字段给出，剩下的信息是「差几条、差在哪」，塞不进枚举名。</p>
             */
            String detail,
            /**
             * 多余的那张凭证号，只在 {@code DUPLICATE_ENTRY} 时非空（ADR 0130 决策 5）。
             *
             * <p>不塞进 {@code detail}：那是给人读的散文，让前端解析字符串取凭证号，格式一改就断。
             * 前端据此决定是否显示「红冲多余凭证」按钮。</p>
             */
            String redundantEntryNo,
            /**
             * 该行涉及的凭证号（ADR 0131）：SQL 侧 {@code string_agg} 聚合，前端展开时按它批量取分录。
             *
             * <p>不让前端按单号反推「这单有哪些凭证」——那需要前端把六种凭证号前缀规则抄一遍，
             * 规则一改就两头改；巡检本来就在扫这批凭证，顺手带出来是零成本。</p>
             */
            List<String> entryNos,
            Instant occurredAt) {}

    /** 账本一致性巡检的一个分桶：差异类型 + 命中条数，三者固定全量返回（0 也在）。 */
    public record LedgerIntegrityBucket(String issue, long count) {}

    /**
     * 全账试算平衡（ADR 0090）：一次聚合覆盖全部历史，不受逐笔巡检的窗口限制。
     *
     * <p>按币种分组是因为 {@code amount_minor} 跨币种不可相加；每个币种各自应当借贷相等。
     * {@code accounts} 是科目净额（余额），不是差异——资产类天然借方大于贷方。
     */
    public record LedgerTrialBalanceView(
            /** 全表凭证数（{@code journal_entry}）。 */
            int checkedEntries,
            /** 全表分录数（{@code journal_line}）。 */
            int checkedLines,
            /** 按币种的借贷合计与差额，差额非 0 即全表不平衡。 */
            List<TrialBalanceCurrency> totals,
            /** 全表借贷不等的凭证数；{@code imbalances} 是它的明细（受 limit 限制）。 */
            long imbalancedEntries,
            List<TrialBalanceImbalance> imbalances,
            List<TrialBalanceAccount> accounts) {}

    /** 一个币种的借贷合计；{@code differenceMinor = debitMinor - creditMinor}，非 0 即异常。 */
    public record TrialBalanceCurrency(String currency, long debitMinor, long creditMinor, long differenceMinor) {}

    /** 一张借贷不等的凭证：全表扫描，与逐笔巡检的窗口无关。 */
    public record TrialBalanceImbalance(
            String entryNo, String currency, long debitMinor, long creditMinor, Instant occurredAt) {}

    /**
     * 商户待结算净额视图（ADR 0091）：账本没有商户维度，商户由凭证号反查业务单得到。
     *
     * <p>孤儿凭证归不了商户，所以各行净额之和可能小于全表 {@code 2201} 净额，差额即孤儿——
     * 这不是 bug，页面必须给出这句话。
     */
    public record MerchantBalanceView(int checkedMerchants, List<MerchantBalanceRow> rows) {}

    /**
     * 一个商户一个币种一行：收款、退款、已出账、净额、凭证数。
     *
     * <p>只给净额会丢掉「大进大出」与「几乎没量」的区别（净额都可能是 0），所以三个数一起给；
     * 不拆 1101 / 2201 两个科目——按记账规则两者同额对冲，拆开只是同一数字抄两遍。
     */
    public record MerchantBalanceRow(
            String merchantId,
            /** 商户名；商户被删除时为 null，前端回落显示编码。 */
            String merchantName,
            String currency,
            /** 累计收款（支付成功的凭证金额）。 */
            long paidMinor,
            /** 累计退款（退款成功的凭证金额，从收款里扣）。 */
            long refundedMinor,
            /** 已出账（结算凭证金额，从待结算里扣）；不扣会导致同一笔钱被结算两次。 */
            long settledMinor,
            /** 待结算净额 = 收款 - 退款 - 已出账；可为负（退款多于收款时为商户垫钱）。 */
            long payableMinor,
            /** 这行数字背后的凭证条数，衡量证据密度。 */
            int entryCount) {}

    /**
     * 一个科目的借贷合计与净额；{@code netMinor} 按科目方向理解（资产类借减贷、负债类贷减借），
     * 这里直接给 {@code debitMinor - creditMinor}，方向由 {@code accountName} 与常识判断。
     */
    public record TrialBalanceAccount(
            String accountCode,
            String accountName,
            String currency,
            long debitMinor,
            long creditMinor,
            long netMinor) {}

    /**
     * 账本一致性巡检（ADR 0063、ADR 0089）：最近 N 条成功单据里，凭证缺失、借贷不平或金额不符的清单。
     * 只读、只报错，不提供补账动作；金额是最小货币单位的原始值。
     *
     * <p>{@code checkedEntries} 是匹配凭证号前缀的凭证条数（孤儿扫描的覆盖面），与 {@code checkedPayments}
     * / {@code checkedRefunds} / {@code checkedSettlements} 的单据数不是一回事：
     * 只看差异数分不清「没有孤儿」与「压根没扫凭证」。
     *
     * <p>{@code checkedSettlements} 只数净额大于 0 的已出账批次：净额为零的批次按设计不产生凭证
     * （ADR 0093 决策 5），把它们算进来会让缺口看起来像异常。
     */
    public record LedgerIntegrityView(
            int checkedPayments,
            int checkedRefunds,
            int checkedSettlements,
            int checkedEntries,
            long totalFindings,
            List<LedgerIntegrityBucket> byIssue,
            List<LedgerIntegrityFinding> findings) {}

    /**
     * 一张凭证的巡检下钻视图（ADR 0131）。
     *
     * <p>带分录明细而不是只给合计：「哪张凭证记错了」在合计上完全看不出来——两笔 199 与一笔 398
     * 的合计一样，区别全在分录里。</p>
     */
    public record LedgerEntryDetail(
            String entryNo,
            /** 凭证归集的业务单号（ADR 0128 的 {@code subject_no}），未归集为 null。 */
            String subjectNo,
            long debitMinor,
            long creditMinor,
            String currency,
            Instant occurredAt,
            /** 是否已有对应的 {@code JE-REVERSAL-<本凭证>}。 */
            boolean reversed,
            /**
             * 服务端判定能否红冲：人工补账凭证且未被红冲。
             *
             * <p>前端只看这个字段，不再自己判 {@code JE-MANUAL-} 前缀——红冲接口本来只收人工凭证
             * （ADR 0124 决策 1），同一条规则写两遍必然漂移。</p>
             */
            boolean reversible,
            List<LedgerEntryLine> lines) {}

    /** 凭证的一条分录。 */
    public record LedgerEntryLine(
            String accountCode, String accountName, String direction, long amountMinor, String currency) {}

    /** 批量取凭证的结果：未命中的凭证号不出现在 {@code entries} 里，由前端按行对齐。 */
    public record LedgerEntryLookupView(List<LedgerEntryDetail> entries) {}

    /** 套餐行：控制台只读投影，与开放 API 的 PlanDetail 字段一致，便于前端复用类型。 */
    public record PlanRow(
            String id,
            String merchantId,
            String code,
            String name,
            long amountMinor,
            String currency,
            String periodUnit,
            int periodLength,
            int trialDays,
            String status,
            Instant createdAt,
            Instant updatedAt) {}

    /**
     * 控制台创建套餐：merchantId 仅平台管理员可用来指定归属，商户用户忽略。
     * <p>
     * 账期优先取 {@code periodUnit} + {@code periodLength}；只给 {@code periodDays} 时按等长天数（ADR 0049）。
     */
    public record CreatePlanConsoleRequest(
            String code,
            String name,
            long amountMinor,
            String currency,
            String periodUnit,
            Integer periodLength,
            Integer periodDays,
            Integer trialDays,
            String merchantId) {}

    /** 控制台改价（ADR 0046）：effectiveFrom 省略为当前时间，只作记录。 */
    public record AddPlanPriceConsoleRequest(long amountMinor, String currency, Instant effectiveFrom) {}

    /** 控制台迁移存量订阅（ADR 0047）：来源必须是已退役价目，目标必须是当前在售价。 */
    public record MigratePlanPriceConsoleRequest(String fromPriceId, String toPriceId, Integer limit) {}

    /** 订阅行：只读投影，用于控制台按商户查看订阅状态与账期。 */
    public record SubscriptionRow(
            String id,
            String merchantId,
            String customerId,
            String planCode,
            long amountMinor,
            String currency,
            String status,
            Instant currentPeriodStart,
            Instant currentPeriodEnd,
            Instant trialEnd,
            String periodUnit,
            Integer periodLength,
            Integer periodAnchorDay,
            String pendingPlanCode,
            Long pendingAmountMinor,
            boolean cancelAtPeriodEnd,
            /** 暂停起点，为空表示未暂停（ADR 0057）。 */
            Instant pausedAt,
            Instant createdAt,
            Instant updatedAt) {}

    /** 账单行：订阅与商户沿订阅继承，paidAt 与 paymentOrderId 为空表示尚未收款。 */
    public record InvoiceRow(
            String id,
            String subscriptionId,
            /** {@code PERIOD} 按期账单，{@code PRORATION} 升级补差账单（ADR 0052）。 */
            String kind,
            String customerId,
            String merchantId,
            long amountMinor,
            String currency,
            String status,
            Instant periodStart,
            Instant periodEnd,
            Instant dueAt,
            Instant paidAt,
            String paymentOrderId,
            Instant createdAt) {}

    /** 账单概览的一个分桶：状态或类型编码 + 数量 + 金额合计（最小货币单位，ADR 0056）。 */
    public record InvoiceSummaryBucket(String key, long count, long amountMinor) {}

    /**
     * 账单金额概览：命中筛选的全部账单总计，再按状态与类型各分一次桶（ADR 0056）。
     * 金额是原始求和，作废账单计入总计并单独成桶，不做净额抵扣与币种换算。
     */
    public record InvoiceSummaryView(
            long totalCount,
            long totalAmountMinor,
            List<InvoiceSummaryBucket> byStatus,
            List<InvoiceSummaryBucket> byKind) {}

    /** 手动重扣结果：新支付单号与实际状态，前端据此提示成功或仍失败。 */
    public record ChargeRetryResponse(String paymentOrderId, String status) {}

    /**
     * 扣款未知单的手动回查结果（ADR 0116）：`outcome` 直接取 {@code SettlementOutcome} 的枚举名，
     * `status` 是回查后的当前状态——两者都要给，前端才能区分「渠道确认成功」与「单据本来就不是 PAYING」。
     */
    public record ChargeRecoverResult(String paymentOrderId, String outcome, String status) {}

    /**
     * 退款卡单手动重放结果（ADR 0117）：`outcome` 取 {@code RefundReplayOutcome} 的枚举名，
     * `status` 是重放后的退款单状态，两者都要给——
     * `SKIPPED` 时前端才有依据说「它已经不是处理中了」。
     */
    public record RefundReplayResult(String refundId, String outcome, String status) {}

    /**
     * 一条生效的人工结案标记（ADR 0119）。挂到列表行上，运营一眼能看出「这张核过了」。
     *
     * @param conclusion 结论枚举：`CHANNEL_CONFIRMED` / `CHANNEL_ABSENT` / `MANUAL_SETTLED` / `OTHER`
     */
    /** 结案请求体（ADR 0119）：{@code conclusion} 取四值枚举，{@code note} 0–512 字。 */
    public record MarkManualReviewRequest(String conclusion, String note) {}

    /** 撤销请求体（ADR 0119）：原因必填，1–512 字。 */
    public record RevokeManualReviewRequest(String reason) {}

    /** 红冲的请求体只有原因（ADR 0124）：金额、科目、方向都照抄原凭证后反转，人不能填。 */
    public record ReverseLedgerEntryRequest(String reason) {}

    public record ManualReviewSummary(
            String id,
            String targetType,
            String targetId,
            String conclusion,
            String note,
            String actor,
            Instant createdAt) {}

    /**
     * 人工结案台账的一行（ADR 0120）：结案记录本体 + 撤销三列 + 单据当前状态。
     *
     * <p>{@code stillStuck} 由服务端按单据状态算好（支付 {@code PAYING}、退款 {@code PROCESSING}）：
     * 「什么算还没完成」是领域知识，散到前端迟早漂移。单据行缺失时后五个字段为 null，行本身照常显示。</p>
     */
    public record ManualReviewLogRow(
            String id,
            String targetType,
            String targetId,
            String conclusion,
            String note,
            String actor,
            Instant createdAt,
            boolean revoked,
            Instant revokedAt,
            String revokedBy,
            String revokeReason,
            String orderStatus,
            boolean stillStuck,
            /** 这条结案是否让单据退出了后台自动重放（生效 + 终局结论，ADR 0121）。 */
            boolean stopsRetry,
            /** 账上有没有落点（`JE-PAY-<单号>` / `JE-REFUND-<单号>` / `JE-MANUAL-<单号>`，ADR 0122 / 0123）。 */
            boolean hasLedgerEntry,
            /** 当前生效的凭证号；没有落点时为 null。红冲按钮要靠它指向具体对象（ADR 0124）。 */
            String ledgerEntryNo,
            /** 该凭证是否已被红冲：原凭证仍在，但净额已归零（ADR 0124）。 */
            boolean entryReversed,
            Long amountMinor,
            String currency,
            String merchantId) {}

    /**
     * 结案台账汇总（ADR 0120）：后两个数是「结案有没有用」。
     *
     * <p>{@code activeStuck} 高说明渠道确实没结果，该去推对账侧人工平账；{@code activeSettled} 高说明
     * 结案用得太早。两数都只统计生效结案，已撤销的不参与。</p>
     */
    /**
     * 人工补账的结果（ADR 0123）：凭证号本身就是完成标记，前端拿它显示「已入账」。
     *
     * @param amountMinor 照抄单据金额，不是人填的
     */
    public record ManualLedgerEntryView(
            String entryNo,
            String targetType,
            String targetId,
            long amountMinor,
            String currency,
            String merchantId,
            Instant occurredAt) {}

    public record ManualReviewLogOverview(
            long active,
            long revoked,
            long activeStuck,
            long activeSettled,
            /** 生效 `MANUAL_SETTLED` 但账上无凭证的单数：人说了结、账上没有这笔（ADR 0122）。 */
            long settledUnbooked) {}

    /**
     * 红冲人工补账凭证的结果（ADR 0124）。
     *
     * @param entryNo 红冲凭证号 `JE-REVERSAL-<原凭证号>`
     * @param reversedEntryNo 被冲掉的原凭证号
     * @param amountMinor 冲销总额（= 原凭证借方合计），照抄不是人填的
     */
    public record LedgerReversalView(
            String entryNo,
            String reversedEntryNo,
            String reason,
            long amountMinor,
            String currency,
            Instant occurredAt) {}

    /**
     * 订阅详情：本体 + 当前支付方式 + 账单统计 + 最近账单与扣款尝试（各 5 条，ADR 0045）。
     * 支付方式为空表示尚未绑定，永不返回渠道 token。
     */
    public record SubscriptionDetailView(
            String id,
            String merchantId,
            String customerId,
            String planCode,
            long amountMinor,
            String currency,
            String status,
            Instant currentPeriodStart,
            Instant currentPeriodEnd,
            Instant trialEnd,
            String periodUnit,
            Integer periodLength,
            Integer periodAnchorDay,
            /** 待生效套餐编码；为空表示没有待生效变更（ADR 0051）。 */
            String pendingPlanCode,
            /** 待生效每期金额，分。 */
            Long pendingAmountMinor,
            /** 待生效变更的生效时间，等于当前账期结束。 */
            Instant pendingEffectiveAt,
            boolean cancelAtPeriodEnd,
            /** 暂停起点，为空表示未暂停（ADR 0057）。 */
            Instant pausedAt,
            Instant createdAt,
            Instant updatedAt,
            PaymentMethodSummary paymentMethod,
            BillingStats stats,
            List<InvoiceRow> recentInvoices,
            List<ChargeAttemptRow> recentChargeAttempts) {}

    /** 支付方式脱敏视图：只给展示信息，不含 token。 */
    public record PaymentMethodSummary(
            String id,
            String provider,
            String brand,
            String last4,
            Integer expMonth,
            Integer expYear,
            String status,
            Instant createdAt) {}

    /** 订阅下的账单与扣款统计：详情页顶部直接给出待处理量。 */
    public record BillingStats(long total, long open, long paid, long voided, long failedAttempts) {}

    /** 账单详情：本体 + 来源订阅摘要 + 该账单全部扣款尝试（按时间正序）。 */
    public record InvoiceDetailView(
            String id,
            String subscriptionId,
            /** {@code PERIOD} 按期账单，{@code PRORATION} 升级补差账单（ADR 0052）。 */
            String kind,
            String customerId,
            String merchantId,
            long amountMinor,
            String currency,
            String status,
            Instant periodStart,
            Instant periodEnd,
            Instant dueAt,
            Instant issuedAt,
            Instant paidAt,
            String paymentOrderId,
            String voidReason,
            Instant createdAt,
            Instant updatedAt,
            SubscriptionBrief subscription,
            List<ChargeAttemptRow> chargeAttempts) {

        /** 主查询先建出不带尝试链的详情，再补上该账单的扣款尝试。 */
        public InvoiceDetailView withChargeAttempts(List<ChargeAttemptRow> attempts) {
            return new InvoiceDetailView(
                    id,
                    subscriptionId,
                    kind,
                    customerId,
                    merchantId,
                    amountMinor,
                    currency,
                    status,
                    periodStart,
                    periodEnd,
                    dueAt,
                    issuedAt,
                    paidAt,
                    paymentOrderId,
                    voidReason,
                    createdAt,
                    updatedAt,
                    subscription,
                    attempts);
        }
    }

    /** 账单详情里的订阅摘要：够看清「哪一份订阅、什么状态、当前账期」。 */
    public record SubscriptionBrief(
            String id,
            String planCode,
            String status,
            String customerId,
            String merchantId,
            long amountMinor,
            String currency,
            Instant currentPeriodStart,
            Instant currentPeriodEnd,
            boolean cancelAtPeriodEnd) {}

    /** 结算批次列表行（ADR 0092）。净额是派生值，服务端算好再给，避免前端各算一遍。 */
    public record SettlementView(
            String id,
            String merchantId,
            /** 商户名；商户行被删的可能不存在（只读投影不依赖外键保证），此时为 null。 */
            String merchantName,
            String currency,
            LocalDate periodStart,
            LocalDate periodEnd,
            long paidMinor,
            long refundedMinor,
            long netMinor,
            int itemCount,
            String status,
            String voidReason,
            /** 出账时间；未出账为 null。 */
            Instant settledAt,
            /** 结算凭证号 {@code JE-SETTLE-<批次号>}；净额为 0 的出账没有凭证，为 null。 */
            String journalEntryNo,
            /** 冲红时间；未冲红为 null（ADR 0095）。 */
            Instant reversedAt,
            /** 冲红凭证号 {@code JE-UNSETTLE-<批次号>}；净额为 0 的批次没有凭证可反向，为 null。 */
            String reversalEntryNo,
            /** 冲红原因；未冲红为 null。 */
            String reversalReason,
            Instant createdAt,
            Instant updatedAt) {}

    /** 结算明细行：一条账本凭证。 */
    public record SettlementItemRow(
            String entryNo, String kind, long amountMinor, String currency, Instant occurredAt) {}

    /** 结算批次详情：批次头 + 逐凭证明细 + 出账闸门状态。 */
    public record SettlementDetailView(
            SettlementView batch, List<SettlementItemRow> items, SettlementBlockerView blockers) {}

    /**
     * 出账闸门（ADR 0097）：该商户该币种在该业务日区间内还有多少未闭合的对账差异。
     *
     * <p>放在详情里是为了让运营在按按钮之前就知道会被拦；{@code enforced} 为假时差异只记日志不拦，
     * 前端据此把提示降级成提醒。</p>
     */
    public record SettlementBlockerView(int openDiffTickets, List<String> diffTypes, boolean enforced) {}

    /** 生成结算批次：期间是业务日半开区间 {@code [periodStart, periodEnd)}。 */
    public record GenerateSettlementRequest(
            String merchantId, String currency, LocalDate periodStart, LocalDate periodEnd) {}

    /** 作废结算批次：原因必填，作废是状态不删明细。 */
    public record VoidSettlementRequest(String reason) {}

    /** 冲红结算批次：原因必填；金额不在请求体里，反向凭证固定取批次净额（ADR 0095）。 */
    public record ReverseSettlementRequest(String reason) {}

    /** 结算对账单快照（ADR 0096）：金额与批次状态都是生成时刻的复制，不会随后续冲红改变。 */
    public record SettlementStatementView(
            String id,
            String batchId,
            String merchantId,
            /** 商户名实时取，只用于展示——归属以 merchantId 为准，改名不影响对账。 */
            String merchantName,
            String currency,
            LocalDate periodStart,
            LocalDate periodEnd,
            long paidMinor,
            long refundedMinor,
            long netMinor,
            int itemCount,
            /** 生成时刻的批次状态：CONFIRMED / SETTLED / REVERSED。 */
            String batchStatus,
            String journalEntryNo,
            String reversalEntryNo,
            Instant generatedAt,
            String generatedBy) {}

    /** 对账单明细行：一条账本凭证，金额恒为正，方向由 kind 表达。 */
    public record SettlementStatementItemRow(
            int lineNo, String entryNo, String kind, long amountMinor, String currency, Instant occurredAt) {}

    /** 对账单详情：快照头 + 明细。 */
    public record SettlementStatementDetailView(
            SettlementStatementView statement, List<SettlementStatementItemRow> items) {}

    /**
     * 月度对账单（ADR 0100）：发给商户的"这个月结了多少"的快照。
     *
     * <p>粒度是商户 + 币种 + 月份，生成后只增不改；{@code netMinor = settledMinor - reversedMinor}。</p>
     */
    public record SettlementMonthStatementView(
            String id,
            String merchantId,
            String merchantName,
            String currency,
            String month,
            LocalDate monthStart,
            LocalDate monthEndExclusive,
            int settledCount,
            long settledMinor,
            int reversedCount,
            long reversedMinor,
            long netMinor,
            int eventCount,
            Instant generatedAt,
            String generatedBy,
            /** 组内第几版（ADR 0111）：同商户 + 同月 + 同币种按生成时间升序，从 1 起算。 */
            int versionNo,
            /** 组内共几版；为 1 说明这个月这一版是唯一一份，前端不必显示任何版本徽标。 */
            int versionCount) {}

    /** 月度对账单的一行事件：出账或冲红，金额恒为正，方向由 {@code direction} 表达。 */
    public record SettlementMonthStatementItemRow(
            int lineNo,
            String direction,
            String batchId,
            String batchStatus,
            String currency,
            LocalDate periodStart,
            LocalDate periodEnd,
            long netMinor,
            String journalEntryNo,
            String reversalEntryNo,
            Instant occurredAt) {}

    /** 月度对账单详情：快照头 + 事件行。 */
    public record SettlementMonthStatementDetailView(
            SettlementMonthStatementView statement, List<SettlementMonthStatementItemRow> items) {}

    /**
     * 生成月度对账单的请求（ADR 0100）。
     *
     * <p>{@code merchantId} 只对平台管理员有意义：商户用户的归属取自登录态，请求体里的值会被忽略。
     * {@code month} 必填（{@code YYYY-MM}），不默认当前月——对账单是对某个已结束月份的定稿，猜月份容易发错。</p>
     */
    public record GenerateMonthStatementRequest(String merchantId, String currency, String month) {}

    /**
     * 批量出单请求（ADR 0101）。
     *
     * <p>{@code merchantIds} 省略即「这个月该币种有资金流的全部商户」；显式给出时只处理这些，
     * 且要求每个商户都存在（有一户不存在就整体 404）。{@code limit} 同时是枚举与显式列表的上限。</p>
     */
    public record GenerateMonthStatementBatchRequest(
            String currency, String month, List<String> merchantIds, Integer limit) {}

    /** 批量出单里的一户结果：{@code CREATED} / {@code REUSED} / {@code SKIPPED} / {@code FAILED}。 */
    public record SettlementMonthStatementBatchItem(
            String merchantId, String status, String statementId, Long netMinor, String message) {}

    /** 批量出单结果：五个计数 + 逐户结论。整批不因某一家失败而失败。 */
    public record SettlementMonthStatementBatchView(
            String month,
            String currency,
            int requested,
            int created,
            int reused,
            int skipped,
            int failed,
            List<SettlementMonthStatementBatchItem> items) {}

    /**
     * 出单覆盖的一行（ADR 0103）。
     *
     * <p>{@code status}：{@code MISSING} 该出没出、{@code MULTI_VERSION} 多个版本（冲红补发）、
     * {@code EXTRA} 没有资金流却有单、{@code COVERED} 正好一份。商户名不进视图——快照里不存名字，
     * 归属只认 {@code merchantId}（同 ADR 0096/0100）。</p>
     */
    public record SettlementMonthStatementCoverageRow(
            String merchantId,
            boolean expected,
            int statementCount,
            String latestStatementId,
            Long latestNetMinor,
            Instant latestGeneratedAt,
            String status) {}

    /**
     * 出单覆盖概览：五个计数 + 行（异常优先）。
     *
     * <p>{@code truncated=true} 表示还有没列出来的商户——它是查看动作，截断比 400 有用，
     * 但不假装完整。</p>
     */
    public record SettlementMonthStatementCoverageView(
            String month,
            String currency,
            int expected,
            int covered,
            int missing,
            int multiVersion,
            int extra,
            boolean truncated,
            List<SettlementMonthStatementCoverageRow> rows) {}

    /** 漂移自检里的一侧数字（ADR 0105）：与单据字段同名，前端不用再做映射。 */
    public record SettlementMonthStatementDriftTotals(
            int settledCount,
            long settledMinor,
            int reversedCount,
            long reversedMinor,
            long netMinor,
            int eventCount) {}

    /** 一项不一致：字段名 + 快照值 + 当期值。{@code MATCH} 时清单为空。 */
    public record SettlementMonthStatementDriftField(String field, long stored, long current) {}

    /**
     * 单据与当期口径的漂移（ADR 0105）。
     *
     * <p>{@code status} 三态：{@code MATCH} / {@code DRIFT} / {@code GONE}（{@code current} 为 null，
     * 当期该商户该月该币种已没有事件）。漂移不是错误，快照本就不动，这里只解释差在哪。</p>
     */
    public record SettlementMonthStatementDriftView(
            String statementId,
            String merchantId,
            String month,
            String currency,
            String status,
            SettlementMonthStatementDriftTotals stored,
            SettlementMonthStatementDriftTotals current,
            List<SettlementMonthStatementDriftField> fields) {}

    /**
     * 整月漂移体检（ADR 0107）：扫过几份、几份一致、几份变了、几份没了。
     *
     * <p>{@code rows} 只含不一致的，元素复用 {@link SettlementMonthStatementDriftView}——
     * 体检的一行与单份自检的结论是同一种东西，前端因此可以共用一套渲染。
     * {@code truncated=true} 表示当月单据数触到上限。</p>
     */
    public record SettlementMonthStatementDriftScanView(
            String month,
            String currency,
            int scanned,
            int matched,
            int drifted,
            int gone,
            boolean truncated,
            List<SettlementMonthStatementDriftView> rows) {}

    /**
     * 月报里的一个币种汇总（ADR 0099）。
     *
     * <p>{@code netMinor = settledMinor - reversedMinor}：当月出账减去**当月发生的**冲红。
     * 冲红可能来自上个月出账的批次，所以这里不是「本月批次里状态为 REVERSED 的那些」。</p>
     */
    public record SettlementMonthlyBucket(
            String currency,
            int settledCount,
            long settledMinor,
            int reversedCount,
            long reversedMinor,
            long netMinor) {}

    /**
     * 月报里的一条资金事件（ADR 0099）：同一批次可能出现两次——出账一次、跨月冲红再一次。
     *
     * @param direction {@code SETTLE}（出账，计入 {@code settledAt} 所在月）或 {@code REVERSE}（冲红，
     *     计入 {@code reversedAt} 所在月）；金额恒为批次净额的正数，方向由本字段表达
     * @param occurredAt 该事件的发生时间：出账取 {@code settled_at}，冲红取 {@code reversed_at}
     * @param batchStatus 批次**当前**状态（{@code SETTLED} / {@code REVERSED}），只是参考，不是归月依据
     */
    public record SettlementMonthlyEvent(
            String batchId,
            String merchantId,
            String merchantName,
            String currency,
            LocalDate periodStart,
            LocalDate periodEnd,
            long netMinor,
            String direction,
            String batchStatus,
            String journalEntryNo,
            String reversalEntryNo,
            Instant occurredAt) {}

    /** 结算月报（ADR 0099）：月份、按币种的汇总、当月事件流。 */
    public record SettlementMonthlyView(
            String month,
            LocalDate monthStart,
            LocalDate monthEndExclusive,
            List<SettlementMonthlyBucket> totals,
            List<SettlementMonthlyEvent> events) {}
}
