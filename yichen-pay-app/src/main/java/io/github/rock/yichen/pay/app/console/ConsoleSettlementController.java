package io.github.rock.yichen.pay.app.console;

import io.github.rock.yichen.pay.app.settlement.SettlementApplicationService;
import io.github.rock.yichen.pay.app.settlement.SettlementApplicationService.GenerateSettlementCommand;
import io.github.rock.yichen.pay.app.settlement.SettlementDiffGate;
import io.github.rock.yichen.pay.app.settlement.SettlementDiffPolicy;
import io.github.rock.yichen.pay.app.support.QueryRanges;
import io.github.rock.yichen.pay.core.settlement.SettlementBatch;
import java.util.List;
import java.util.NoSuchElementException;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 控制台结算批次（ADR 0092）。
 *
 * <p>列表与详情按 {@code tenantScope} 切片，商户只看自己的；确认是商户自助（不扣钱），
 * 生成、出账与作废是运营动作，只允许平台管理员。路径刻意不挂在 {@code /billing/**} 下，
 * 免得落进那组 {@code PLATFORM_ADMIN} 规则里再打补丁（ADR 0045/0062 的坑）。</p>
 */
@RestController
@RequestMapping("/api/console")
public class ConsoleSettlementController {

    private final SettlementApplicationService settlements;
    private final SettlementDiffGate diffGate;
    private final SettlementDiffPolicy diffPolicy;
    private final ConsoleQueryRepository queryRepository;
    private final ConsoleAdminRepository adminRepository;
    private final ConsoleAuditRecorder auditRecorder;

    public ConsoleSettlementController(
            SettlementApplicationService settlements,
            SettlementDiffGate diffGate,
            SettlementDiffPolicy diffPolicy,
            ConsoleQueryRepository queryRepository,
            ConsoleAdminRepository adminRepository,
            ConsoleAuditRecorder auditRecorder) {
        this.settlements = settlements;
        this.diffGate = diffGate;
        this.diffPolicy = diffPolicy;
        this.queryRepository = queryRepository;
        this.adminRepository = adminRepository;
        this.auditRecorder = auditRecorder;
    }

    /** 批次列表，创建时间倒序。商户用户忽略 {@code merchantId} 参数，只看本商户。 */
    @GetMapping("/settlements")
    public List<ConsoleViews.SettlementView> list(
            @AuthenticationPrincipal ConsoleUser user,
            @RequestParam(required = false) String merchantId,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String currency,
            @RequestParam(defaultValue = "50") int limit) {
        String scope = ConsoleSupport.tenantScope(user);
        String effectiveMerchant = scope != null ? scope : blankToNull(merchantId);
        return settlements
                .list(effectiveMerchant, status, currency, QueryRanges.requireRange("limit", limit, 1, 200))
                .stream()
                .map(this::toView)
                .toList();
    }

    /** 批次详情：批次头 + 逐凭证明细。 */
    @GetMapping("/settlements/{batchId}")
    public ConsoleViews.SettlementDetailView detail(
            @AuthenticationPrincipal ConsoleUser user, @PathVariable("batchId") String batchId) {
        return toDetail(settlements.detail(batchId, ConsoleSupport.tenantScope(user)));
    }

    /** 生成批次：按商户 + 币种 + 业务日半开区间从账本取可结算凭证。 */
    @PostMapping("/settlements")
    @ResponseStatus(HttpStatus.CREATED)
    public ConsoleViews.SettlementDetailView generate(
            @AuthenticationPrincipal ConsoleUser user,
            Authentication authentication,
            @RequestBody ConsoleViews.GenerateSettlementRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        if (!adminRepository.merchantExists(request.merchantId())) {
            throw new NoSuchElementException("商户不存在: " + request.merchantId());
        }
        SettlementBatch.Created created = settlements.generate(
                new GenerateSettlementCommand(
                        request.merchantId(), request.currency(), request.periodStart(), request.periodEnd()),
                ConsoleSupport.tenantScope(user));
        auditRecorder.record(
                authentication,
                AuditAction.SETTLEMENT_GENERATE,
                "SETTLEMENT",
                created.batch().id(),
                created.batch().merchantId(),
                "生成结算批次 " + created.batch().currency() + " " + created.batch().periodStart() + "~"
                        + created.batch().periodEnd() + "，凭证 " + created.batch().itemCount() + " 条，净额 "
                        + created.batch().netMinor());
        return toDetail(created);
    }

    /** 确认这批数：{@code DRAFT → CONFIRMED}。确认后该批次才允许进入出账（M62-2）。 */
    @PostMapping("/settlements/{batchId}/confirm")
    public ConsoleViews.SettlementView confirm(
            @AuthenticationPrincipal ConsoleUser user,
            Authentication authentication,
            @PathVariable("batchId") String batchId) {
        SettlementBatch batch = settlements.confirm(batchId, ConsoleSupport.tenantScope(user));
        auditRecorder.record(
                authentication,
                AuditAction.SETTLEMENT_CONFIRM,
                "SETTLEMENT",
                batch.id(),
                batch.merchantId(),
                "确认结算批次，净额 " + batch.netMinor() + " " + batch.currency());
        return toView(batch);
    }

    /**
     * 出账：{@code CONFIRMED → SETTLED}，写 {@code JE-SETTLE-<批次号>} 凭证。只允许平台管理员。
     *
     * <p>钱由运营线下划给对方，本端点只登记资金流出；请求体为空——金额取批次净额，
     * 不允许运营在这里改数（要改就作废重生成）。</p>
     */
    @PostMapping("/settlements/{batchId}/settle")
    public ConsoleViews.SettlementView settle(
            @AuthenticationPrincipal ConsoleUser user,
            Authentication authentication,
            @PathVariable("batchId") String batchId) {
        SettlementBatch batch = settlements.settle(batchId, ConsoleSupport.tenantScope(user));
        auditRecorder.record(
                authentication,
                AuditAction.SETTLEMENT_SETTLE,
                "SETTLEMENT",
                batch.id(),
                batch.merchantId(),
                "结算出账，净额 " + batch.netMinor() + " " + batch.currency() + "，凭证 "
                        + (batch.journalEntryNo() == null ? "无（净额为零）" : batch.journalEntryNo()));
        return toView(batch);
    }

    /**
     * 冲红：{@code SETTLED → REVERSED}，写 {@code JE-UNSETTLE-<批次号>} 反向凭证并释放区间。只允许平台管理员。
     *
     * <p>出账之后唯一的纠错路径（ADR 0095）：金额固定取批次净额，请求体只带原因——冲掉多少必须等于当初付了多少。
     * 冲红后同区间可以重新生成一批正确的批次。</p>
     */
    @PostMapping("/settlements/{batchId}/reverse")
    public ConsoleViews.SettlementView reverse(
            @AuthenticationPrincipal ConsoleUser user,
            Authentication authentication,
            @PathVariable("batchId") String batchId,
            @RequestBody(required = false) ConsoleViews.ReverseSettlementRequest request) {
        SettlementBatch batch = settlements.reverse(
                batchId, request == null ? null : request.reason(), ConsoleSupport.tenantScope(user));
        auditRecorder.record(
                authentication,
                AuditAction.SETTLEMENT_REVERSE,
                "SETTLEMENT",
                batch.id(),
                batch.merchantId(),
                "冲红结算批次，净额 " + batch.netMinor() + " " + batch.currency() + "，反向凭证 "
                        + (batch.reversalEntryNo() == null ? "无（净额为零）" : batch.reversalEntryNo())
                        + "，原因=" + batch.reversalReason());
        return toView(batch);
    }

    /** 作废并释放占用的凭证。原因必填：作废不删明细，没有原因事后无法解释。 */
    @PostMapping("/settlements/{batchId}/void")
    public ConsoleViews.SettlementView voidBatch(
            @AuthenticationPrincipal ConsoleUser user,
            Authentication authentication,
            @PathVariable("batchId") String batchId,
            @RequestBody ConsoleViews.VoidSettlementRequest request) {
        SettlementBatch batch = settlements.voidBatch(
                batchId, request == null ? null : request.reason(), ConsoleSupport.tenantScope(user));
        auditRecorder.record(
                authentication,
                AuditAction.SETTLEMENT_VOID,
                "SETTLEMENT",
                batch.id(),
                batch.merchantId(),
                "作废结算批次，原因=" + batch.voidReason());
        return toView(batch);
    }

    private ConsoleViews.SettlementDetailView toDetail(SettlementBatch.Created created) {
        SettlementBatch batch = created.batch();
        // 详情里就给出闸门状态：不让运营按了「出账」才看到 409（ADR 0097）
        SettlementDiffGate.OpenDiffs diffs =
                diffGate.openDiffs(batch.merchantId(), batch.currency(), batch.periodStart(), batch.periodEnd());
        return new ConsoleViews.SettlementDetailView(
                toView(batch),
                created.items().stream()
                        .map(item -> new ConsoleViews.SettlementItemRow(
                                item.entryNo(),
                                item.kind().name(),
                                item.amountMinor(),
                                item.currency(),
                                item.occurredAt()))
                        .toList(),
                new ConsoleViews.SettlementBlockerView(
                        diffs.total(), List.copyOf(diffs.byType().keySet()), diffPolicy.enforced()));
    }

    private ConsoleViews.SettlementView toView(SettlementBatch batch) {
        return new ConsoleViews.SettlementView(
                batch.id(),
                batch.merchantId(),
                queryRepository.merchantName(batch.merchantId()).orElse(null),
                batch.currency(),
                batch.periodStart(),
                batch.periodEnd(),
                batch.paidMinor(),
                batch.refundedMinor(),
                batch.netMinor(),
                batch.itemCount(),
                batch.status().name(),
                batch.voidReason(),
                batch.settledAt(),
                batch.journalEntryNo(),
                batch.reversedAt(),
                batch.reversalEntryNo(),
                batch.reversalReason(),
                batch.createdAt(),
                batch.updatedAt());
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
