#!/usr/bin/env python3
"""告警注解里写死的阈值、窗口与持续时间必须与规则一致（ADR 0221）。

`deploy/observability/alerts.yml` 每条告警的 `annotations.summary` / `description` 是告警触发后
发到告警渠道、值班第一眼看到的话。ADR 0218（`check_alert_doc_facts.py`）只守
`docs/operations.md` 的告警表，`promtool test rules` 只验规则语义——注解文案里的数字没有任何守卫：
把规则阈值从 50 改成 80、把 `for: 2m` 改成 `for: 5m`，告警文案仍写着「超过 50 条」「连续 2 分钟」，
告警按新口径响、值班按旧口径判断。

首跑核对：

  - `YichenAppDown` 的 `description` 写「连续 2 分钟」= `for: 2m`；
  - `YichenRefundProcessingStuck` 的 `description` 写「默认超时 60 秒的 5 倍」= `application.yml`
    的 `yichen.refund.processing-timeout-seconds` 默认 60 × 5 = `expr` 阈值 300；
  - 其余 8 条 `summary` 里的数字（「15 分钟」「50 条」「24 小时」「10 分钟内…10 次」
    「5 分钟内…50 次」「26 小时」「10 分钟内…20 次」）逐条等于规则窗口 / `for` / 阈值。

判定四段：

  R1 summary 数字：`summary` 里每个数字带可选单位（秒 / 分钟 / 小时 / 天 / 条 / 次），带时长单位的
     按秒比较、其余按数字比较，必须命中该条告警的聚合窗口、`for` 或业务阈值（`scalar(记录规则)`
     按记录规则的 `vector(N)` 解析，与 ADR 0218 同口径；0 / 1 是开关边界不算阈值）；
  R2 description 时长：出现的「连续 X 分钟」必须等于该告警的 `for`（无 `for` 不得出现）；
  R3 description 默认超时倍数：出现的「默认超时 A 秒的 B 倍」必须满足 A 等于
     `yichen.refund.processing-timeout-seconds` 在 `application.yml` 的默认值，且 A × B 等于该告警
     的业务阈值；
  R4 注解完整性与自证下限（ADR 0165）：每条告警都必须有非空 `summary` 与 `description`；
     告警 ≥ 14、双注解齐备 ≥ 14、带数字的 summary ≥ 6、数字断言 ≥ 10、description 连续时长 ≥ 1、
     默认超时倍数 ≥ 1。规则或配置解析退化、缺 `processing-timeout-seconds` 默认值、`scalar`
     指向的记录规则不是 `vector(N)` 时退出码 2；业务不一致退出码 1。

只读脚本，不修改任何文件。第 64 个脚本 `check_alert_annotation_facts.py`，CI 在 docs job 里运行。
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

APP_YML = ROOT / "yichen-pay-app/src/main/resources/application.yml"

MIN_ALERTS = 14
MIN_ANNOTATED = 14
MIN_NUMERIC_SUMMARIES = 6
MIN_NUMERIC_CLAIMS = 10
MIN_CONSECUTIVE_CLAIMS = 1
MIN_TIMEOUT_RATIO_CLAIMS = 1

RECORD_DEF = re.compile(r"^\s*-\s+record:\s*(\S+)\s*$")
ALERT_DEF = re.compile(r"^\s*-\s+alert:\s*(\S+)\s*$")
EXPR_LINE = re.compile(r"^\s+expr:\s*(.*?)\s*$")
FOR_LINE = re.compile(r"^\s+for:\s*(\d+[smhd])\s*$")
ANNOTATION_LINE = re.compile(r"^\s+(summary|description):\s*(.*?)\s*$")

DUR_WINDOW = re.compile(r"\[(\d+[smhd])\]")
SCALAR_CMP = re.compile(r"(?:>=|<=|==|>|<)\s*scalar\(\s*([A-Za-z_][A-Za-z0-9_:]*)\s*\)")
VECTOR_RECORD = re.compile(r"^\s*vector\(\s*(-?\d+(?:\.\d+)?)\s*\)\s*$")
CMP_LITERAL = re.compile(r"(>=|<=|==|>|<)\s*(-?\d+(?:\.\d+)?)")

SUMMARY_CLAIM = re.compile(
    r"(?<![A-Za-z0-9_.])(\d+(?:\.\d+)?)\s*(秒|分钟|小时|天|条|次)?(?![A-Za-z0-9_.])"
)
CONSECUTIVE_CLAIM = re.compile(r"连续\s*(\d+)\s*(秒|分钟|小时|天)")
TIMEOUT_RATIO_CLAIM = re.compile(r"默认超时\s*(\d+)\s*秒的\s*(\d+)\s*倍")
TIMEOUT_DEFAULT_LINE = re.compile(
    r"^\s+processing-timeout-seconds:\s*\$\{[^}:]+:(\d+)\}\s*(?:#.*)?$"
)

CN_SECONDS = {"秒": 1, "分钟": 60, "小时": 3600, "天": 86400}
RAW_SECONDS = {"s": 1, "m": 60, "h": 3600, "d": 86400}


def read(path: Path) -> str:
    if not path.exists():
        print(f"[FAIL] 缺少文件：{path.relative_to(ROOT)}")
        raise SystemExit(2)
    return path.read_text(encoding="utf-8")


def unquote(value: str) -> str:
    value = value.strip()
    if len(value) >= 2 and value[0] == value[-1] and value[0] in ('"', "'"):
        return value[1:-1]
    return value


def parse_rules() -> tuple[dict[str, str], dict[str, dict[str, str]], list[str]]:
    """解析 alerts.yml：返回 (记录规则 expr, 告警事实, 解析问题)。只认单行 expr 与单行注解。"""
    records: dict[str, str] = {}
    alerts: dict[str, dict[str, str]] = {}
    problems: list[str] = []

    current_kind = ""
    current_name = ""
    current: dict[str, str] = {}

    def flush() -> None:
        nonlocal current_kind, current_name, current
        if not current_kind:
            return
        expr = current.get("expr")
        if expr is None:
            problems.append(f"{current_kind} {current_name} 没有单行 expr")
        elif current_kind == "record":
            records[current_name] = expr
        else:
            alerts[current_name] = dict(current)
        current_kind = current_name = ""
        current = {}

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
        if current_kind:
            expr = EXPR_LINE.match(line)
            if expr:
                current["expr"] = expr.group(1).strip()
                continue
            for_line = FOR_LINE.match(line)
            if for_line and current_kind == "alert":
                current["for"] = for_line.group(1)
                continue
            annotation = ANNOTATION_LINE.match(line)
            if annotation and current_kind == "alert":
                current[annotation.group(1)] = unquote(annotation.group(2))
    flush()
    return records, alerts, problems


def expand_records(expression: str, records: dict[str, str], depth: int = 0) -> str:
    if depth >= 5:
        return expression
    expanded = expression
    for name in sorted(records, key=len, reverse=True):
        if name in expanded:
            expanded = expanded.replace(
                name, "(" + expand_records(records[name], records, depth + 1) + ")"
            )
    return expanded


def rule_facts(
    expr: str, for_raw: str | None, records: dict[str, str]
) -> tuple[set[Decimal], int | None, set[Decimal], list[str]]:
    """返回 (窗口秒集合, for 秒, 业务阈值集合, 解析问题)。"""
    problems: list[str] = []
    expanded = expand_records(expr, records)
    windows = {
        Decimal(duration_seconds(w)) for w in DUR_WINDOW.findall(expanded)
    }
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

    # 字面量比较：0 / 1 是开关与布尔边界，不算业务阈值（ADR 0218 同口径）
    stripped = SCALAR_CMP.sub(" > scalar_ref", expr)
    for _, raw in CMP_LITERAL.findall(stripped):
        value = Decimal(raw)
        if value in (Decimal(0), Decimal(1)):
            continue
        thresholds.add(value)
    return windows, for_seconds, thresholds, problems


def duration_seconds(token: str) -> int:
    return int(token[:-1]) * RAW_SECONDS[token[-1]]


def refund_timeout_default() -> tuple[int | None, list[str]]:
    matches: list[int] = []
    for line in read(APP_YML).splitlines():
        match = TIMEOUT_DEFAULT_LINE.match(line)
        if match:
            matches.append(int(match.group(1)))
    if len(matches) != 1:
        return None, [
            "application.yml 的 processing-timeout-seconds 默认值解析退化："
            f"命中 {len(matches)} 处（应为 1 处）"
        ]
    return matches[0], []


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
    timeout_default, config_problems = refund_timeout_default()
    problems: list[str] = []
    problems.extend(parse_problems)
    problems.extend(config_problems)
    degraded = len(problems) > 0

    facts: dict[str, tuple[set[Decimal], int | None, set[Decimal]]] = {}
    for name in sorted(alerts):
        expr = alerts[name].get("expr", "")
        for_raw = alerts[name].get("for")
        windows, for_seconds, thresholds, rule_problems = rule_facts(
            expr, for_raw, records
        )
        if rule_problems:
            degraded = True
            problems.extend(f"{name}：{message}" for message in rule_problems)
        facts[name] = (windows, for_seconds, thresholds)

    if degraded or timeout_default is None:
        print("[FAIL] 告警注解事实解析退化：")
        for problem in problems:
            print(f"  - {problem}")
        return 2

    annotated_total = 0
    numeric_summaries = 0
    numeric_claims_total = 0
    consecutive_total = 0
    ratio_total = 0
    mismatches: list[str] = []

    for name in sorted(alerts):
        annotation = alerts[name]
        summary = annotation.get("summary", "").strip()
        description = annotation.get("description", "").strip()
        windows, for_seconds, thresholds = facts[name]

        if not summary:
            mismatches.append(f"R4 {name}：缺少非空 annotations.summary")
        if not description:
            mismatches.append(f"R4 {name}：缺少非空 annotations.description")
        if summary and description:
            annotated_total += 1

        allowed_seconds = set(windows)
        if for_seconds is not None:
            allowed_seconds.add(Decimal(for_seconds))
        allowed_seconds.update(
            threshold
            for threshold in thresholds
            if threshold == threshold.to_integral_value()
        )

        claims = SUMMARY_CLAIM.findall(summary)
        if claims:
            numeric_summaries += 1
        for raw, unit in claims:
            numeric_claims_total += 1
            value = Decimal(raw)
            if unit in CN_SECONDS:
                claimed_seconds = Decimal(int(raw) * CN_SECONDS[unit])
                if claimed_seconds not in allowed_seconds:
                    window_text = "、".join(
                        fmt_seconds(int(v)) for v in sorted(allowed_seconds)
                    )
                    mismatches.append(
                        f"R1 {name}：summary 写「{raw} {unit}」= {claimed_seconds}s，"
                        f"规则窗口 / for / 阈值里找不到（允许：{window_text or '无'}）：{summary}"
                    )
            elif value not in thresholds:
                allowed_text = "、".join(
                    format(v.normalize(), "f") for v in sorted(thresholds)
                )
                mismatches.append(
                    f"R1 {name}：summary 写「{raw}{unit or ''}」，规则阈值里找不到"
                    f"（允许：{allowed_text or '无'}）：{summary}"
                )

        for raw, unit in CONSECUTIVE_CLAIM.findall(description):
            consecutive_total += 1
            claimed_seconds = int(raw) * CN_SECONDS[unit]
            if for_seconds is None:
                mismatches.append(
                    f"R2 {name}：description 声明「连续 {raw} {unit}」，但规则没有 for：{description}"
                )
            elif claimed_seconds != for_seconds:
                mismatches.append(
                    f"R2 {name}：description 写「连续 {raw} {unit}」（{claimed_seconds}s），"
                    f"规则 for={fmt_seconds(for_seconds)}（{for_seconds}s）：{description}"
                )

        for base_raw, mult_raw in TIMEOUT_RATIO_CLAIM.findall(description):
            ratio_total += 1
            base, mult = int(base_raw), int(mult_raw)
            product = Decimal(base * mult)
            if base != timeout_default:
                mismatches.append(
                    f"R3 {name}：description 写「默认超时 {base} 秒」，"
                    f"application.yml 默认值是 {timeout_default} 秒：{description}"
                )
            if product not in thresholds:
                allowed_text = "、".join(
                    format(v.normalize(), "f") for v in sorted(thresholds)
                )
                mismatches.append(
                    f"R3 {name}：description 写「{base} 秒的 {mult} 倍」= {product}，"
                    f"规则阈值里找不到（允许：{allowed_text or '无'}）：{description}"
                )

    if mismatches:
        print(f"[FAIL] 告警注解数字与规则 / 配置有 {len(mismatches)} 处不一致：")
        for problem in mismatches:
            print(f"  - {problem}")
        return 1

    if (
        len(alerts) < MIN_ALERTS
        or annotated_total < MIN_ANNOTATED
        or numeric_summaries < MIN_NUMERIC_SUMMARIES
        or numeric_claims_total < MIN_NUMERIC_CLAIMS
        or consecutive_total < MIN_CONSECUTIVE_CLAIMS
        or ratio_total < MIN_TIMEOUT_RATIO_CLAIMS
    ):
        print(
            "[FAIL] 告警注解事实解析退化："
            f"告警 {len(alerts)} 条（下限 {MIN_ALERTS}）、双注解齐备 {annotated_total} 条"
            f"（下限 {MIN_ANNOTATED}）、带数字 summary {numeric_summaries} 条"
            f"（下限 {MIN_NUMERIC_SUMMARIES}）、数字断言 {numeric_claims_total} 处"
            f"（下限 {MIN_NUMERIC_CLAIMS}）、description 连续时长 {consecutive_total} 处"
            f"（下限 {MIN_CONSECUTIVE_CLAIMS}）、默认超时倍数 {ratio_total} 处"
            f"（下限 {MIN_TIMEOUT_RATIO_CLAIMS}）"
        )
        return 2

    print(
        "[OK] 告警注解里写死的阈值、窗口与时长与规则和配置一致："
        f"{len(alerts)} 条告警 / {annotated_total} 条双注解；"
        f"summary 数字断言 {numeric_summaries} 条 / {numeric_claims_total} 处；"
        f"description 连续时长 {consecutive_total} 处、默认超时倍数 {ratio_total} 处"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())