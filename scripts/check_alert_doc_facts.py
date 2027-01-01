#!/usr/bin/env python3
"""运维文档告警表的触发条件必须与 alerts.yml 一致（ADR 0218）。

`docs/operations.md`「告警与处置」的表格第二列「触发条件」是运维判断「这条告警什么情况下会响」的唯一
入口，但它与 `deploy/observability/alerts.yml` 是两份独立的事实。既有守卫只守到名字级覆盖：

  - `check_alert_coverage.py`（ADR 0140）只查每条告警在表里**有一行**，不看这一行写了什么；
  - `promtool test rules`（ADR 0139）只验规则语义，不读文档；
  - `check_dashboard_facts.py`（ADR 0157）只比对面板数字阈值与告警阈值，不看文档告警表。

于是改 `alerts.yml` 的阈值、`for` 时长或聚合窗口时，文档表仍写着旧数字——告警按新口径响，
值班照着旧口径等（「明明写持续 10 分钟，怎么 5 分钟就响了」），任何构建都不会失败。三种静默漂移：

  - 阈值漂了：规则 `> 50` 改成 `> 80`，文档还写「超过 50 条」；
  - 窗口漂了：规则 `[10m]` 改成 `[5m]`，文档还写「10 分钟内」；
  - 持续时间漏写或漂了：规则有 `for: 10m` 而文档只写「超过 50 条」不写要等多久，或写错成 5 分钟。

判定五段：

  R1 聚合窗口：每条告警 expr（递归展开记录规则后）里出现的每个 `[N单位]` 窗口，必须能在文档该行
     「触发条件」里找到等价的时长（中文「10 分钟」与代码 `10m` 都认，按秒比较）；
  R2 持续时长：规则写了 `for: X` 的告警，文档该行必须**恰好**声明一次「持续 X」且按秒等于规则；
     规则没有 `for` 的告警，文档不得声明「持续 …」（反向同样要红）；
  R3 阈值：规则里每个业务阈值（`> N` / `>= N` / `== N` 等，0 与 1 是开关/边界取值不算）
     以及 `> scalar(记录规则)` 引用的 `vector(N)`，必须能在文档该行找到——写成原数字（如 900）或
     等价时长（如 86400 写成「24 小时」）都认；
  R4 文档表：每条告警在「告警与处置」表里必须恰好一行（重复行判红），表内不得出现规则里没有的告警名；
  R5 自证下限（ADR 0165）：告警 ≥ 14、文档表行 ≥ 14、带 `for` 的告警 ≥ 12、带窗口的告警 ≥ 6、
     业务阈值 ≥ 6；规则解析退化（缺 expr、`scalar` 指向的记录规则不是 `vector(N)`）或数量低于下限退出码 2，
     业务不一致退出码 1。

只读脚本，不修改任何文件。第 61 个脚本 `check_alert_doc_facts.py`，CI 在 docs job 里运行。
退出码：0 全部一致；1 存在不一致；2 解析退化。
"""

from __future__ import annotations

import re
import sys
from decimal import Decimal
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "scripts"))
import observability_rule_files as obs_rules  # noqa: E402  规则文件清单的唯一来源（ADR 0240）

OPS_DOC = ROOT / "docs/operations.md"

MIN_ALERTS = 14
MIN_DOC_ROWS = 14
MIN_FOR_ALERTS = 12
MIN_WINDOW_ALERTS = 6
MIN_THRESHOLDS = 6

RECORD_DEF = re.compile(r"^\s*-\s+record:\s*(\S+)\s*$")
ALERT_DEF = re.compile(r"^\s*-\s+alert:\s*(\S+)\s*$")
EXPR_LINE = re.compile(r"^\s+expr:\s*(.*?)\s*$")
FOR_LINE = re.compile(r"^\s+for:\s*(\d+[smhd])\s*$")
DUR_WINDOW = re.compile(r"\[(\d+[smhd])\]")
SCALAR_CMP = re.compile(r"(?:>=|<=|==|>|<)\s*scalar\(\s*([A-Za-z_][A-Za-z0-9_:]*)\s*\)")
VECTOR_RECORD = re.compile(r"^\s*vector\(\s*(-?\d+(?:\.\d+)?)\s*\)\s*$")
CMP_LITERAL = re.compile(r"(>=|<=|==|>|<)\s*(-?\d+(?:\.\d+)?)")
CN_DURATION = re.compile(r"(\d+)\s*(秒|分钟|小时|天)")
RAW_DURATION = re.compile(r"(?<![A-Za-z0-9_])(\d+)([smhd])(?![A-Za-z0-9_])")
CLAIM_FOR = re.compile(r"持续\s*(\d+)\s*(秒|分钟|小时|天)")
# 独立数字：去掉紧跟中文时长单位的数字（「10 分钟」的 10 是窗口不是阈值）
DOC_NUMBER = re.compile(
    r"(?<![A-Za-z0-9_.])(\d+(?:\.\d+)?)(?![A-Za-z0-9_.])(?!\s*(?:秒|分钟|小时|天))"
)
DOC_ROW = re.compile(r"^\|\s*`(Yichen[A-Za-z0-9_]+)`\s*\|\s*(.*?)\s*\|\s*(.*?)\s*\|\s*$")

CN_SECONDS = {"秒": 1, "分钟": 60, "小时": 3600, "天": 86400}
RAW_SECONDS = {"s": 1, "m": 60, "h": 3600, "d": 86400}


def read(path: Path) -> str:
    if not path.exists():
        print(f"[FAIL] 缺少文件：{path.relative_to(ROOT)}")
        raise SystemExit(2)
    return path.read_text(encoding="utf-8")


def duration_seconds(token: str) -> int:
    return int(token[:-1]) * RAW_SECONDS[token[-1]]


def parse_rules() -> tuple[dict[str, str], dict[str, dict[str, object]], list[str]]:
    """解析 alerts.yml：返回 (记录规则 expr, 告警事实, 解析问题)。只认单行 expr。"""
    records: dict[str, str] = {}
    alerts: dict[str, dict[str, object]] = {}
    problems: list[str] = []

    current_kind = ""
    current_name = ""
    current_expr: str | None = None
    current_for: str | None = None

    def flush() -> None:
        nonlocal current_kind, current_name, current_expr, current_for
        if not current_kind:
            return
        if current_expr is None:
            problems.append(f"{current_kind} {current_name} 没有单行 expr")
        elif current_kind == "record":
            records[current_name] = current_expr
        else:
            alerts[current_name] = {"expr": current_expr, "for": current_for}
        current_kind = current_name = ""
        current_expr = None
        current_for = None

    for line in obs_rules.all_text().splitlines():
        if line.lstrip().startswith("#"):
            continue
        record = RECORD_DEF.match(line)
        if record:
            flush()
            current_kind, current_name = "record", record.group(1)
            continue
        alert = ALERT_DEF.match(line)
        if alert:
            flush()
            current_kind, current_name = "alert", alert.group(1)
            continue
        expr = EXPR_LINE.match(line)
        if expr and current_kind:
            current_expr = expr.group(1).strip()
            continue
        for_line = FOR_LINE.match(line)
        if for_line and current_kind == "alert":
            current_for = for_line.group(1)
    flush()
    return records, alerts, problems


def expand_records(expression: str, records: dict[str, str], depth: int = 0) -> str:
    """把表达式里的记录规则名递归展开（最多 5 层）。"""
    if depth >= 5:
        return expression
    expanded = expression
    for name in sorted(records, key=len, reverse=True):
        if name in expanded:
            expanded = expanded.replace(
                name, "(" + expand_records(records[name], records, depth + 1) + ")"
            )
    return expanded


def rule_facts(expr: str, for_raw: str | None, records: dict[str, str]) -> tuple[set[int], int | None, set[Decimal], list[str]]:
    """返回 (窗口秒集合, for 秒, 业务阈值集合, 解析问题)。"""
    problems: list[str] = []
    expanded = expand_records(expr, records)
    windows = {duration_seconds(w) for w in DUR_WINDOW.findall(expanded)}
    for_seconds = duration_seconds(for_raw) if for_raw else None

    thresholds: set[Decimal] = set()
    for record_name in SCALAR_CMP.findall(expr):
        if record_name not in records:
            problems.append(f"scalar({record_name}) 指向不存在的记录规则")
            continue
        record_expr = expand_records(records[record_name], records)
        vector = VECTOR_RECORD.match(record_expr)
        if not vector:
            problems.append(f"记录规则 {record_name} 不是 vector(N) 形态：{record_expr}")
            continue
        thresholds.add(Decimal(vector.group(1)))

    # 字面量比较：0 / 1 是开关与布尔边界（up == 0、enabled == 1、> 0 存在性），不算业务阈值
    stripped = SCALAR_CMP.sub(" > scalar_ref", expr)
    for _, raw in CMP_LITERAL.findall(stripped):
        value = Decimal(raw)
        if value in (Decimal(0), Decimal(1)):
            continue
        thresholds.add(value)
    return windows, for_seconds, thresholds, problems


def doc_alert_rows() -> tuple[dict[str, list[str]], list[str]]:
    """返回 告警名 -> 触发条件列表（重复行保留以判红），以及告警节存在性。"""
    text = read(OPS_DOC)
    lines = text.splitlines()
    start = next((i for i, line in enumerate(lines) if line.startswith("## 告警与处置")), None)
    if start is None:
        return {}, ["docs/operations.md 缺少「## 告警与处置」小节"]
    rows: dict[str, list[str]] = {}
    for line in lines[start + 1 :]:
        if line.startswith("## "):
            break
        match = DOC_ROW.match(line)
        if match:
            name, trigger = match.group(1), match.group(2).strip()
            rows.setdefault(name, []).append(trigger)
    return rows, []


def doc_durations(cell: str) -> set[int]:
    seconds = {int(num) * CN_SECONDS[unit] for num, unit in CN_DURATION.findall(cell)}
    seconds.update(int(num) * RAW_SECONDS[unit] for num, unit in RAW_DURATION.findall(cell))
    return seconds


def doc_for_claims(cell: str) -> list[int]:
    return [int(num) * CN_SECONDS[unit] for num, unit in CLAIM_FOR.findall(cell)]


def doc_numbers(cell: str) -> set[Decimal]:
    return {Decimal(raw) for raw in DOC_NUMBER.findall(cell)}


def fmt_seconds(seconds: int) -> str:
    if seconds % 86400 == 0:
        return f"{seconds // 86400} 天"
    if seconds % 3600 == 0:
        return f"{seconds // 3600} 小时"
    if seconds % 60 == 0:
        return f"{seconds // 60} 分钟"
    return f"{seconds} 秒"


def main() -> int:
    records, alerts, parse_problems = parse_rules()
    rows, doc_problems = doc_alert_rows()
    problems: list[str] = []
    problems.extend(parse_problems)
    problems.extend(doc_problems)

    facts: dict[str, tuple[set[int], int | None, set[Decimal]]] = {}
    for name in sorted(alerts):
        expr = str(alerts[name]["expr"])
        for_raw = alerts[name]["for"]
        windows, for_seconds, thresholds, rule_problems = rule_facts(
            expr, str(for_raw) if for_raw else None, records
        )
        problems.extend(f"{name}：{message}" for message in rule_problems)
        facts[name] = (windows, for_seconds, thresholds)

    # 解析退化 / 自证下限：不把「什么都没解析到」当成全部一致
    with_for = sum(1 for _, for_seconds, _ in facts.values() if for_seconds is not None)
    with_window = sum(1 for windows, _, _ in facts.values() if windows)
    threshold_total = sum(len(thresholds) for _, _, thresholds in facts.values())
    doc_row_total = sum(len(v) for v in rows.values())
    if (
        len(alerts) < MIN_ALERTS
        or doc_row_total < MIN_DOC_ROWS
        or with_for < MIN_FOR_ALERTS
        or with_window < MIN_WINDOW_ALERTS
        or threshold_total < MIN_THRESHOLDS
        or parse_problems
    ):
        print(
            "[FAIL] 告警文档事实解析退化："
            f"告警 {len(alerts)} 条（下限 {MIN_ALERTS}）、文档表 {doc_row_total} 行（下限 {MIN_DOC_ROWS}）、"
            f"带 for {with_for} 条（下限 {MIN_FOR_ALERTS}）、带窗口 {with_window} 条（下限 {MIN_WINDOW_ALERTS}）、"
            f"业务阈值 {threshold_total} 个（下限 {MIN_THRESHOLDS}）"
        )
        for problem in problems:
            print(f"  - {problem}")
        return 2

    # R4 文档表：每条告警恰好一行，表里不得有规则里没有的名字
    for name in sorted(alerts):
        count = len(rows.get(name, []))
        if count == 0:
            problems.append(f"R4 文档告警表缺少 {name} 的触发行")
        elif count > 1:
            problems.append(f"R4 文档告警表里 {name} 有 {count} 行（应为 1 行）")
    for name in sorted(rows):
        if name not in alerts:
            problems.append(f"R4 文档告警表里的 {name} 在 alerts.yml 里不存在")

    matched_windows = 0
    matched_for = 0
    matched_thresholds = 0
    for name in sorted(alerts):
        cells = rows.get(name, [])
        if len(cells) != 1:
            continue
        cell = cells[0]
        windows, for_seconds, thresholds = facts[name]
        durations = doc_durations(cell)
        claimed_for = doc_for_claims(cell)

        # R1 聚合窗口
        for seconds in sorted(windows):
            matched_windows += 1
            if seconds not in durations:
                problems.append(
                    f"R1 {name}：规则窗口 {fmt_seconds(seconds)}（{seconds}s）没有出现在文档触发条件里：{cell}"
                )

        # R2 持续时长（有 for 必须恰好声明一次且相等；没有 for 不得声明）
        if for_seconds is not None:
            matched_for += 1
            if claimed_for != [for_seconds]:
                shown = "、".join(fmt_seconds(v) for v in claimed_for) or "未声明"
                problems.append(
                    f"R2 {name}：规则 for={fmt_seconds(for_seconds)}，文档触发条件写的是 {shown}：{cell}"
                )
        elif claimed_for:
            shown = "、".join(fmt_seconds(v) for v in claimed_for)
            problems.append(f"R2 {name}：规则没有 for，文档触发条件却声明了持续 {shown}：{cell}")

        # R3 业务阈值（原数字或等价时长均可）
        numbers = doc_numbers(cell)
        for threshold in sorted(thresholds):
            matched_thresholds += 1
            numeric_hit = threshold in numbers
            duration_hit = (
                threshold == threshold.to_integral_value()
                and int(threshold) in durations
            )
            if not (numeric_hit or duration_hit):
                shown = format(threshold.normalize(), "f")
                problems.append(
                    f"R3 {name}：规则阈值 {shown} 没有出现在文档触发条件里（原数字或等价时长均可）：{cell}"
                )

    if problems:
        print(f"[FAIL] 运维文档告警表触发条件与 alerts.yml 有 {len(problems)} 处不一致：")
        for problem in problems:
            print(f"  - {problem}")
        return 1

    print(
        "[OK] 运维文档告警表触发条件与 alerts.yml 一致："
        f"{len(alerts)} 条告警 / {doc_row_total} 行；"
        f"窗口 {matched_windows} 处、for {matched_for} 条逐条声明持续、业务阈值 {matched_thresholds} 个"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())