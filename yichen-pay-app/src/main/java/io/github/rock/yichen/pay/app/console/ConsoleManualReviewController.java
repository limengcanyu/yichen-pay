package io.github.rock.yichen.pay.app.console;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 人工结案标记的撤销（ADR 0119）。
 *
 * <p>结案挂在单据上（{@code /payments/{id}/manual-review}、{@code /refunds/{id}/manual-review}），
 * 撤销只能挂在标记记录上——标记的主键才是撤销的对象。撤销后这张单重回未结案计数，告警随之恢复。</p>
 */
@RestController
@RequestMapping("/api/console")
public class ConsoleManualReviewController {

    private final ManualReviewService manualReviews;
    private final ConsoleAuditRecorder auditRecorder;

    public ConsoleManualReviewController(ManualReviewService manualReviews, ConsoleAuditRecorder auditRecorder) {
        this.manualReviews = manualReviews;
        this.auditRecorder = auditRecorder;
    }

    /** 撤销一条生效的人工结案标记；已撤销再撤销返回 409，越权与不存在统一 404。 */
    @PostMapping("/manual-reviews/{id}/revoke")
    public ConsoleViews.ManualReviewSummary revoke(
            @PathVariable String id,
            @RequestBody ConsoleViews.RevokeManualReviewRequest request,
            @AuthenticationPrincipal ConsoleUser user,
            Authentication authentication) {
        String scope = ConsoleSupport.tenantScope(user);
        ConsoleViews.ManualReviewSummary revoked =
                manualReviews.revoke(id, request.reason(), authentication.getName(), scope);
        auditRecorder.record(
                authentication,
                "MANUAL_REVIEW_REVOKE",
                revoked.targetType() + "_ORDER",
                revoked.targetId(),
                scope,
                "控制台撤销人工结案（标记 " + revoked.id() + "），原因=" + request.reason());
        return revoked;
    }
}
