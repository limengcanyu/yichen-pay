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

# 复用 ADR 0175 的建表 CHECK 解析：同一份值域只认迁移里那一处（ADR 0176）
sys.path.insert(0, str(Path(__file__).resolve().parent))
import check_column_domains as column_domains  # noqa: E402

CORE = "yichen-pay-core/src/main/java/io/github/rock/yichen/pay/core"
APP = "yichen-pay-app/src/main/java/io/github/rock/yichen/pay/app"
CONSOLE = "yichen-pay-console/src"

# 状态域注册表：name / 规则 / 取值来源 / 是否要求前端标注（ADR 0176）
# - enum：Java 枚举常量就是取值本身
# - check：取值读建表 CHECK（单一来源在 Flyway），source 只用于存在性反证
# - explicit：取值写在 values 清单里，reason 说明谁决定这些取值，source 只用于存在性反证
# 不存在「扫文件里的大写串当域」的规则：那样域会随文件里任何无关内容漂移。
# source 的角色是反证：域里的取值必须在源码里真的出现过；源码里多出来的词不进域。
# reserved 是 CHECK 允许、代码当前从不产生的预留值（必须命中域，且必须真的不在源码里，
# 一旦代码开始写它，这条预留就失效，需要改成正常取值）。
# coverage 缺省为 required：该域每个取值都得在控制台里有中文标签；advisory 表示取值由
# 查询投影决定、不要求控制台给每个值配文案，只参与「前端键必须存在」的正向校验。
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
    # 读建表 CHECK：取值只在迁移里声明一次（ADR 0176）
    {
        "name": "OutboxStatus",
        "rule": "check",
        "check": ("outbox_event", "status"),
        "source": f"{APP}/metrics/PayMetrics.java",
    },
    # ADR 0170：工单状态已收敛成 core 枚举，BacklogMetrics 的状态列表改为枚举派生，不再有字面量可溯源
    {"name": "TicketStatus", "source": f"{CORE}/reconciliation/ReconTicketStatus.java", "rule": "enum"},
    {
        "name": "MerchantStatus",
        "rule": "check",
        "check": ("merchant", "status"),
        # 反证来源仍是控制器：ACTIVE / SUSPENDED 在停用与恢复两个入口里出现。
        # 原来靠 exclude 擦掉同文件里的审计 targetType（API_KEY / MERCHANT / MERCHANT_USER），
        # 现在域只来自 CHECK，噪音再也进不来，exclude 随 literals 一起删除。
        "source": f"{APP}/console/ConsoleMerchantController.java",
    },
    {
        "name": "ManualReviewConclusion",
        "rule": "check",
        "check": ("manual_review", "conclusion"),
        "source": f"{APP}/ManualReviewConclusions.java",
    },
    {
        "name": "ManualReviewTargetType",
        "rule": "check",
        "check": ("manual_review", "target_type"),
        # 写入点就是 ManualReviewService 的 TARGET_PAYMENT / TARGET_REFUND 两个常量
        "source": f"{APP}/console/ManualReviewService.java",
        # 前端用「支付单 / 退款单」的文案，但对象类型不是独立标签表（ADR 0177）
        "coverage": "advisory",
    },
    {
        "name": "UserRole",
        "rule": "check",
        "check": ("app_user", "role"),
        # 角色常量散在控制台的安全配置、用户签发与商户管理三处，没有单一常量类；
        # 域只来自 CHECK，这里只需要证明两个取值都真的被用过（ADR 0176 的语义）
        "source": f"{APP}/console",
        # 控制台用户列表按角色渲染中文，后端加第三种角色而前端没标签就是用户看到英文码
    },
    # 查询投影域：没有列承载，取值由 SQL 的 CASE / List.of 决定，显式列出并要求源码里出现过
    {
        "name": "AgingBucket",
        "rule": "explicit",
        "values": ["LT_1D", "D1_3", "D3_7", "GT_7"],
        "reason": "待处理工单的账龄四档，由控制台工单查询的账龄 CASE 与查询后的 List.of 两处生成（ADR 0074），没有列承载",
        "source": f"{APP}/console/ConsoleQueryRepository.java",
        "coverage": "advisory",
    },
    {
        "name": "MonthCoverageStatus",
        "rule": "explicit",
        "values": ["COVERED", "MISSING", "MULTI_VERSION", "EXTRA"],
        "reason": "月度对账单出单覆盖判定：该商户该月该币种该出几张单、实际有几张（一份 / 没有 / 多份 / 多余）",
        "source": f"{APP}/settlement/SettlementMonthStatementServiceImpl.java",
        "coverage": "advisory",
    },
    {
        "name": "MonthDriftStatus",
        "rule": "explicit",
        "values": ["MATCH", "DRIFT", "GONE"],
        "reason": "月度对账单与当期口径的漂移自检结论（三态），与出单覆盖是同一文件里的另一组判定",
        "source": f"{APP}/settlement/SettlementMonthStatementServiceImpl.java",
        "coverage": "advisory",
    },
    {
        "name": "MonthBatchOutcome",
        "rule": "explicit",
        "values": ["CREATED", "REUSED", "SKIPPED", "FAILED"],
        "reason": "月度对账单批量出单的每户结果：新建 / 内容未变返回既有 / 该月无资金跳过 / 单户失败不影响其他户。"
        "取值写死在批量入口的三个分支与 catch 里，控制台逐户显示，前端有四个中文标签",
        "source": f"{APP}/settlement/SettlementMonthStatementServiceImpl.java",
    },
    {
        "name": "OutboxAggregateType",
        "rule": "explicit",
        "values": ["PAYMENT", "REFUND"],
        "reason": "出站 Webhook 事件的聚合对象类型，只有支付与退款。取值由 outbox_event.aggregate_type 决定，"
        "该列没有建表 CHECK；与人工结案对象类型同值不同义，必须两个域（ADR 0177）",
        "source": f"{APP}/PaymentApplicationServiceImpl.java",
        "coverage": "advisory",
        "column": ("outbox_event", "aggregate_type"),
    },
    # ADR 0169：差异类型已收敛成 core 枚举，不再从 ReconciliationServiceImpl 的字面量溯源
    {"name": "DiffType", "source": f"{CORE}/reconciliation/ReconciliationDiffType.java", "rule": "enum", "coverage": "advisory"},
    {
        "name": "ReconBatchStatus",
        "rule": "check",
        "check": ("recon_batch", "status"),
        "source": f"{APP}/reconciliation/ReconciliationServiceImpl.java",
        # 批次在事务内落库，跑失败即回滚、不留行，所以代码只写 COMPLETED；
        # FAILED 是 CHECK 允许但无人写入的预留值，代码一旦写它这条预留就失效。
        "reserved": {"FAILED": "批次失败即异常回滚、不留行，CHECK 为将来记录失败批次预留"},
        "coverage": "advisory",
    },
    # ADR 0171：审计动作名已收敛成 AuditAction 枚举，不再从 console 目录的字面量溯源
    {"name": "AuditAction", "source": f"{APP}/console/AuditAction.java", "rule": "enum", "coverage": "advisory"},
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
# 三种规则各自的下限：任何一类塌成 0 都意味着那一类校验整体失效（ADR 0176）
MIN_CHECK_DOMAINS = 6
MIN_EXPLICIT_DOMAINS = 5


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
    checks: dict[tuple[str, str], set[str]] | None = None
    for spec in DOMAINS:
        name, rel, rule = spec["name"], spec["source"], spec["rule"]
        path = REPO / rel
        if not path.exists():
            errors.append(f"状态域 {name} 的来源不存在：{rel}")
            continue
        if rule not in ("enum", "check", "explicit"):
            errors.append(f"状态域 {name} 的规则 {rule} 不在 enum / check / explicit 之内")
            continue
        if rule == "enum":
            values = set(enum_values(path))
            if not values:
                errors.append(f"状态域 {name} 在 {rel} 里解析不到任何枚举常量")
                continue
        else:
            # check / explicit 的取值是权威声明，source 只做存在性反证
            seen = set(literal_values(path))
            if rule == "check":
                if checks is None:
                    checks, _has_column = column_domains.parse_check_domains()
                table, column = spec["check"]
                values = set(checks.get((table, column)) or set())
                if not values:
                    errors.append(f"状态域 {name} 读不到建表 CHECK {table}.{column}，不允许退化成空域")
                    continue
            else:
                values = set(spec["values"])
                if not values:
                    errors.append(f"状态域 {name} 的 values 清单是空的")
                    continue
                if not (values & seen):
                    errors.append(f"状态域 {name} 的 {len(values)} 个取值在 {rel} 里一个都没出现，存在性反证全部落空")
            reserved = dict(spec.get("reserved", {}))
            stray = sorted(set(reserved) - values)
            if stray:
                errors.append(f"状态域 {name} 的预留值 {'、'.join(stray)} 不在取值域里，预留无效")
            # 预留值反过来必须真的没被写入：代码一旦开始产生它，预留就该转正
            used = sorted((set(reserved) & seen))
            if used:
                errors.append(f"状态域 {name} 的预留值 {'、'.join(used)} 已经出现在 {rel} 里，预留失效，应改为正常取值")
            missing = sorted(values - seen - set(reserved))
            if missing:
                errors.append(f"状态域 {name} 的取值 {'、'.join(missing)} 在 {rel} 里从未出现，取值域与代码脱节")
        domains[name] = values
        coverage[name] = spec.get("coverage", "required")
    return domains, coverage, errors


def domain_columns() -> dict[str, tuple[str, str]]:
    """域绑定到的表列：`check` 域读哪一列 CHECK，显式域用 `column` 主动声明。

    只有真落在某一列上的域才有绑定。查询投影（`AgingBucket`）、计算结论
    （`MonthCoverageStatus`）、批量结果（`MonthBatchOutcome`）不绑列，不在这里出现。
    绑定必须与 `check_column_domains` 的列守卫互相看得见（ADR 0178）。
    """
    bound: dict[str, tuple[str, str]] = {}
    for spec in DOMAINS:
        if spec["rule"] == "check":
            bound[spec["name"]] = tuple(spec["check"])
        elif spec["rule"] == "explicit" and "column" in spec:
            bound[spec["name"]] = tuple(spec["column"])
    return bound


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
    by_rule: dict[str, int] = {"enum": 0, "check": 0, "explicit": 0}
    for spec in DOMAINS:
        if spec["name"] in domains:
            by_rule[spec["rule"]] += 1
    if by_rule["check"] < MIN_CHECK_DOMAINS:
        errors.append(f"读建表 CHECK 的状态域只有 {by_rule['check']} 个，低于守卫下限 {MIN_CHECK_DOMAINS}")
    if by_rule["explicit"] < MIN_EXPLICIT_DOMAINS:
        errors.append(f"显式声明的状态域只有 {by_rule['explicit']} 个，低于守卫下限 {MIN_EXPLICIT_DOMAINS}")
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
        f"[OK] {len(domains)} 个状态域（{by_rule['enum']} 个枚举、{by_rule['check']} 个读建表 CHECK、"
        f"{by_rule['explicit']} 个显式声明；{len(required)} 个要求前端标注、共 {required_values} 个取值）："
        f"前端 {len(fe_keys)} 个标签键全部可溯源到后端，"
        f"{len(blocks)} 个文件的 {sum(len(v) for v in blocks.values())} 个局部映射均完整覆盖所属域，"
        f"颜色映射 {len(class_keys)} 个键都在标签表里"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
