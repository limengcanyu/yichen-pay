#!/usr/bin/env python3
"""Grafana 面板里手写的数字、图例与引用必须对得上单一来源（ADR 0215）。

面板 JSON 里除了查询表达式，还有一层手写的第二事实：标题里的计数与窗口、阈值配色、图例模板、
文档与告警里引用的面板名、以及面板自身结构。任何一处写错都不会让构建失败，Grafana 照常加载、
照常画曲线——看上去一切正常：

  - 标题「应装 14」不跟着 `@Scheduled` 方法数走；
  - 标题「10 分钟增量」与查询窗口 `[10m]` / 记录规则里的 `[10m]` 不一致；
  - 阈值记录规则 `vector(20)` 改了，面板 `fieldConfig.thresholds` 的红线还停在 20，或颜色反了；
  - `legendFormat: {{status}}` 的 label 改名后图例变空，却没人发现；
  - `docs/operations.md` / 告警注释里让人「看面板『…』」，面板标题改了按名字找不到；
  - 重复 panel id / 重复 title / 重叠格子 / 空 expr 的 target。

判定七段：

  R1 标题计数：标题里的「应装 N」== 源码 `@Scheduled` 方法数（去注释）；「N 分钟/小时增量」==
     该面板所有 target 的查询窗口（直接写 expr 的和展开记录规则后的），且至少有一个窗口。
  R2 阈值上色：有非 null 数字阈值步骤的面板，必须按序列名唯一关联到一条告警：
       a) 告警 `> scalar(记录规则)`：记录规则形如 `vector(N)`、面板 target 画了该记录规则、
          数字阈值 == N 且颜色 red；
       b) 告警 `> N` / `== N`：数字阈值 == N+1（整数计数第一个成立的取值），`>` 要求 red、
          `==` 要求 green；
     多个数字阈值步骤或关联到多条告警直接判红。
  R3 图例模板：`legendFormat` 里的 `{{label}}` 必须在该 target 查询结果可用的标签集里：
      先展开记录规则；有 `by (...)` 只保留列出的标签，有 `without (...)` 从注册 tag 里减；
      否则取本仓指标注册 tag 并集 + 抓取标签白名单（与 ADR 0154 同口径，复用其 tag 解析）。
  R4 面板名引用：`docs/operations.md` / `alerts.yml` / `README.md` 里 `面板「…」` 的标题必须
      精确命中一个真实面板标题（标题两两不同）。
  R5 文档阈值上色：「面板上色的 N」的 N 必须出现在面板数字阈值集合里。
  R6 面板结构：id / title 唯一且非空、每个 panel 有 datasource.uid 与至少一个 target、
     同 panel 的 target refId 唯一且 expr 非空、gridPos 宽高为正且任意两块不重叠。
  R7 自证下限（ADR 0165）：面板 ≥ 10、`@Scheduled` 方法 ≥ 12、告警规则 ≥ 10、数字阈值面板 ≥ 2、
     带占位符的 legendFormat target ≥ 4、面板名引用 ≥ 3、阈值上色文档句 ≥ 1；
     面板 / 源码 / 告警解析不到下限退出码 2，业务不一致退出码 1。

只读脚本，不修改任何文件。第 58 个脚本 `check_dashboard_facts.py`，CI 在 docs job 里运行。
退出码：0 全部一致；1 存在不一致；2 解析退化。
"""

from __future__ import annotations

import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "scripts"))
import check_metric_labels as metric_labels  # noqa: E402  tag 解析的单一来源（ADR 0154）
import observability_rule_files as obs_rules  # noqa: E402  规则文件清单的唯一来源（ADR 0240）

DASHBOARD = ROOT / "deploy/observability/grafana/dashboards/yichen-pay-overview.json"
OPS_DOC = ROOT / "docs/operations.md"
README = ROOT / "README.md"
APP_JAVA = ROOT / "yichen-pay-app/src/main/java"

MIN_PANELS = 10
MIN_SCHEDULED = 12
MIN_ALERT_RULES = 10
MIN_THRESHOLD_PANELS = 2
MIN_LEGEND_TARGETS = 4
MIN_PANEL_REFS = 3
MIN_DOC_THRESHOLD_REFS = 1

RECORD_DEF = re.compile(r"^\s*-\s*record:\s*(\S+)\s*$")
ALERT_DEF = re.compile(r"^\s*-\s+alert:\s*(\S+)\s*$")
EXPR_LINE = re.compile(r"^\s+expr:\s*(.*?)\s*$")
RECORD_NAME = re.compile(r"\byichen:[a-z0-9_:]+\b")
SERIES_TOKEN = re.compile(r"\b(?:yichen_[a-z0-9_]+|yichen:[a-z0-9_:]+|up)\b")
WINDOW = re.compile(r"\[(\d+)([smhd])\]")
INSTALLED_TITLE = re.compile(r"应装\s*(\d+)")
WINDOW_TITLE = re.compile(r"（\s*(\d+)\s*(分钟|小时)\s*增量\s*）")
SCALAR_CMP = re.compile(r">\s*scalar\(\s*([A-Za-z_][A-Za-z0-9_:]*)\s*\)")
VECTOR_RECORD = re.compile(r"^\s*vector\(\s*(-?\d+(?:\.\d+)?)\s*\)\s*$")
NUMERIC_CMP = re.compile(r"(==|>=|<=|>|<)\s*(-?\d+(?:\.\d+)?)")
BY_CLAUSE = re.compile(r"\bby\s*\(([^)]*)\)")
WITHOUT_CLAUSE = re.compile(r"\bwithout\s*\(([^)]*)\)")
LEGEND_PLACEHOLDER = re.compile(r"\{\{\s*([A-Za-z_][A-Za-z0-9_]*)\s*\}\}")
PANEL_REF = re.compile(r"面板「([^」]+)」")
PANEL_COLOR_CLAIM = re.compile(r"面板上色的\s*(-?\d+(?:\.\d+)?)")
SCHEDULED_ANNOTATION = re.compile(r"@Scheduled\b")


def strip_comments(source: str) -> str:
    source = re.sub(r"/\*.*?\*/", "", source, flags=re.DOTALL)
    return re.sub(r"//[^\n]*", "", source)


def scheduled_methods() -> int:
    total = 0
    for java in sorted(APP_JAVA.rglob("*.java")):
        total += len(SCHEDULED_ANNOTATION.findall(strip_comments(java.read_text(encoding="utf-8"))))
    return total


def parse_rules() -> tuple[dict[str, str], list[tuple[str, str]], list[str]]:
    """从 alerts.yml 提取记录规则与告警规则的 (名字, expr)。只认单行 expr。"""
    records: dict[str, str] = {}
    alerts: list[tuple[str, str]] = []
    missing: list[str] = []
    current_kind = ""
    current_name = ""
    current_expr: str | None = None

    def flush() -> None:
        nonlocal current_kind, current_name, current_expr
        if not current_kind:
            return
        if current_expr is None:
            missing.append(f"{current_kind} {current_name}")
        elif current_kind == "record":
            records[current_name] = current_expr
        else:
            alerts.append((current_name, current_expr))
        current_kind = current_name = ""
        current_expr = None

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
    flush()
    return records, alerts, missing


def resolve_records(expression: str, records: dict[str, str], depth: int = 0) -> str:
    """把表达式里的记录规则名递归展开（最多 5 层）。"""
    if depth > 5:
        return expression

    def replace(match: re.Match[str]) -> str:
        name = match.group(0)
        if name not in records:
            return name
        return f"({resolve_records(records[name], records, depth + 1)})"

    return RECORD_NAME.sub(replace, expression)


def series_tokens(expression: str) -> set[str]:
    return set(SERIES_TOKEN.findall(expression))


def windows_in(expression: str, records: dict[str, str]) -> set[str]:
    resolved = resolve_records(expression, records)
    return {f"{amount}{unit}" for amount, unit in WINDOW.findall(expression + " " + resolved)}


def numeric_steps(panel: dict) -> list[tuple[float, str]]:
    defaults = (panel.get("fieldConfig") or {}).get("defaults") or {}
    thresholds = defaults.get("thresholds") or {}
    steps: list[tuple[float, str]] = []
    for step in thresholds.get("steps") or []:
        value = step.get("value")
        if value is None:
            continue
        steps.append((float(value), str(step.get("color", ""))))
    return steps


def expected_threshold(
    alert_name: str,
    alert_expr: str,
    panel_tokens: set[str],
    records: dict[str, str],
) -> tuple[float | None, str, str]:
    """返回 (期望阈值, 期望颜色, 说明) 或 (None, '', 错误原因)。"""
    scalar = SCALAR_CMP.search(alert_expr)
    if scalar:
        record = scalar.group(1)
        if record not in records:
            return None, "", f"告警 {alert_name} 引用的阈值记录规则 `{record}` 没有定义"
        vector = VECTOR_RECORD.match(records[record])
        if not vector:
            return None, "", f"阈值记录规则 `{record}` 的 expr 不是 vector(N) 形态：{records[record]!r}"
        if record not in panel_tokens:
            return None, "", f"面板 target 没有画阈值记录规则 `{record}`，阈值配色无对应来源"
        value = float(vector.group(1))
        return value, "red", f"阈值记录规则 `{record}` 的 vector({vector.group(1)})"

    comparisons = NUMERIC_CMP.findall(alert_expr)
    if len(comparisons) != 1:
        return None, "", (
            f"告警 {alert_name} 的 expr 里有 {len(comparisons)} 个数值比较，无法自动判定上色阈值"
            "（需要人裁决并扩展脚本）"
        )
    op, raw = comparisons[0]
    if op == ">":
        color = "red"
    elif op == "==":
        color = "green"
    else:
        return None, "", f"告警 {alert_name} 的比较符 `{op}` 不在支持范围（只支持 `>` / `==`）"
    value = float(raw) + 1
    return value, color, f"告警 {alert_name} 的边界 `{op} {raw}` → 上色阈值 {value:g}"


def available_labels(expression: str, records: dict[str, str], tags: dict[str, set[str]]) -> set[str]:
    resolved = resolve_records(expression, records)
    metrics = {metric_labels.normalize(item) for item in metric_labels.METRIC_REF.findall(resolved)}
    known = metrics & set(tags)
    base: set[str] = set()
    for name in known:
        base |= tags[name]
    bys = BY_CLAUSE.findall(resolved)
    withouts = WITHOUT_CLAUSE.findall(resolved)
    if bys:
        allowed: set[str] = set()
        for clause in bys:
            allowed |= set(re.findall(r"[A-Za-z_][A-Za-z0-9_]*", clause))
        return allowed
    allowed = base | set(metric_labels.SCRAPE_LABELS)
    for clause in withouts:
        allowed -= set(re.findall(r"[A-Za-z_][A-Za-z0-9_]*", clause))
    return allowed


def fmt(value: float) -> str:
    return f"{value:g}"


def main() -> int:
    dashboard = json.loads(DASHBOARD.read_text(encoding="utf-8"))
    panels: list[dict] = dashboard.get("panels") or []
    if len(panels) < MIN_PANELS:
        print(f"[FAIL] 面板 JSON 只解析到 {len(panels)} 块面板（下限 {MIN_PANELS}）——结构被改坏或换了字段？")
        return 2

    scheduled = scheduled_methods()
    if scheduled < MIN_SCHEDULED:
        print(f"[FAIL] 源码里只解析到 {scheduled} 个 `@Scheduled` 方法（下限 {MIN_SCHEDULED}）——扫描失效？")
        return 2

    records, alerts, missing = parse_rules()
    if missing or len(alerts) < MIN_ALERT_RULES:
        print(
            f"[FAIL] alerts.yml 解析异常：规则 {len(alerts)} 条（下限 {MIN_ALERT_RULES}）、"
            f"缺 expr 的规则 {missing or '无'}"
        )
        return 2

    tags = metric_labels.registered_tags()
    if not tags:
        print("[FAIL] 源码里没有解析到任何指标注册 tag（check_metric_labels 失效）")
        return 2

    problems: list[str] = []
    title_counts: dict[str, int] = {}
    id_counts: dict[object, int] = {}
    all_threshold_values: set[float] = set()
    threshold_panels = 0
    legend_targets = 0
    legend_placeholders = 0

    # R6 结构（先做，后续标题与引用依赖唯一 title）
    for index, panel in enumerate(panels):
        title = panel.get("title")
        if not isinstance(title, str) or not title.strip():
            problems.append(f"第 {index + 1} 块面板没有非空 title（Grafana 里显示为空白块）")
            title = f"<无标题#{index + 1}>"
        else:
            title_counts[title] = title_counts.get(title, 0) + 1
            if title_counts[title] == 2:
                problems.append(f"面板标题重复：`{title}`——文档或告警引用无法确定指哪一块")
        panel_id = panel.get("id")
        if panel_id is None:
            problems.append(f"面板「{title}」没有 id")
        else:
            id_counts[panel_id] = id_counts.get(panel_id, 0) + 1
            if id_counts[panel_id] == 2:
                problems.append(f"panel id 重复：`{panel_id}`——Grafana 里会互相覆盖")
        ds_uid = (panel.get("datasource") or {}).get("uid")
        if not ds_uid:
            problems.append(f"面板「{title}」没有 datasource.uid（打开报 Datasource not found）")
        grid = panel.get("gridPos") or {}
        for key in ("x", "y", "w", "h"):
            if not isinstance(grid.get(key), (int, float)):
                problems.append(f"面板「{title}」的 gridPos 缺少数值字段 `{key}`")
                break
        else:
            if grid["w"] <= 0 or grid["h"] <= 0 or grid["x"] < 0 or grid["y"] < 0:
                problems.append(f"面板「{title}」的 gridPos 非法：{grid}")
        targets = panel.get("targets") or []
        if not targets:
            problems.append(f"面板「{title}」没有任何 target（永远空线）")
        ref_ids: set[str] = set()
        for target in targets:
            ref_id = target.get("refId")
            expr = target.get("expr")
            if not ref_id:
                problems.append(f"面板「{title}」有 target 缺 refId")
            elif ref_id in ref_ids:
                problems.append(f"面板「{title}」的 target refId 重复：`{ref_id}`")
            else:
                ref_ids.add(ref_id)
            if not isinstance(expr, str) or not expr.strip():
                problems.append(f"面板「{title}」的 target `{ref_id or '?'}` 没有 expr")

    # 格子两两不重叠
    for i, first in enumerate(panels):
        a = first.get("gridPos") or {}
        if not all(isinstance(a.get(k), (int, float)) for k in ("x", "y", "w", "h")):
            continue
        for second in panels[i + 1 :]:
            b = second.get("gridPos") or {}
            if not all(isinstance(b.get(k), (int, float)) for k in ("x", "y", "w", "h")):
                continue
            overlap_x = min(a["x"] + a["w"], b["x"] + b["w"]) - max(a["x"], b["x"])
            overlap_y = min(a["y"] + a["h"], b["y"] + b["h"]) - max(a["y"], b["y"])
            if overlap_x > 0 and overlap_y > 0:
                problems.append(
                    f"面板「{first.get('title')}」与「{second.get('title')}」的 gridPos 重叠"
                    f"（{overlap_x}×{overlap_y} 格）——其中一块会被压在下面"
                )

    # R1 标题计数 + R2 阈值 + R3 图例
    for panel in panels:
        title = str(panel.get("title") or "")
        targets = panel.get("targets") or []

        for claimed in INSTALLED_TITLE.findall(title):
            if int(claimed) != scheduled:
                problems.append(
                    f"面板「{title}」标题写「应装 {claimed}」，但源码里有 {scheduled} 个 `@Scheduled` 方法"
                )

        window_claims = WINDOW_TITLE.findall(title)
        for amount, unit in window_claims:
            expected = f"{amount}{'m' if unit == '分钟' else 'h'}"
            found: set[str] = set()
            for target in targets:
                expr = target.get("expr")
                if isinstance(expr, str) and expr.strip():
                    found |= windows_in(expr, records)
            if not found:
                problems.append(f"面板「{title}」标题写「{amount} {unit}增量」，但 target 里没有查询窗口")
            elif found != {expected}:
                problems.append(
                    f"面板「{title}」标题窗口写 `{expected}`，查询窗口却是 {sorted(found)}"
                )

        steps = numeric_steps(panel)
        if steps:
            threshold_panels += 1
            for value, _ in steps:
                all_threshold_values.add(value)
            panel_tokens: set[str] = set()
            for target in targets:
                expr = target.get("expr")
                if isinstance(expr, str):
                    panel_tokens |= series_tokens(expr)
            linked = [name for name, expr in alerts if series_tokens(expr) & panel_tokens]
            if len(linked) != 1:
                problems.append(
                    f"面板「{title}」有数字阈值 {[fmt(v) for v, _ in steps]}，"
                    f"但按序列名关联到 {len(linked)} 条告警（{'/'.join(linked) or '无'}）——无法确认阈值来源"
                )
            elif len(steps) != 1:
                problems.append(
                    f"面板「{title}」有 {len(steps)} 个数字阈值步骤（{[(fmt(v), c) for v, c in steps]}），"
                    "只支持一个红/绿边界"
                )
            else:
                alert_name = linked[0]
                alert_expr = dict(alerts)[alert_name]
                expected_value, expected_color, detail = expected_threshold(
                    alert_name, alert_expr, panel_tokens, records
                )
                value, color = steps[0]
                if expected_value is None:
                    problems.append(f"面板「{title}」{detail}")
                else:
                    if abs(value - expected_value) > 1e-9:
                        problems.append(
                            f"面板「{title}」数字阈值写 {fmt(value)}，{detail}（应为 {fmt(expected_value)}）"
                        )
                    if color != expected_color:
                        problems.append(
                            f"面板「{title}」阈值 {fmt(value)} 的颜色是 `{color}`，应为 `{expected_color}`（{detail}）"
                        )

        for target in targets:
            legend = target.get("legendFormat")
            if not isinstance(legend, str):
                continue
            placeholders = LEGEND_PLACEHOLDER.findall(legend)
            if not placeholders:
                continue
            legend_targets += 1
            legend_placeholders += len(placeholders)
            expr = target.get("expr")
            if not isinstance(expr, str) or not expr.strip():
                continue
            allowed = available_labels(expr, records, tags)
            for name in placeholders:
                if name not in allowed:
                    problems.append(
                        f"面板「{title}」target `{target.get('refId', '?')}` 的 legendFormat "
                        f"引用 `{{{{{name}}}}}`，但该查询结果可用标签只有 "
                        f"{sorted(allowed)}——图例会渲染成空/缺失"
                    )

    # R4 面板名引用
    titles = set(title_counts)
    ref_count = 0
    for path in (OPS_DOC, *obs_rules.rule_files(), README):
        if not path.exists():
            continue
        for lineno, line in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
            for name in PANEL_REF.findall(line):
                ref_count += 1
                if name not in titles:
                    problems.append(
                        f"{path.relative_to(ROOT)}:{lineno} 引用面板「{name}」，面板 JSON 里没有这个标题"
                    )

    # R5 文档里写死的阈值上色数
    doc_claims = PANEL_COLOR_CLAIM.findall(OPS_DOC.read_text(encoding="utf-8"))
    for raw in doc_claims:
        value = float(raw)
        if value not in all_threshold_values:
            problems.append(
                f"docs/operations.md 写「面板上色的 {raw}」，但面板的数字阈值集合是 "
                f"{sorted(fmt(v) for v in all_threshold_values)}——文档跟着阈值漂了"
            )

    if problems:
        print(f"[FAIL] {len(problems)} 处面板手写事实对不上单一来源：")
        for item in problems:
            print(f"  - {item}")
        print("\n面板 JSON：deploy/observability/grafana/dashboards/yichen-pay-overview.json")
        print("告警规则：deploy/observability/alerts*.yml；文档：docs/operations.md")
        return 1

    floors = [
        (threshold_panels, MIN_THRESHOLD_PANELS, "带数字阈值的面板"),
        (legend_targets, MIN_LEGEND_TARGETS, "带 {{label}} 占位符的 legendFormat target"),
        (ref_count, MIN_PANEL_REFS, "文档/告警里的面板名引用"),
        (len(doc_claims), MIN_DOC_THRESHOLD_REFS, "文档里的阈值上色句"),
    ]
    for actual, minimum, what in floors:
        if actual < minimum:
            print(f"[FAIL] 只解析到 {actual} 个{what}（下限 {minimum}）——解析器退化或内容被搬走，不能当成 OK")
            return 2

    title_claims = sum(
        1 for panel in panels for _ in INSTALLED_TITLE.findall(str(panel.get("title") or ""))
    ) + sum(
        1 for panel in panels for _ in WINDOW_TITLE.findall(str(panel.get("title") or ""))
    )
    print(
        f"[OK] 面板手写事实与单一来源一致：{len(panels)} 块面板 / {scheduled} 个 `@Scheduled` 方法；"
        f"{title_claims} 处标题数字、{threshold_panels} 块面板的数字阈值与配色、"
        f"{legend_targets} 个 target 的 {legend_placeholders} 个图例占位符、"
        f"{ref_count} 处面板名引用、{len(doc_claims)} 处文档阈值上色句全部一致；"
        f"面板 id/标题唯一、无重叠格子"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())