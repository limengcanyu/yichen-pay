#!/usr/bin/env python3
"""控制台按钮的可见状态集合必须等于该迁移的源集合（ADR 0207）。

状态域在这个仓库里有四处呈现：建表 CHECK（ADR 0174/0175）、后端 `ALLOWED` 白名单（ADR 0164）、
契约 enum（ADR 0168）、控制台状态标签（ADR 0155）。前四处都有人守，**第五处没人守**：控制台
把「这个状态能不能做这个动作」写进了按钮的 `v-if`。

两处本该一致，漂了都不会红：

- 前端多给一个状态：运营点了按钮，后端白名单拒绝，返回 400。用户看到报错，运维以为是数据坏了；
- 前端少给一个状态：该状态的行上没有按钮。**没有任何错误**——按钮本来就不在，点不到也不需要点，
  运营会以为「这个状态就是不能做这件事」。`InvoiceStatus.DRAFT` 的作废按钮漏写 `DRAFT` 时
  就是这样：草稿账单永远作废不掉，构建全绿、单测全绿、e2e 也绿（e2e 只点 OPEN 那一行）。

判定分五段：

  R1 正向：`HANDLERS` 声明的每个状态推进按钮，其可见状态集合必须是该迁移源集合的**子集**
     （多一个就是「点了 400」）；
  R1b 完备：同一 `(枚举, 目标)` 的全部按钮，可见集合的**并集必须等于**源集合
     （少一个就是「这个状态点不到」）；
  R2 字面量值域：`.vue` 里每个 `.status === 'X'` / `!== 'X'` 的 `X` 必须落在已登记状态域里
     （拼错一个字母，`v-if` 恒假，按钮永不出现，类型检查与构建都不报）；
  R3 显式登记：可见条件里出现 `.status` 的按钮，必须要么在 `HANDLERS`（状态推进）、要么在
     `NOT_TRANSITIONS`（不动状态，逐条写理由）。新按钮不许静默绕过（ADR 0165）；
  R4 反证：`HANDLERS` / `NOT_TRANSITIONS` 的每条都必须真的命中一个按钮，`MANUAL` 的每条都必须
     被 `HANDLERS` 覆盖——登记表本身失效要报红，不能变成躲检查的后门。

退出码：0 一致；1 存在缺口；2 解析不到预期结构（守卫）。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
VIEWS = ROOT / "yichen-pay-console/src/views"

sys.path.insert(0, str(ROOT / "scripts"))
import check_state_machine_doc as state_machine  # noqa: E402  后端 ALLOWED 白名单的单一来源（ADR 0164）
import check_status_labels as status_labels  # noqa: E402  状态域的单一来源（ADR 0176）

# 「哪些迁移归运营管」的显式声明：枚举 → 目标状态 → 源集合 → 依据。
# 只列有控制台入口的迁移；自动迁移（回调、定时任务、创建即出账）不在这里。
MANUAL = {
    ("PaymentStatus", "CLOSED"): ({"CREATED", "PAYING"}, "关单（ADR 0083）：未支付的两态都能关"),
    ("SubscriptionStatus", "ACTIVE"): ({"TRIALING", "PAUSED"}, "结束试用 / 暂停后恢复（ADR 0057）"),
    ("SubscriptionStatus", "PAUSED"): ({"ACTIVE"}, "暂停（ADR 0057）"),
    ("SubscriptionStatus", "CANCELED"): ({"TRIALING", "ACTIVE", "PAST_DUE", "PAUSED"}, "取消（只在 CANCELED 之外给按钮）"),
    ("InvoiceStatus", "VOID"): ({"DRAFT", "OPEN"}, "账单作废（ADR 0042）"),
    ("SettlementStatus", "CONFIRMED"): ({"DRAFT"}, "运营确认这批数（ADR 0092）"),
    ("SettlementStatus", "SETTLED"): ({"CONFIRMED"}, "出账并记账（ADR 0093）"),
    ("SettlementStatus", "REVERSED"): ({"SETTLED"}, "冲红（ADR 0095）"),
    ("SettlementStatus", "VOID"): ({"DRAFT", "CONFIRMED"}, "出账前作废（ADR 0092）"),
    ("PlanStatus", "ARCHIVED"): ({"ACTIVE"}, "套餐归档（ADR 0044）"),
    ("PlanPriceStatus", "RETIRED"): ({"ACTIVE"}, "改价把旧价目退役（ADR 0045）"),
    ("ReconTicketStatus", "RESOLVED"): ({"OPEN"}, "工单核销（ADR 0073）"),
    ("OutboxStatus", "PENDING"): ({"DEAD"}, "死信重试（ADR 0019）"),
}

# 按钮 → 它推进的迁移。键是 (文件名, @click 处理函数)。没登记而可见条件里有状态字面量的按钮，
# R3 会报出来。
HANDLERS = {
    ("PaymentListView.vue", "confirmClose"): ("PaymentStatus", "CLOSED"),
    ("SubscriptionListView.vue", "activateRow"): ("SubscriptionStatus", "ACTIVE"),
    ("SubscriptionListView.vue", "resumeRow"): ("SubscriptionStatus", "ACTIVE"),
    ("SubscriptionListView.vue", "pauseRow"): ("SubscriptionStatus", "PAUSED"),
    ("SubscriptionListView.vue", "cancelRow"): ("SubscriptionStatus", "CANCELED"),
    ("InvoiceListView.vue", "voidRow"): ("InvoiceStatus", "VOID"),
    ("SettlementListView.vue", "confirmRow"): ("SettlementStatus", "CONFIRMED"),
    ("SettlementListView.vue", "settleRow"): ("SettlementStatus", "SETTLED"),
    ("SettlementListView.vue", "reverseRow"): ("SettlementStatus", "REVERSED"),
    ("SettlementListView.vue", "voidRow"): ("SettlementStatus", "VOID"),
    ("PlanListView.vue", "archiveRow"): ("PlanStatus", "ARCHIVED"),
    ("PlanListView.vue", "openReprice"): ("PlanPriceStatus", "RETIRED"),
    ("ReconciliationDetailView.vue", "resolveTicketRow"): ("ReconTicketStatus", "RESOLVED"),
    ("WebhookDeliveryView.vue", "retryRow"): ("OutboxStatus", "PENDING"),
}

# 可见条件里带 `.status` 但**不动状态**的按钮：逐条写明为什么，而写「理由」的字段必须是非空字符串。
# 这类按钮只过 R2（字面量值域），不参与 R1/R1b。
NOT_TRANSITIONS = {
    ("PaymentListView.vue", "confirmRecover"): "只读回查渠道（ADR 0113），不改本地状态",
    ("ChargeAttemptView.vue", "recoverRow"): "扣款未知单的只读回查（ADR 0036）",
    ("ChargeAttemptView.vue", "retryRow"): "手动重扣不推进单据状态，只新增一次尝试（ADR 0034）",
    ("ChargeAttemptView.vue", "resumeRow"): "恢复订阅跳到订阅页，本页不动状态（ADR 0057）",
    ("ChargeAttemptView.vue", "openRebind"): "换卡是支付方式的动作，不在本页推进扣款状态",
    ("RefundListView.vue", "replayRow"): "退款卡单重放是重试同一笔，状态仍是 PROCESSING（ADR 0003）",
    ("SubscriptionListView.vue", "issueRow"): "手动出账建账单，订阅状态不变（ADR 0031）",
    ("SettlementListView.vue", "repairScanRow"): "漂移体检补发重出对账单，结算批次状态不变（ADR 0087）",
    ("ManualReviewLogView.vue", "postEntry"): "补账凭证走账本，不动业务单据状态（ADR 0125）",
    ("ManualReviewLogView.vue", "reverseEntry"): "补账凭证红冲走账本（ADR 0126）",
    ("MyApiKeysView.vue", "revoke"): "密钥状态域没有进 status_labels 注册表，本期只校验字面量值域",
    ("MyApiKeysView.vue", "rotate"): "轮换旧密钥置 REVOKED，同上：密钥域未登记",
    ("MerchantListView.vue", "revoke"): "吊销商户密钥，同 MyApiKeysView",
    ("MerchantListView.vue", "rotate"): "轮换商户密钥，同 MyApiKeysView",
}

# 解析下限：真实值 14 个按钮、13 条人工迁移、约 45 处状态字面量。低于下限先怀疑解析器。
MIN_BUTTONS = 12
MIN_MANUAL = 12
MIN_LITERALS = 30

BUTTON_START = re.compile(r"<el-button\b")
TEMPLATE_OPEN = re.compile(r"<template\b([^>]*)>")
TEMPLATE_CLOSE = re.compile(r"</template>")
ATTR_V_IF = re.compile(r'v-(?:if|else-if)="([^"]*)"')
ATTR_CLICK = re.compile(r'@click="([^"]*)"')
STATUS_EQ = re.compile(r"\.status\s*===\s*'([A-Z_]+)'")
STATUS_NE = re.compile(r"\.status\s*!==\s*'([A-Z_]+)'")
CAN_FN = re.compile(r"\b(can[A-Za-z]+)\s*\(")
FUNCTION = re.compile(r"function\s+(can[A-Za-z]+)\s*\(")
ANY_STATUS_LITERAL = re.compile(r"\.status\s*(?:===|!==)\s*'([A-Z_]+)'")


def read(path: Path) -> str:
    return path.read_text(encoding="utf-8")


def function_body(text: str, name: str) -> str | None:
    """取 `function name(...) { ... }` 的函数体（花括号配平）。"""
    decl = FUNCTION.search(text, 0)
    while decl is not None:
        if decl.group(1) == name:
            start = text.find("{", decl.end())
            if start < 0:
                return None
            depth = 0
            for index in range(start, len(text)):
                if text[index] == "{":
                    depth += 1
                elif text[index] == "}":
                    depth -= 1
                    if depth == 0:
                        return text[start:index + 1]
            return None
        decl = FUNCTION.search(text, decl.end())
    return None


def open_template_conditions(lines: list[str]) -> list[list[str]]:
    """逐行的 template 栈：第 i 行时，外层 template 的可见条件列表（栈顶在末尾）。"""
    per_line: list[list[str]] = []
    stack: list[str] = []
    for line in lines:
        if TEMPLATE_CLOSE.search(line):
            if stack:
                stack.pop()
        per_line.append(list(stack))
        opened = TEMPLATE_OPEN.search(line)
        if opened and not TEMPLATE_CLOSE.search(line):
            match = ATTR_V_IF.search(opened.group(1))
            # 只压入带 v-if 的 template；`<template #default>` 是插槽，不参与可见性
            if match:
                stack.append(match.group(1))
    return per_line


def buttons(path: Path) -> list[dict[str, object]]:
    """文件里的按钮：click / 可见条件 / 行号。"""
    text = read(path)
    lines = text.split("\n")
    stacks = open_template_conditions(lines)
    found: list[dict[str, object]] = []
    for match in BUTTON_START.finditer(text):
        line_no = text.count("\n", 0, match.start())
        end = text.find(">", match.end())
        if end < 0:
            continue
        attrs = text[match.end():end]
        click = ATTR_CLICK.search(attrs)
        conditions: list[str] = list(stacks[line_no] if line_no < len(stacks) else [])
        own = ATTR_V_IF.search(attrs)
        if own:
            conditions.append(own.group(1))
        found.append({
            "file": path.name,
            "line": line_no + 1,
            "click": click.group(1) if click else None,
            "conditions": conditions,
        })
    return found


def handler_key(click: str | None) -> str | None:
    """从 `fooRow(row)` / `canClose(row)` 里取处理函数名。"""
    if not click:
        return None
    name = click.split("(")[0].strip()
    return name if name else None


def visible_states(path: Path, button: dict[str, object], domain_all: set[str]) -> tuple[set[str], set[str]]:
    """按钮的可见状态集合 = 条件里的等值集合 ∪ (域全量 - 不等值集合)。返回 (集合, 原始字面量)。"""
    text = read(path)
    included: set[str] = set()
    excluded: set[str] = set()
    literals: set[str] = set()
    for condition in button["conditions"]:
        expanded = [condition]
        for fn in CAN_FN.findall(condition):
            body = function_body(text, fn)
            if body is not None:
                expanded.append(body)
        for piece in expanded:
            for value in STATUS_EQ.findall(piece):
                included.add(value)
                literals.add(value)
            for value in STATUS_NE.findall(piece):
                excluded.add(value)
                literals.add(value)
    if excluded:
        return (domain_all - excluded) | included, literals
    return included, literals


def main() -> int:
    backend = state_machine.backend_allowed()
    domains, _coverage, domain_errors = status_labels.load_domains()
    if domain_errors:
        print(f"[FAIL] 状态域自身有 {len(domain_errors)} 处问题，先跑 check_status_labels.py")
        for error in domain_errors[:5]:
            print(f"  - {error}")
        return 2
    domain_all: dict[str, set[str]] = {name: set(values) for name, values in domains.items()}
    all_values = set().union(*domain_all.values()) if domain_all else set()

    failures: list[str] = []
    parsed: list[dict[str, object]] = []
    for path in sorted(VIEWS.glob("*.vue")):
        for button in buttons(path):
            parsed.append({**button, "path": path})
    if len(parsed) < MIN_BUTTONS + 10:
        print(f"[FAIL] 只解析到 {len(parsed)} 个按钮，低于下限——先确认解析是否咬得住")
        return 2

    # R2：`.vue` 里每一处状态字面量都必须落在已登记状态域里
    literal_total = 0
    for path in sorted(VIEWS.glob("*.vue")):
        for value in ANY_STATUS_LITERAL.findall(read(path)):
            literal_total += 1
            if value not in all_values:
                failures.append(f"状态字面量不在任何已登记状态域里：{path.name} 的 '{value}'（拼错了？v-if 恒假）")
    if literal_total < MIN_LITERALS:
        print(f"[FAIL] 只解析到 {literal_total} 处状态字面量，低于下限 {MIN_LITERALS}——先确认解析是否咬得住")
        return 2

    # 按钮索引：按 (文件, 处理函数) 分组，供 R1/R1b/R3/R4 使用
    indexed: dict[tuple[str, str], list[dict[str, object]]] = {}
    for button in parsed:
        key = handler_key(button["click"])
        if key is None:
            continue
        indexed.setdefault((str(button["file"]), key), []).append(button)

    # R3：可见条件里带 `.status` 的按钮必须显式登记
    for button in parsed:
        conditions = " ".join(str(c) for c in button["conditions"])
        if ".status" not in conditions and "status" not in conditions:
            continue
        key = handler_key(button["click"])
        ident = (str(button["file"]), key or "(无 click)")
        if ident in HANDLERS or (key is not None and ident in NOT_TRANSITIONS):
            continue
        failures.append(
            f"按钮的可见条件里出现了状态判断但没登记：{button['file']}:{button['line']} "
            f"click={key or '-'} 条件={conditions}"
        )

    # R1 / R1b：按 (枚举, 目标) 汇总可见集合
    covered: dict[tuple[str, str], set[str]] = {}
    for ident, target in sorted(HANDLERS.items()):
        keys = indexed.get(ident)
        if not keys:
            failures.append(f"HANDLERS 里的 {ident[0]}::{ident[1]} 没有在页面里找到对应按钮")
            continue
        enum, destination = target
        if enum not in backend and enum not in domain_all:
            failures.append(f"HANDLERS 里的 {ident[0]}::{ident[1]} 指向不存在的状态域 {enum}")
            continue
        source_set, reason = MANUAL.get(target, (None, None))
        if source_set is None:
            failures.append(f"HANDLERS 里的 {ident[0]}::{ident[1]} 指向的迁移 {enum}→{destination} 不在 MANUAL 声明里")
            continue
        for button in keys:
            visible, literals = visible_states(Path(button["path"]), button, domain_all.get(enum, set()))
            if not literals:
                failures.append(
                    f"{ident[0]}::{ident[1]} 的可见条件里解析不到任何状态字面量——按钮要么永远显示、要么永远不显示"
                )
                continue
            extra = sorted(visible - source_set)
            if extra:
                failures.append(
                    f"{ident[0]}::{ident[1]} 多给状态 {'、'.join(extra)}：后端 {enum}→{destination} "
                    f"只接受 {'、'.join(sorted(source_set))}，多出来的状态点了会 400"
                )
            covered.setdefault(target, set()).update(visible)

    for target, (source_set, reason) in sorted(MANUAL.items()):
        enum, destination = target
        actual = covered.get(target)
        if not actual:
            failures.append(
                f"迁移 {enum}→{destination}（{reason}）声明归运营管，但没有任何已登记按钮覆盖它"
            )
            continue
        missing = sorted(source_set - actual)
        if missing:
            failures.append(
                f"迁移 {enum}→{destination} 的源状态 {'、'.join(missing)} 没有按钮能到达："
                f"该状态的行没有可见入口，能力静默缺失（{reason}）"
            )

    # R4：NOT_TRANSITIONS 的每条都必须命中，且理由非空
    for ident, reason in sorted(NOT_TRANSITIONS.items()):
        if ident not in indexed:
            failures.append(f"NOT_TRANSITIONS 里的 {ident[0]}::{ident[1]} 没有在页面里找到对应按钮——登记失效")
        if not reason.strip():
            failures.append(f"NOT_TRANSITIONS 里的 {ident[0]}::{ident[1]} 理由为空")

    # R4b：MANUAL 的每条都必须真的在 backend ALLOWED 里（防止声明一条不存在的迁移）
    for (enum, destination), (_source, reason) in sorted(MANUAL.items()):
        transitions = backend.get(enum)
        if transitions is None:
            if enum not in domain_all:
                failures.append(f"MANUAL 里的 {enum}→{destination} 指向既无 ALLOWED、也无状态域的枚举")
            continue
        if not any(destination in targets for targets in transitions.values()):
            failures.append(f"MANUAL 里的 {enum}→{destination} 在后端 ALLOWED 白名单里不存在")

    if len(HANDLERS) < MIN_BUTTONS or len(MANUAL) < MIN_MANUAL:
        failures.append(
            f"登记表比下限还小：HANDLERS {len(HANDLERS)} / MANUAL {len(MANUAL)}，守卫正在漏管"
        )

    if failures:
        print(f"[FAIL] {len(failures)} 处缺口：")
        for failure in failures:
            print(f"  - {failure}")
        return 1

    print(
        f"[OK] 控制台 {len(parsed)} 个按钮里，{len(HANDLERS)} 个状态推进按钮覆盖 {len(MANUAL)} 条人工迁移，"
        f"可见状态集合与后端白名单逐一相等；{len(NOT_TRANSITIONS)} 个不动状态的按钮已显式登记；"
        f"{literal_total} 处状态字面量全部落在 {len(domain_all)} 个已登记状态域内"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
