package io.github.rock.yichen.pay.app.settlement;

import io.github.rock.yichen.pay.core.money.Money;
import io.github.rock.yichen.pay.core.port.LedgerPort;
import io.github.rock.yichen.pay.core.port.SettlementRepository;
import io.github.rock.yichen.pay.core.settlement.SettlementBatch;
import io.github.rock.yichen.pay.core.settlement.SettlementStatus;
import io.github.rock.yichen.pay.ledger.SettlementPosting;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Currency;
import java.util.List;
import java.util.Locale;
import java.util.NoSuchElementException;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 结算批次用例实现（ADR 0092）。
 *
 * <p>三处刻意的取舍：</p>
 * <ul>
 *   <li>期间用业务日、边界换算用 {@code yichen.reconciliation.zone}，与日终对账同一口径；</li>
 *   <li>冲突（凭证已被别的生效批次占用）一律拒绝而不是跳过，静默跳会让批次金额小于商户预期；</li>
 *   <li>唯一索引是最后一道防线：并发下先查后写会漏，插入冲突翻译成同一个 409。</li>
 * </ul>
 */
@Service
public class SettlementApplicationServiceImpl implements SettlementApplicationService {

    private static final Logger log = LoggerFactory.getLogger(SettlementApplicationServiceImpl.class);

    /** 单个批次的凭证上限：生成是一次全区间扫描，区间选成一年会拖住整个请求。 */
    static final int MAX_ITEMS = 2000;

    /** 期间上限（天）。一格季度是常态，超过一年基本是选错日期。 */
    static final int MAX_PERIOD_DAYS = 366;

    /** 列表上限，与其它控制台列表保持同一量级。 */
    static final int MAX_LIST_LIMIT = 200;

    private final SettlementRepository repository;
    private final LedgerPort ledger;
    private final SettlementDiffGate diffGate;
    private final SettlementDiffPolicy diffPolicy;
    private final Clock clock;
    private final ZoneId zone;

    public SettlementApplicationServiceImpl(
            SettlementRepository repository,
            LedgerPort ledger,
            SettlementDiffGate diffGate,
            SettlementDiffPolicy diffPolicy,
            Clock clock,
            @Value("${yichen.reconciliation.zone:Asia/Shanghai}") String zone) {
        this.repository = repository;
        this.ledger = ledger;
        this.diffGate = diffGate;
        this.diffPolicy = diffPolicy;
        this.clock = clock;
        this.zone = ZoneId.of(zone);
    }

    @Override
    @Transactional
    public SettlementBatch.Created generate(GenerateSettlementCommand command, String scopeMerchantId) {
        String merchantId = requireText(command.merchantId(), "商户不能为空");
        if (scopeMerchantId != null && !scopeMerchantId.equals(merchantId)) {
            throw new NoSuchElementException("结算批次不存在: " + merchantId);
        }
        String currency = requireText(command.currency(), "币种不能为空").toUpperCase(Locale.ROOT);
        if (currency.length() != 3) {
            throw new IllegalArgumentException("币种必须是 3 位 ISO 代码: " + currency);
        }
        LocalDate start = command.periodStart();
        LocalDate end = command.periodEnd();
        if (start == null || end == null) {
            throw new IllegalArgumentException("结算期间不能为空");
        }
        if (!end.isAfter(start)) {
            throw new IllegalArgumentException("结算期间必须是非空半开区间，结束日必须晚于开始日");
        }
        if (end.toEpochDay() - start.toEpochDay() > MAX_PERIOD_DAYS) {
            throw new IllegalArgumentException("结算期间不能超过 " + MAX_PERIOD_DAYS + " 天: " + start + " ~ " + end);
        }
        Instant from = start.atStartOfDay(zone).toInstant();
        Instant to = end.atStartOfDay(zone).toInstant();

        List<String> occupied = repository.settledEntryNos(merchantId, currency, from, to);
        if (!occupied.isEmpty()) {
            throw new SettlementRejectedException(
                    "区间内已有 " + occupied.size() + " 张凭证被其他结算批次占用，" + "先作废占用它们的批次再重试: " + String.join(", ", occupied));
        }
        List<SettlementBatch.Item> items = repository.candidates(merchantId, currency, from, to);
        if (items.isEmpty()) {
            throw new SettlementRejectedException(
                    "区间内没有可结算的凭证: " + merchantId + " " + currency + " " + start + " ~ " + end);
        }
        if (items.size() > MAX_ITEMS) {
            throw new SettlementRejectedException("区间内凭证 " + items.size() + " 条，超过单批次上限 " + MAX_ITEMS + "，请缩短结算期间");
        }

        long paid = 0;
        long refunded = 0;
        for (SettlementBatch.Item item : items) {
            if (item.kind() == SettlementBatch.ItemKind.PAYMENT) {
                paid += item.amountMinor();
            } else {
                refunded += item.amountMinor();
            }
        }

        Instant now = clock.instant();
        SettlementBatch batch =
                SettlementBatch.draft(nextId(), merchantId, currency, start, end, paid, refunded, items.size(), now);
        try {
            repository.insert(batch, items);
        } catch (DuplicateKeyException e) {
            // 先查后写挡不住并发：唯一索引兜底，翻译成同一个 409
            throw new SettlementRejectedException("该商户该币种该期间已存在结算批次，或凭证刚被其他批次占用，请刷新后重试");
        }
        return new SettlementBatch.Created(batch, items);
    }

    @Override
    @Transactional
    public SettlementBatch settle(String batchId, String scopeMerchantId) {
        SettlementBatch batch = requireBatch(batchId, scopeMerchantId);
        if (batch.status() != SettlementStatus.CONFIRMED) {
            // 只有「运营认过」的批次才动钱；DRAFT 直接出账等于跳过确认
            throw new SettlementRejectedException("只有已确认的结算批次才能出账，当前状态: " + batch.status() + " (" + batch.id() + ")");
        }
        requireCleanReconciliation(batch);
        long net = batch.netMinor();
        if (net < 0) {
            // 负数意味着商户倒欠平台，划出去是反向收款，本步骤不支持；留给人工冲抵
            throw new SettlementRejectedException(
                    "负净额批次不能出账，留待后续批次冲抵: " + batch.id() + " 净额 " + net + " " + batch.currency());
        }

        Instant now = clock.instant();
        String entryNo = null;
        if (net > 0) {
            entryNo = SettlementPosting.entryNo(batch.id());
            ledger.post(SettlementPosting.settled(
                    batch.id(), Money.ofMinor(net, Currency.getInstance(batch.currency())), now));
        }
        batch.settle(now, entryNo);
        repository.update(batch);
        return batch;
    }

    @Override
    @Transactional
    public SettlementBatch reverse(String batchId, String reason, String scopeMerchantId) {
        SettlementBatch batch = requireBatch(batchId, scopeMerchantId);
        if (batch.status() != SettlementStatus.SETTLED) {
            // 只有已出账的批次能冲红：没动过钱的批次改数走作废重生成，不需要反向凭证
            throw new SettlementRejectedException("只有已出账的结算批次才能冲红，当前状态: " + batch.status() + " (" + batch.id() + ")");
        }

        Instant now = clock.instant();
        String reversalEntryNo = null;
        if (batch.netMinor() > 0) {
            // 金额取批次净额，不接受请求体里的数：冲掉多少必须等于当初付了多少
            reversalEntryNo = SettlementPosting.reversalEntryNo(batch.id());
            ledger.post(SettlementPosting.reversed(
                    batch.id(), Money.ofMinor(batch.netMinor(), Currency.getInstance(batch.currency())), now));
        }
        batch.reverse(reason, now, reversalEntryNo);
        repository.reverseAndRelease(batch);
        return batch;
    }

    @Override
    @Transactional
    public SettlementBatch confirm(String batchId, String scopeMerchantId) {
        SettlementBatch batch = requireBatch(batchId, scopeMerchantId);
        batch.confirm(clock.instant());
        repository.update(batch);
        return batch;
    }

    @Override
    @Transactional
    public SettlementBatch voidBatch(String batchId, String reason, String scopeMerchantId) {
        SettlementBatch batch = requireBatch(batchId, scopeMerchantId);
        batch.voidBatch(reason, clock.instant());
        repository.voidAndRelease(batch);
        return batch;
    }

    @Override
    public SettlementBatch.Created detail(String batchId, String scopeMerchantId) {
        SettlementBatch batch = requireBatch(batchId, scopeMerchantId);
        return new SettlementBatch.Created(batch, repository.items(batch.id()));
    }

    @Override
    public List<SettlementBatch> list(String merchantId, String status, String currency, int limit) {
        if (limit < 1 || limit > MAX_LIST_LIMIT) {
            throw new IllegalArgumentException("limit 必须在 1.." + MAX_LIST_LIMIT + " 之间");
        }
        SettlementStatus parsed = null;
        if (status != null && !status.isBlank()) {
            try {
                parsed = SettlementStatus.valueOf(status.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("未知的结算批次状态: " + status);
            }
        }
        String normalizedCurrency =
                currency == null || currency.isBlank() ? null : currency.trim().toUpperCase(Locale.ROOT);
        return repository.list(merchantId, parsed == null ? null : parsed.name(), normalizedCurrency, limit);
    }

    /**
     * 出账闸门（ADR 0097）：该商户该币种在该业务日区间内还有未闭合的对账差异时拒绝出账。
     *
     * <p>拦在出账而不是生成/确认：生成只是把凭证圈起来、确认是商户自助，都不动钱；出账是唯一对应
     * 线下真实划款的动作，也是唯一值得为「数没核干净」付一次拒绝成本的地方。策略可配置成只告警，
     * 留给渠道侧长期挂账这类关不掉的差异。</p>
     */
    private void requireCleanReconciliation(SettlementBatch batch) {
        SettlementDiffGate.OpenDiffs diffs =
                diffGate.openDiffs(batch.merchantId(), batch.currency(), batch.periodStart(), batch.periodEnd());
        if (diffs.clean()) {
            return;
        }
        String summary = diffs.byType().entrySet().stream()
                .map(entry -> entry.getKey() + " " + entry.getValue())
                .reduce((left, right) -> left + "、" + right)
                .orElse("");
        if (!diffPolicy.enforced()) {
            log.warn(
                    "结算出账放行：期间内仍有 {} 条未闭合对账差异（{}），批次 {} 商户 {} {} {}~{}",
                    diffs.total(),
                    summary,
                    batch.id(),
                    batch.merchantId(),
                    batch.currency(),
                    batch.periodStart(),
                    batch.periodEnd());
            return;
        }
        throw new SettlementRejectedException(
                "期间内还有 " + diffs.total() + " 条对账差异未闭合（" + summary + "），先把差异工单处理完再出账，批次: " + batch.id());
    }

    /** 越权与不存在统一 404：不告诉调用方「这个批次存在但不是你的」。 */
    private SettlementBatch requireBatch(String batchId, String scopeMerchantId) {
        SettlementBatch batch = repository
                .findById(requireText(batchId, "批次号不能为空"))
                .orElseThrow(() -> new NoSuchElementException("结算批次不存在: " + batchId));
        if (scopeMerchantId != null && !scopeMerchantId.equals(batch.merchantId())) {
            throw new NoSuchElementException("结算批次不存在: " + batchId);
        }
        return batch;
    }

    /** 批次号：{@code STL-} 前缀 + 8 位随机串。不编码时间与商户，避免把业务含义压进主键。 */
    private String nextId() {
        String suffix =
                UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase(Locale.ROOT);
        return "STL-" + suffix;
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field);
        }
        return value.trim();
    }
}
