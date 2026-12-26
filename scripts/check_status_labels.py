#!/usr/bin/env python3
"""校验后端状态取值与前端状态标签双向一致（ADR 0155）。

为什么需要这个检查：后端状态是枚举或字符串常量，前端展示靠一张标签表。新增一个状态、
前端忘了加键，界面直接把 `PAST_DUE` 这样的原始值印在页面上——类型检查过、构建绿、
单元测试绿，只有用户看得见。反过来，前端手写一个后端并不存在的键（拼错），标签永远
匹配不上，同样静默。

检查分四条：

1. 前端 → 后端：页面上每个大写蛇形标签键，必须能在某个状态域里找到；
2. 后端 → 前端：标记为 `required` 的状态域，每个取值都必须在前端某处有标签；
3. 局部映射完整性：页面里自己写的状态映射对象（`X: '文案'`），不允许只覆盖某个
   required 域的一部分——真子集就是漏了状态；
4. 颜色映射：`STATUS_CLASSES` 的键必须是 `STATUS_LABELS` 的子集，否则颜色永远不会生效。

退出码：0 全部通过；1 有缺口；2 脚本自身解析不出预期结构（守卫）。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

REPO = Path(__file__).resolve().parents[1]

CORE = "yichen-pay-core/src/main/java/io/github/rock/yichen/pay/core"
APP = "yichen-pay-app/src/main/java/io/github/rock/yichen/pay/app"
CONSOLE = "yichen-pay-console/src"

# 状态域注册表：name / 来源 / 提取规则 / 是否要求前端标注
# - enum：Java 枚举常量
# - literals：文件（或目录下所有 .java）里的大写蛇形字符串字面量
# coverage 缺省为 required：该域每个取值都得在控制台里有中文标签；advisory 表示来源
# 是混合文件、字面量里会混进邻域取值，只参与「前端键必须存在」的正向校验。
# exclude 只在 literals 域使用，逐条写明理由，且必须真的命中原始字面量，否则报失效。
DOMAINS = [
    # 枚举域：常量就是取值本身
    {"name": "PaymentStatus", "source": f"{CORE}/payment/PaymentStatus.java", "rule": "enum"},
    {"name": "RefundStatus", "source": f"{CORE}/payment/RefundStatus.java", "rule": "enum"},
    {"name": "InvoiceStatus", "source": f"{CORE}/billing/InvoiceStatus.java", "rule": "enum"},
    {"name": "InvoiceKind", "source": f"{CORE}/billing/InvoiceKind.java", "rule": "enum"},
    {"name": "SubscriptionStatus", "source": f"{CORE}/billing/SubscriptionStatus.java", "rule": "enum"},
    {"name": "PlanStatus", "source": f"{CORE}/billing/PlanStatus.java", "rule": "enum"},
    {"name": "PlanPriceStatus", "source": f"{CORE}/billing/PlanPriceStatus.java", "rule": "enum"},
    {"name": "PaymentMethodStatus", "source": f"{CORE}/billing/PaymentMethodStatus.java", "rule": "enum"},
    {"name": "SettlementStatus", "source": f"{CORE}/settlement/SettlementStatus.java", "rule": "enum"},
    # 字符串常量域：状态没有建成枚举，只能从字面量溯源
    {"name": "OutboxStatus", "source": f"{APP}/metrics/PayMetrics.java", "rule": "literals"},
    # ADR 0170：工单状态已收敛成 core 枚举，BacklogMetrics 的状态列表改为枚举派生，不再有字面量可溯源
    {"name": "TicketStatus", "source": f"{CORE}/reconciliation/ReconTicketStatus.java", "rule": "enum"},
    {
        "name": "MerchantStatus",
        "source": f"{APP}/console/ConsoleMerchantController.java",
        "rule": "literals",
        "coverage": "required",
        # 同一个控制器里还写着审计的 targetType，它们不是商户状态；
        # 豁免值必须真的出现在源文件里，否则算豁免失效（见 load_domains）。
        # ADR 0171：审计动作名已搬进 AuditAction 枚举，这里只剩资源类型三条
        # （动作名一搬走，那 5 条豁免立即失效——literals 域的溯源点要跟口径同批搬）。
        "exclude": [
            "API_KEY",
            "MERCHANT",
            "MERCHANT_USER",
        ],
    },
    {"name": "ManualReviewConclusion", "source": f"{APP}/ManualReviewConclusions.java", "rule": "literals"},
    # 混合来源域：字面量里会混进邻域取值，只参与「前端键必须存在」的正向校验
    {"name": "AgingBucket", "source": f"{APP}/console/ConsoleQueryRepository.java", "rule": "literals", "coverage": "advisory"},
    {
        "name": "MonthStatementStatus",
        "source": f"{APP}/settlement/SettlementMonthStatementServiceImpl.java",
        "rule": "literals",
        "coverage": "advisory",
    },
    # ADR 0169：差异类型已收敛成 core 枚举，不再从 ReconciliationServiceImpl 的字面量溯源
    {"name": "DiffType", "source": f"{CORE}/reconciliation/ReconciliationDiffType.java", "rule": "enum", "coverage": "advisory"},
    {
        "name": "ReconBatchStatus",
        "source": f"{APP}/reconciliation/ReconciliationServiceImpl.java",
        "rule": "literals",
        "coverage": "advisory",
    },
    # ADR 0171：审计动作名已收敛成 AuditAction 枚举，不再从 console 目录的字面量溯源
    {"name": "AuditAction", "source": f"{APP}/console/AuditAction.java", "rule": "enum", "coverage": "advisory"},
    {"name": "ReconStatementStatus", "source": f"{APP}/reconciliation", "rule": "literals", "coverage": "advisory"},
]

# 只有以 LABEL(S) 命名的对象才被当作「标签表」，参与局部映射完整性判定；
# 命名就是声明，写了标签表就得写全。
LABEL_BLOCK_RE = re.compile(r"LABEL", re.I)

KEY_RE = re.compile(r"^\s*([A-Z][A-Z0-9_]{2,})\s*:\s*'([^']*)'", re.M)
ARRAY_RE = re.compile(r"\{\s*value:\s*'([A-Z][A-Z0-9_]{2,})'\s*,\s*label:\s*'([^']*)'")
LITERAL_RE = re.compile(r'"([A-Z][A-Z0-9_]{2,})"')
CLASS_BLOCK_RE = re.compile(r"const\s+STATUS_CLASSES[^=]*=\s*\{")
BLOCK_START_RE = re.compile(r"const\s+([A-Z][A-Z0-9_]*)\s*(?::[^=]+)?=\s*\{")

# 守卫：解析结果低于这些数就说明解析器坏了，不能当成「检查通过」
MIN_DOMAINS = 14
MIN_VALUES = 40
MIN_FE_KEYS = 50
MIN_FE_BLOCKS = 5


def strip_comments(text: str) -> str:
    text = re.sub(r"/\*.*?\*/", " ", text, flags=re.S)
    return re.sub(r"//[^\n]*", " ", text)


def enum_values(path: Path) -> list[str]:
    body = strip_comments(path.read_text(encoding="utf-8"))
    start = body.find("enum ")
    if start < 0:
        return []
    brace = body.find("{", start)
    depth = 0
    end = brace
    for i in range(brace, len(body)):
        if body[i] == "{":
            depth += 1
        elif body[i] == "}":
            depth -= 1
            if depth == 0:
                end = i
                break
    inner = body[brace + 1 : end]
    # 常量区在第一个顶层分号之前（之后是方法体）
    depth = 0
    cut = len(inner)
    for i, ch in enumerate(inner):
        if ch in "({":
            depth += 1
        elif ch in ")}":
            depth -= 1
        elif ch == ";" and depth == 0:
            cut = i
            break
    consts = inner[:cut]
    consts = re.sub(r"\([^)]*\)", "", consts)  # 去掉构造参数
    values = []
    for chunk in re.split(r",", consts):
        m = re.match(r"\s*([A-Z][A-Z0-9_]*)", chunk)
        if m:
            values.append(m.group(1))
    return values


def literal_values(source: Path) -> list[str]:
    files = [source] if source.is_file() else sorted(source.rglob("*.java"))
    values = set()
    for f in files:
        values.update(LITERAL_RE.findall(strip_comments(f.read_text(encoding="utf-8"))))
    return sorted(values)


def load_domains() -> tuple[dict[str, set[str]], dict[str, str], list[str]]:
    domains: dict[str, set[str]] = {}
    coverage: dict[str, str] = {}
    errors: list[str] = []
    for spec in DOMAINS:
        name, rel, rule = spec["name"], spec["source"], spec["rule"]
        path = REPO / rel
        if not path.exists():
            errors.append(f"状态域 {name} 的来源不存在：{rel}")
            continue
        raw = enum_values(path) if rule == "enum" else literal_values(path)
        if not raw:
            errors.append(f"状态域 {name} 在 {rel} 里解析不到任何取值（规则 {rule}）")
            continue
        excluded = set(spec.get("exclude", []))
        stale = sorted(excluded - set(raw))
        if stale:
            errors.append(f"状态域 {name} 的豁免值 {'、'.join(stale)} 在 {rel} 里已经不存在，豁免失效")
        values = set(raw) - excluded
        if not values:
            errors.append(f"状态域 {name} 豁免后没有任何取值")
            continue
        domains[name] = values
        coverage[name] = spec.get("coverage", "required")
    return domains, coverage, errors


def block_keys(text: str, start: int) -> set[str]:
    """从对象字面量起始花括号起配对，取出块内的状态键。"""
    depth = 0
    for i in range(start, len(text)):
        if text[i] == "{":
            depth += 1
        elif text[i] == "}":
            depth -= 1
            if depth == 0:
                return {m.group(1) for m in KEY_RE.finditer(text[start:i])}
    return set()


def frontend_blocks() -> tuple[dict[str, dict[str, set[str]]], set[str], set[str]]:
    """返回 (文件 → 块名 → 键集合, 文件 → 全部标签键, 颜色映射键)。"""
    blocks: dict[str, dict[str, set[str]]] = {}
    labels: dict[str, set[str]] = {}
    class_keys: set[str] = set()
    for path in sorted(Path(REPO / CONSOLE).rglob("*")):
        if path.suffix not in (".ts", ".vue") or ".spec." in path.name:
            continue
        text = path.read_text(encoding="utf-8")
        rel = str(path.relative_to(REPO))
        found = {m.group(1) for m in KEY_RE.finditer(text)} | {m.group(1) for m in ARRAY_RE.finditer(text)}
        if found:
            labels[rel] = found
        local: dict[str, set[str]] = {}
        for m in BLOCK_START_RE.finditer(text):
            name = m.group(1)
            if name == "STATUS_CLASSES":
                class_keys |= block_keys(text, text.index("{", m.start()))
                continue
            if not LABEL_BLOCK_RE.search(name):
                continue
            keys = block_keys(text, m.end() - 1)
            if keys:
                local[name] = keys
        if local:
            blocks[rel] = local
    return blocks, labels, class_keys


def main() -> int:
    domains, coverage, errors = load_domains()
    blocks, labels, class_keys = frontend_blocks()

    fe_keys: set[str] = set()
    for keys in labels.values():
        fe_keys |= keys

    if len(domains) < MIN_DOMAINS:
        errors.append(f"只解析到 {len(domains)} 个状态域，低于守卫下限 {MIN_DOMAINS}")
    total_values = sum(len(v) for v in domains.values())
    if total_values < MIN_VALUES:
        errors.append(f"状态域取值合计仅 {total_values} 个，低于守卫下限 {MIN_VALUES}")
    if len(fe_keys) < MIN_FE_KEYS:
        errors.append(f"前端只解析到 {len(fe_keys)} 个状态标签键，低于守卫下限 {MIN_FE_KEYS}")
    if len(blocks) < MIN_FE_BLOCKS:
        errors.append(f"前端只解析到 {len(blocks)} 个局部映射文件，低于守卫下限 {MIN_FE_BLOCKS}")

    if errors:
        for e in errors:
            print(f"[FAIL] {e}")
        return 2

    problems: list[str] = []

    # 1. 前端 → 后端：标签键必须有后端出处
    known = set()
    for values in domains.values():
        known |= values
    for rel, keys in sorted(labels.items()):
        for key in sorted(keys - known):
            problems.append(f"前端标签键 {key}（{rel}）在后端任何状态域里都不存在")

    # 2. 后端 → 前端：required 域的每个取值都要有标签
    required = [(n, coverage[n]) for n in domains if coverage[n] == "required"]
    for name, _c in required:
        missing = sorted(domains[name] - fe_keys)
        if missing:
            problems.append(f"状态域 {name} 的取值 {'、'.join(missing)} 在前端没有任何中文标签")

    # 3. 局部映射完整性：真子集就是漏状态。
    # 判定所属域靠「该域独有的取值」——像 ACTIVE 这种多域共有的值无法归属，
    # 只有块里出现了某域独有取值，才认定这张标签表就是在给那个域写文案。
    owners: dict[str, set[str]] = {}
    for name, _c in required:
        for value in domains[name]:
            owners.setdefault(value, set()).add(name)

    for rel, local in sorted(blocks.items()):
        for block, keys in sorted(local.items()):
            candidates = []
            for name, _c in required:
                values = domains[name]
                if not keys < values:
                    continue
                own = {v for v in keys if owners.get(v) == {name}}
                if own:
                    candidates.append((len(own), name, values))
            if not candidates:
                continue
            candidates.sort(reverse=True)
            _score, name, values = candidates[0]
            problems.append(
                f"局部映射 {rel} 的 {block} 只覆盖状态域 {name} 的 "
                f"{len(values & keys)}/{len(values)} 个取值，缺：{'、'.join(sorted(values - keys))}"
            )

    # 4. 颜色映射的键必须都是已知标签
    for key in sorted(class_keys - fe_keys):
        problems.append(f"STATUS_CLASSES 里的 {key} 在 STATUS_LABELS 里没有对应标签，颜色不会生效")

    if problems:
        for p in problems:
            print(f"[FAIL] {p}")
        print(f"[FAIL] 共 {len(problems)} 处状态标签不一致")
        return 1

    required_values = sum(len(domains[n]) for n, _c in required)
    print(
        f"[OK] {len(domains)} 个状态域（{len(required)} 个要求前端标注、共 {required_values} 个取值）："
        f"前端 {len(fe_keys)} 个标签键全部可溯源到后端，"
        f"{len(blocks)} 个文件的 {sum(len(v) for v in blocks.values())} 个局部映射均完整覆盖所属域，"
        f"颜色映射 {len(class_keys)} 个键都在标签表里"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
