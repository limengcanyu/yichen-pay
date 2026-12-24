package io.github.rock.yichen.pay.app.console;

import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 账本凭证动作（ADR 0124）：目前只有红冲。
 *
 * <p>单独一个控制器而不是塞进人工结案台账：红冲的对象是**凭证**，不是结案记录——凭证号进来、
 * 冲销凭证号出去，与 `/manual-reviews/**` 的语义边界清楚分开。仅平台管理员（红冲动账本）。</p>
 */
@RestController
@RequestMapping("/api/console/ledger")
public class ConsoleLedgerController {

    private final LedgerReversalService reversals;
    private final ConsoleAuditRecorder auditRecorder;

    public ConsoleLedgerController(LedgerReversalService reversals, ConsoleAuditRecorder auditRecorder) {
        this.reversals = reversals;
        this.auditRecorder = auditRecorder;
    }

    /**
     * 红冲一张人工补账凭证。
     *
     * <p>请求体只有原因（必填 1–200 字），金额、科目、方向全部照抄原凭证后反转——人能决定的只有
     * 「撤不撤」和「为什么撤」。原凭证不删不改，审计 `MANUAL_ENTRY_REVERSE`。</p>
     */
    @PostMapping("/entries/{entryNo}/reverse")
    public ConsoleViews.LedgerReversalView reverse(
            @PathVariable String entryNo,
            @RequestBody ConsoleViews.ReverseLedgerEntryRequest request,
            Authentication authentication) {
        ConsoleViews.LedgerReversalView view = reversals.reverse(entryNo, request.reason());
        auditRecorder.record(
                authentication,
                "MANUAL_ENTRY_REVERSE",
                "MANUAL_LEDGER_ENTRY",
                view.entryNo(),
                "",
                "控制台红冲人工补账凭证 " + view.reversedEntryNo() + "，金额 " + view.amountMinor() + " " + view.currency() + "，原因="
                        + request.reason());
        return view;
    }
}
