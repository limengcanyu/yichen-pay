package io.github.rock.yichen.pay.app.console;

import io.github.rock.yichen.pay.app.support.QueryRanges;
import java.time.Instant;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 人工结案标记：台账读模型与撤销（ADR 0119 / 0120）。
 *
 * <p>结案挂在单据上（{@code /payments/{id}/manual-review}、{@code /refunds/{id}/manual-review}），
 * 撤销只能挂在标记记录上——标记的主键才是撤销的对象。撤销后这张单重回未结案计数，告警随之恢复。</p>
 *
 * <p>台账 {@code GET /manual-reviews} 按**结案记录**组织（不是按单据），把「人的判断」与「单据现状」
 * 并排摆出来；三处列表按单据看，这里按时间看，回答的是「谁在什么时候结了什么、结完到底收敛了没有」。</p>
 */
@RestController
@RequestMapping("/api/console")
public class ConsoleManualReviewController {

    private final ManualReviewService manualReviews;
    private final ManualLedgerEntryService ledgerEntries;
    private final ManualReviewRepository reviewLog;
    private final ConsoleAuditRecorder auditRecorder;

    public ConsoleManualReviewController(
            ManualReviewService manualReviews,
            ManualLedgerEntryService ledgerEntries,
            ManualReviewRepository reviewLog,
            ConsoleAuditRecorder auditRecorder) {
        this.manualReviews = manualReviews;
        this.ledgerEntries = ledgerEntries;
        this.reviewLog = reviewLog;
        this.auditRecorder = auditRecorder;
    }

    /** 撤销一条生效的人工结案标记；已撤销再撤销返回 409，越权与不存在统一 404。 */
    @PostMapping("/manual-reviews/{reviewId}/revoke")
    public ConsoleViews.ManualReviewSummary revoke(
            @PathVariable("reviewId") String reviewId,
            @RequestBody ConsoleViews.RevokeManualReviewRequest request,
            @AuthenticationPrincipal ConsoleUser user,
            Authentication authentication) {
        String scope = ConsoleSupport.tenantScope(user);
        ConsoleViews.ManualReviewSummary revoked =
                manualReviews.revoke(reviewId, request.reason(), authentication.getName(), scope);
        auditRecorder.record(
                authentication,
                AuditAction.MANUAL_REVIEW_REVOKE,
                revoked.targetType() + "_ORDER",
                revoked.targetId(),
                scope,
                "控制台撤销人工结案（标记 " + revoked.id() + "），原因=" + request.reason());
        return revoked;
    }

    /**
     * 给「线下已结」的结案补一张记账凭证（ADR 0123）。
     *
     * <p>金额、科目、方向全部照抄单据，请求体无参数——人能决定的只有「补不补」。仅平台管理员可调用
     * （补账动账本，比结案严一档），审计 `MANUAL_ENTRY_POST`。</p>
     */
    @PostMapping("/manual-reviews/{reviewId}/ledger-entry")
    public ConsoleViews.ManualLedgerEntryView postLedgerEntry(
            @PathVariable("reviewId") String reviewId, Authentication authentication) {
        ConsoleViews.ManualLedgerEntryView view = ledgerEntries.post(reviewId);
        auditRecorder.record(
                authentication,
                AuditAction.MANUAL_ENTRY_POST,
                "MANUAL_LEDGER_ENTRY",
                view.entryNo(),
                view.merchantId(),
                "控制台为线下已结的单补记账凭证："
                        + view.targetType()
                        + " "
                        + view.targetId()
                        + "，金额 "
                        + view.amountMinor()
                        + " "
                        + view.currency());
        return view;
    }

    /** 结案台账：按结案时间倒序分页，一行 = 一条记录 + 单据当前状态（ADR 0120）。 */
    @GetMapping("/manual-reviews")
    public ConsoleViews.PageResponse<ConsoleViews.ManualReviewLogRow> list(
            @RequestParam(required = false) String targetType,
            @RequestParam(required = false) String conclusion,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(required = false) String merchantId,
            // 只看「线下已了结但账上无凭证」（ADR 0122）；不传 = 不按账本筛
            @RequestParam(required = false) Boolean unbooked,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @AuthenticationPrincipal ConsoleUser user) {
        String scope = ConsoleSupport.tenantScope(user);
        // 商户用户只能看本商户；管理员默认全平台，可传 merchantId 收窄
        String effectiveMerchant = scope != null ? scope : merchantId;
        String reviewStatus = normalizeReviewStatus(status);
        // 区间以契约为准（ADR 0189）：越界 400，不再静默钳制到 1..200
        int safeSize = QueryRanges.requireRange("size", size, 1, 200);
        int safePage = ConsoleSupport.page(page);
        return reviewLog.list(
                new ManualReviewRepository.LogQuery(
                        blankToNull(targetType),
                        blankToNull(conclusion),
                        reviewStatus,
                        from,
                        to,
                        blankToNull(effectiveMerchant),
                        Boolean.TRUE.equals(unbooked)),
                safePage,
                safeSize);
    }

    /** 结案台账汇总：生效 / 已撤销 / 生效且仍悬置 / 生效且已收敛 / 生效已了结但账上无凭证（ADR 0122）。 */
    @GetMapping("/manual-reviews/summary")
    public ConsoleViews.ManualReviewLogOverview summary(
            @RequestParam(required = false) String merchantId, @AuthenticationPrincipal ConsoleUser user) {
        String scope = ConsoleSupport.tenantScope(user);
        return reviewLog.overview(blankToNull(scope != null ? scope : merchantId));
    }

    /** 台账的状态词只认 ACTIVE / REVOKED，其他值当「不筛」——避免前端拼错整页 400。 */
    private static String normalizeReviewStatus(String status) {
        String normalized = blankToNull(status);
        if (normalized == null) {
            return null;
        }
        String upper = normalized.toUpperCase(java.util.Locale.ROOT);
        return "ACTIVE".equals(upper) || "REVOKED".equals(upper) ? upper : null;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
