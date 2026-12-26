package io.github.rock.yichen.pay.app.console;

import java.util.Arrays;
import java.util.List;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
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
    private final ConsoleQueryRepository queries;
    private final ConsoleAuditRecorder auditRecorder;

    public ConsoleLedgerController(
            LedgerReversalService reversals, ConsoleQueryRepository queries, ConsoleAuditRecorder auditRecorder) {
        this.reversals = reversals;
        this.queries = queries;
        this.auditRecorder = auditRecorder;
    }

    /**
     * 批量取凭证明细，供巡检行展开下钻（ADR 0131）。
     *
     * <p>用批量而不是 {@code /entries/{entryNo}}：巡检一行通常涉及 2–3 张凭证，单张端点会打成
     * 一串串行往返。只读、不写审计，与 {@code ledger-integrity} 同档只给平台管理员。</p>
     */
    @GetMapping("/entries")
    public ConsoleViews.LedgerEntryLookupView entries(@RequestParam String entryNos) {
        List<String> nos = Arrays.stream(entryNos.split(","))
                .map(String::trim)
                .filter(no -> !no.isEmpty())
                .distinct()
                .toList();
        if (nos.isEmpty()) {
            throw new IllegalArgumentException("entryNos 不能为空");
        }
        if (nos.size() > ConsoleQueryRepository.MAX_ENTRY_LOOKUP) {
            throw new IllegalArgumentException("一次最多查 " + ConsoleQueryRepository.MAX_ENTRY_LOOKUP + " 张凭证");
        }
        return queries.findLedgerEntries(nos);
    }

    /**
     * 红冲一张人工补账凭证。
     *
     * <p>请求体只有原因（必填 1–200 字），金额、科目、方向全部照抄原凭证后反转——人能决定的只有
     * 「撤不撤」和「为什么撤」。原凭证不删不改，审计 `MANUAL_ENTRY_REVERSE`。</p>
     */
    @PostMapping("/entries/{entryNo}/reverse")
    public ConsoleViews.LedgerReversalView reverse(
            @PathVariable("entryNo") String entryNo,
            @RequestBody ConsoleViews.ReverseLedgerEntryRequest request,
            Authentication authentication) {
        ConsoleViews.LedgerReversalView view = reversals.reverse(entryNo, request.reason());
        auditRecorder.record(
                authentication,
                AuditAction.MANUAL_ENTRY_REVERSE,
                "MANUAL_LEDGER_ENTRY",
                view.entryNo(),
                "",
                "控制台红冲人工补账凭证 " + view.reversedEntryNo() + "，金额 " + view.amountMinor() + " " + view.currency() + "，原因="
                        + request.reason());
        return view;
    }
}
