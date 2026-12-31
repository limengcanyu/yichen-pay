#!/usr/bin/env python3
"""API 文档里其余限额与配置默认值必须与配置和代码常量一致（ADR 0225）。

`docs/api.md` 除 ADR 0222 守住的八组限流 / 请求体 / 区间 / 分页上限之外，还手写着一批运营数字：
人工结案备注 0–512 字与撤销原因 1–512 字、补账 / 红冲与退款回写的等锁上限 3000ms、运营总览人工
介入窗口默认 24 小时、账本一致性巡检默认 200 上限 1000、差异工单批量 ids 与备注各 1..200、
重跑差异对比每组明细最多 200 条、逾期收口宽限期默认 7 天。它们与 `application.yml` 默认值、
Java 常量、控制器 `@RequestParam(defaultValue)` 与 `requireRange` 上限是两份独立事实：改配置或改
代码常量不会让文档跟着变，调用方 / 运营按旧数字估算或分页时任何构建都不会失败。

判定九段：

  R1 结案备注上限：`，备注 0–N 字` == `ManualReviewService.NOTE_MAX`；
  R2 撤销原因上限：`撤销原因必填 1–N 字` == `ManualReviewService.NOTE_MAX`；
  R3 账本入口等锁上限：`` `yichen.console.ledger.lock-timeout-ms`，默认 Nms `` == 同名 yml 默认值；
  R4 退款回写等锁上限：`` `yichen.refund.lock-timeout-ms`，默认 Nms `` == 同名 yml 默认值；
  R5 人工介入窗口：`` `yichen.console.overview.manual-action-window-hours`（默认 N， ``
     == 同名 yml 默认值；
  R6 账本巡检分页：`（默认 N、上限 M，支付链与退款链各算）` == `ConsoleBillingController.ledgerIntegrity`
     的 `@RequestParam(defaultValue = ...)` 与 `QueryRanges.requireRange("limit", ..., 1, M)`；
  R7 批量工单区间：`ids 去重后 1..N，`remark` trim 后 1..M 字` == `ConsoleReconciliationController`
     `MAX_BATCH_TICKETS` 与 `ReconciliationService.REMARK_MAX_LENGTH`；
  R8 重跑对比明细上限：`明细每组最多 N 条` == `ReconciliationServiceImpl.RERUN_DETAIL_LIMIT`；
  R9 逾期宽限期默认：`` `yichen.billing.past-due.grace-days`（默认 N 天） `` == 同名 yml 默认值。

九个文案锚点各必须恰好命中 1 次（0 次＝措辞被改或句子被删、2 次＝复制了一份）；任一源配置 /
Java 常量 / 控制器方法解析不到或命中多处退出码 2，文档数字与来源不一致或锚点数量不对退出码 1。
自证下限（ADR 0165）：锚点 ≥ 9、数字断言 ≥ 11；全部一致但低于下限退出码 2。

只读脚本，不修改任何文件。第 68 个脚本 `check_api_doc_remaining_limits.py`，CI 在 docs job 里运行。
退出码：0 全部一致；1 存在不一致；2 解析退化。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent

API_DOC = ROOT / "docs/api.md"
APP_YML = ROOT / "yichen-pay-app/src/main/resources/application.yml"
MANUAL_REVIEW_SERVICE = (
    ROOT
    / "yichen-pay-app/src/main/java/io/github/rock/yichen/pay/app/console/ManualReviewService.java"
)
BILLING_CONTROLLER = (
    ROOT
    / "yichen-pay-app/src/main/java/io/github/rock/yichen/pay/app/console/ConsoleBillingController.java"
)
RECON_CONTROLLER = (
    ROOT
    / "yichen-pay-app/src/main/java/io/github/rock/yichen/pay/app/console/ConsoleReconciliationController.java"
)
RECON_SERVICE = (
    ROOT
    / "yichen-pay-app/src/main/java/io/github/rock/yichen/pay/app/reconciliation/ReconciliationService.java"
)
RECON_IMPL = (
    ROOT
    / "yichen-pay-app/src/main/java/io/github/rock/yichen/pay/app/reconciliation/ReconciliationServiceImpl.java"
)

MIN_ANCHORS = 9
MIN_NUMBERS = 11

NOTE_ANCHOR = re.compile(r"，备注\s*0–(\d+)\s*字")
REVOKE_ANCHOR = re.compile(r"撤销原因必填\s*1–(\d+)\s*字")
LEDGER_LOCK_ANCHOR = re.compile(
    r"`yichen\.console\.ledger\.lock-timeout-ms`，默认\s*(\d+)ms"
)
REFUND_LOCK_ANCHOR = re.compile(
    r"`yichen\.refund\.lock-timeout-ms`，默认\s*(\d+)ms"
)
OVERVIEW_WINDOW_ANCHOR = re.compile(
    r"`yichen\.console\.overview\.manual-action-window-hours`（默认\s*(\d+)，"
)
LEDGER_INTEGRITY_ANCHOR = re.compile(
    r"（默认\s*(\d+)、上限\s*(\d+)，支付链与退款链各算）"
)
BATCH_TICKETS_ANCHOR = re.compile(
    r"ids 去重后\s*1\.\.(\d+)，`remark` trim 后\s*1\.\.(\d+)\s*字"
)
RERUN_DETAIL_ANCHOR = re.compile(r"明细每组最多\s*(\d+)\s*条")
PAST_DUE_GRACE_ANCHOR = re.compile(
    r"`yichen\.billing\.past-due\.grace-days`（默认\s*(\d+)\s*天）"
)

YAML_NODE = re.compile(r"^(\s*)([A-Za-z0-9_-]+):(?:\s+(.*))?\s*$")
YAML_PLACEHOLDER = re.compile(r"^\$\{[^:}]+:([^}]*)\}$")
JAVA_INT_CONSTANT = re.compile(
    r"\b(?:static\s+final\s+)?int\s+([A-Z][A-Z0-9_]*)\s*=\s*(\d+)\s*;"
)
LIMIT_DEFAULT = re.compile(r'@RequestParam\(defaultValue\s*=\s*"(\d+)"\)\s*int\s+limit')
LIMIT_RANGE = re.compile(r'requireRange\("limit",\s*limit,\s*\d+,\s*(\d+)\)')


def read(path: Path) -> str:
    if not path.exists():
        print(f"[FAIL] 缺少文件：{path.relative_to(ROOT)}")
        raise SystemExit(2)
    return path.read_text(encoding="utf-8")


def yml_path_default(path: str) -> tuple[int | None, list[str]]:
    """按嵌套路径取 `${ENV:default}` 的整数默认值，避免同名叶子键（如 lock-timeout-ms）互相串台。"""
    stack: list[tuple[int, str]] = []
    found: list[str | None] = []
    for raw in read(APP_YML).splitlines():
        if not raw.strip() or raw.lstrip().startswith("#"):
            continue
        match = YAML_NODE.match(raw.rstrip())
        if not match:
            continue
        indent = len(match.group(1))
        key = match.group(2)
        value = (match.group(3) or "").strip()
        while stack and stack[-1][0] >= indent:
            stack.pop()
        if not value:
            stack.append((indent, key))
            continue
        full = ".".join([k for _, k in stack] + [key])
        if full != path:
            continue
        placeholder = YAML_PLACEHOLDER.match(value)
        found.append(placeholder.group(1).strip() if placeholder else None)
    if len(found) != 1 or found[0] is None or not found[0].isdigit():
        return None, [
            f"application.yml 的 {path} 默认值解析退化：命中 {len(found)} 处（应为 1 处且为整数）"
        ]
    return int(found[0]), []


def java_constant(path: Path, name: str) -> tuple[int | None, list[str]]:
    matches = [
        int(value)
        for constant, value in JAVA_INT_CONSTANT.findall(read(path))
        if constant == name
    ]
    if len(matches) != 1:
        return None, [
            f"{path.name} 的 {name} 常量解析退化：命中 {len(matches)} 处（应为 1 处）"
        ]
    return matches[0], []


def method_slice(path: Path, signature: str) -> tuple[str | None, list[str]]:
    text = read(path)
    index = text.find(signature)
    if index < 0:
        return None, [f"{path.name} 里找不到方法签名「{signature}」"]
    if text.find(signature, index + 1) >= 0:
        return None, [f"{path.name} 里方法签名「{signature}」出现多次"]
    end = text.find("\n    }", index)
    if end < 0:
        return None, [f"{path.name} 里方法「{signature}」找不到结束大括号"]
    return text[index:end], []


def doc_anchor(
    doc: str, pattern: re.Pattern[str], name: str
) -> tuple[list[str] | None, list[str]]:
    matches = pattern.findall(doc)
    if len(matches) != 1:
        return None, [f"{name} 文案锚点命中 {len(matches)} 次（应为 1 次）：{pattern.pattern}"]
    first = matches[0]
    return (list(first) if isinstance(first, tuple) else [first]), []


def main() -> int:
    doc = read(API_DOC)
    source_problems: list[str] = []

    note_max, p = java_constant(MANUAL_REVIEW_SERVICE, "NOTE_MAX")
    source_problems.extend(p)
    max_batch_tickets, p = java_constant(RECON_CONTROLLER, "MAX_BATCH_TICKETS")
    source_problems.extend(p)
    remark_max, p = java_constant(RECON_SERVICE, "REMARK_MAX_LENGTH")
    source_problems.extend(p)
    rerun_detail_limit, p = java_constant(RECON_IMPL, "RERUN_DETAIL_LIMIT")
    source_problems.extend(p)

    ledger_lock, p = yml_path_default("yichen.console.ledger.lock-timeout-ms")
    source_problems.extend(p)
    refund_lock, p = yml_path_default("yichen.refund.lock-timeout-ms")
    source_problems.extend(p)
    overview_window, p = yml_path_default("yichen.console.overview.manual-action-window-hours")
    source_problems.extend(p)
    past_due_grace, p = yml_path_default("yichen.billing.past-due.grace-days")
    source_problems.extend(p)

    ledger_body, p = method_slice(
        BILLING_CONTROLLER, "public ConsoleViews.LedgerIntegrityView ledgerIntegrity("
    )
    source_problems.extend(p)
    ledger_default = ledger_max = None
    if ledger_body is not None:
        d = LIMIT_DEFAULT.findall(ledger_body)
        m = LIMIT_RANGE.findall(ledger_body)
        if len(d) != 1 or len(m) != 1:
            source_problems.append(
                "ConsoleBillingController.ledgerIntegrity 的默认值 / 上限解析退化："
                f"defaultValue {len(d)} 处、requireRange {len(m)} 处（各应为 1 处）"
            )
        else:
            ledger_default, ledger_max = int(d[0]), int(m[0])

    if source_problems:
        print("[FAIL] API 文档其余限额来源解析退化：")
        for problem in source_problems:
            print(f"  - {problem}")
        return 2

    mismatches: list[str] = []
    anchor_count = 0
    number_count = 0

    def check_anchor(pattern: re.Pattern[str], name: str) -> list[str] | None:
        nonlocal anchor_count
        groups, problems = doc_anchor(doc, pattern, name)
        if problems:
            mismatches.extend(problems)
            return None
        anchor_count += 1
        return groups

    def check_numbers(name: str, values: list[int], expected: list[int], label: str) -> None:
        nonlocal number_count
        number_count += len(values)
        for value, expected_value in zip(values, expected):
            if value != expected_value:
                mismatches.append(
                    f"{name}：文档写 {value}，{label} 实际是 {expected_value}"
                )

    groups = check_anchor(NOTE_ANCHOR, "R1 结案备注上限")
    if groups is not None:
        check_numbers("R1 结案备注上限", [int(groups[0])], [note_max], "ManualReviewService.NOTE_MAX")

    groups = check_anchor(REVOKE_ANCHOR, "R2 撤销原因上限")
    if groups is not None:
        check_numbers("R2 撤销原因上限", [int(groups[0])], [note_max], "ManualReviewService.NOTE_MAX")

    groups = check_anchor(LEDGER_LOCK_ANCHOR, "R3 账本入口等锁上限")
    if groups is not None:
        check_numbers("R3 账本入口等锁上限", [int(groups[0])], [ledger_lock], "yml 默认值")

    groups = check_anchor(REFUND_LOCK_ANCHOR, "R4 退款回写等锁上限")
    if groups is not None:
        check_numbers("R4 退款回写等锁上限", [int(groups[0])], [refund_lock], "yml 默认值")

    groups = check_anchor(OVERVIEW_WINDOW_ANCHOR, "R5 人工介入窗口")
    if groups is not None:
        check_numbers("R5 人工介入窗口", [int(groups[0])], [overview_window], "yml 默认值")

    groups = check_anchor(LEDGER_INTEGRITY_ANCHOR, "R6 账本巡检分页")
    if groups is not None:
        check_numbers(
            "R6 账本巡检分页",
            [int(groups[0]), int(groups[1])],
            [ledger_default, ledger_max],
            "ConsoleBillingController 默认值 / 上限",
        )

    groups = check_anchor(BATCH_TICKETS_ANCHOR, "R7 批量工单区间")
    if groups is not None:
        check_numbers(
            "R7 批量工单区间",
            [int(groups[0]), int(groups[1])],
            [max_batch_tickets, remark_max],
            "MAX_BATCH_TICKETS / REMARK_MAX_LENGTH 常量",
        )

    groups = check_anchor(RERUN_DETAIL_ANCHOR, "R8 重跑对比明细上限")
    if groups is not None:
        check_numbers(
            "R8 重跑对比明细上限",
            [int(groups[0])],
            [rerun_detail_limit],
            "ReconciliationServiceImpl.RERUN_DETAIL_LIMIT",
        )

    groups = check_anchor(PAST_DUE_GRACE_ANCHOR, "R9 逾期宽限期默认")
    if groups is not None:
        check_numbers("R9 逾期宽限期默认", [int(groups[0])], [past_due_grace], "yml 默认值")

    if mismatches:
        print(f"[FAIL] API 文档其余限额/默认值与配置和代码有 {len(mismatches)} 处不一致：")
        for problem in mismatches:
            print(f"  - {problem}")
        return 1

    if anchor_count < MIN_ANCHORS or number_count < MIN_NUMBERS:
        print(
            "[FAIL] API 文档其余限额数字解析退化："
            f"锚点 {anchor_count} 个（下限 {MIN_ANCHORS}）、数字断言 {number_count} 处"
            f"（下限 {MIN_NUMBERS}）"
        )
        return 2

    print(
        "[OK] API 文档其余限额与默认值和配置、代码常量一致："
        f"{anchor_count} 组 / {number_count} 个数字（结案备注 0–{note_max}、撤销 1–{note_max}、"
        f"锁上限 {ledger_lock}/{refund_lock}ms、人工窗口 {overview_window}h、"
        f"账本巡检 {ledger_default}/{ledger_max}、批量工单 {max_batch_tickets}/{remark_max}、"
        f"重跑明细 {rerun_detail_limit}、逾期宽限 {past_due_grace} 天）"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
