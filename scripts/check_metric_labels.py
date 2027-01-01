#!/usr/bin/env python3
"""告警与面板用的 **label 名**必须真实注册在对应的指标上（ADR 0154）。

ADR 0141 守住了「指标名真实存在」。label 名没人看，而 PromQL 对不存在的 label 同样**不报错**：
`yichen_outbox_events{state="DEAD"}` 里代码注册的是 `status`，查询永远返回空集——告警不响、面板空白，
而构建全绿。反向也一样：把代码里的 `.tag("status", ...)` 改名成 `state`，面板与告警里的 `status="DEAD"`
不会让任何测试失败。

校验方式：按每个指标名收集它注册时用到的 tag 键（`.tag("k", ...)` / `.tags("k", v, "k2", v2)` 的
键位），然后要求 `alerts.yml` 与 Grafana 面板 expr 里：

- `metric{label="…"}` 的每个 label 都在**该指标**的 tag 集合里；
- `by / without / on / ignoring / group_left / group_right (...)` 里的每个 label 都在**同一表达式里
  本仓指标**的 tag 并集里。

`job` / `instance` 来自 Prometheus 抓取配置，`le` / `quantile` 由 histogram / summary 生成，
`__name__` 是保留标签——都不归本仓代码管，走白名单。

退出码：0 全部可溯源；1 存在注册不到的 label 名。
"""

from __future__ import annotations

import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "scripts"))
import observability_rule_files as obs_rules  # noqa: E402  规则文件清单的唯一来源（ADR 0240）
SOURCE_DIRS = [ROOT / "yichen-pay-app/src/main", ROOT / "yichen-pay-core/src/main"]
DASHBOARD = ROOT / "deploy/observability/grafana/dashboards/yichen-pay-overview.json"

METER_BUILDER = re.compile(
    r"\b(?:Counter|Gauge|Timer|DistributionSummary)\.builder\(\s*\"([A-Za-z0-9._]+)\""
)
TAG_CALL = re.compile(r"\.(?:tag|tags)\(")
# 带标签的 selector：名字里不含冒号（`yichen:lock_timeouts:10m` 是记录规则，不是指标）
SELECTOR = re.compile(r"\b([A-Za-z_][A-Za-z0-9_]*)\s*\{([^}]*)\}")
AGGREGATION = re.compile(r"\b(?:by|without|on|ignoring|group_left|group_right)\s*\(([^)]*)\)")
METRIC_REF = re.compile(r"\byichen_[a-z0-9_]+\b")
LABEL_KEY = re.compile(r"^\s*([A-Za-z_][A-Za-z0-9_]*)\s*(?:=~|!~|!=|=)")
TYPE_SUFFIXES = ("_total", "_created", "_sum", "_count", "_bucket", "_info", "_max", "_min")

# 抓取配置与 Prometheus 自己生成的标签，不归本仓代码管
SCRAPE_LABELS = {"job", "instance", "le", "quantile", "__name__"}

MIN_METRICS = 50
MIN_TAGGED = 3
MIN_SELECTORS = 3
MIN_AGGREGATIONS = 1


def normalize(name: str) -> str:
    """把带类型后缀的 Prometheus 名还原成 Micrometer 注册名的下划线形式（与 ADR 0141 同口径）。"""
    for suffix in TYPE_SUFFIXES:
        while name.endswith(suffix) and len(name) > len(suffix):
            name = name[: -len(suffix)]
    return name


def skip_literal(text: str, index: int) -> int:
    """跳过字符串字面量，返回其后的位置（处理转义）。"""
    quote = text[index]
    index += 1
    while index < len(text):
        if text[index] == "\\":
            index += 2
            continue
        if text[index] == quote:
            return index + 1
        index += 1
    return index


def balanced(text: str, index: int) -> tuple[str, int]:
    """`index` 指向左括号；返回括号内的内容与右括号之后的位置。"""
    depth = 0
    start = index + 1
    while index < len(text):
        char = text[index]
        if char in "\"'":
            index = skip_literal(text, index)
            continue
        if char in "([{":
            depth += 1
        elif char in ")]}":
            depth -= 1
            if depth == 0:
                return text[start:index], index + 1
        index += 1
    return text[start:], len(text)


def statement_tail(text: str, index: int) -> str:
    """从 builder 之后取到同一条语句的 `;`，避免把下一个指标的链算进来。"""
    depth = 0
    while index < len(text):
        char = text[index]
        if char in "\"'":
            index = skip_literal(text, index)
            continue
        if char in "([{":
            depth += 1
        elif char in ")]}":
            depth -= 1
        elif char == ";" and depth <= 0:
            return text[:index]
        index += 1
    return text


def split_top(text: str) -> list[str]:
    """按顶层逗号切分参数（跳过括号与字符串里的逗号）。"""
    parts: list[str] = []
    depth = 0
    current = ""
    index = 0
    while index < len(text):
        char = text[index]
        if char in "\"'":
            end = skip_literal(text, index)
            current += text[index:end]
            index = end
            continue
        if char in "([{":
            depth += 1
        elif char in ")]}":
            depth -= 1
        if char == "," and depth == 0:
            parts.append(current)
            current = ""
        else:
            current += char
        index += 1
    if current.strip():
        parts.append(current)
    return parts


def registered_tags() -> dict[str, set[str]]:
    """指标名（下划线形式）→ 注册时用到的 tag 键集合；同名多注册点取并集。"""
    tags: dict[str, set[str]] = {}
    for directory in SOURCE_DIRS:
        for path in sorted(directory.rglob("*.java")):
            text = path.read_text(encoding="utf-8")
            for match in METER_BUILDER.finditer(text):
                name = normalize(match.group(1).replace(".", "_"))
                bucket = tags.setdefault(name, set())
                tail_start = match.end()
                tail = statement_tail(text[tail_start:], 0)
                for call in TAG_CALL.finditer(tail):
                    args, _ = balanced(tail, call.end() - 1)
                    parts = split_top(args)
                    # Micrometer 的 tag(s) 是键值交替，偶数位是键
                    for key in parts[0::2]:
                        key = key.strip()
                        if len(key) >= 2 and key[0] == key[-1] == '"':
                            bucket.add(key[1:-1])
    return tags


def expressions() -> list[tuple[str, str]]:
    """返回 (位置, 表达式) 列表：alerts.yml 逐行，面板逐 expr。"""
    found: list[tuple[str, str]] = []
    for path in obs_rules.rule_files():
        for number, line in enumerate(path.read_text(encoding="utf-8").splitlines(), start=1):
            body = line.strip()
            if not body or body.startswith("#"):
                continue
            found.append((f"{path.name}:{number}", body))
    stack: list[object] = [json.loads(DASHBOARD.read_text(encoding="utf-8"))]
    while stack:
        node = stack.pop()
        if isinstance(node, dict):
            for key, value in node.items():
                if key == "expr" and isinstance(value, str):
                    found.append(("面板 expr", value))
                else:
                    stack.append(value)
        elif isinstance(node, list):
            stack.extend(node)
    return found


def labels_in(selector_body: str) -> list[str]:
    names: list[str] = []
    for part in split_top(selector_body):
        match = LABEL_KEY.match(part)
        if match:
            names.append(match.group(1))
    return names


def main() -> int:
    tags = registered_tags()
    if len(tags) < MIN_METRICS:
        sys.exit(f"[FAIL] 只解析到 {len(tags)} 个指标注册点（守卫 {MIN_METRICS}）：正则或目录结构变了？")
    tagged = {name: values for name, values in tags.items() if values}
    if len(tagged) < MIN_TAGGED:
        sys.exit(f"[FAIL] 只有 {len(tagged)} 个指标带 tag（守卫 {MIN_TAGGED}）：tag 解析可能失效")

    problems: list[str] = []
    selectors = 0
    aggregations = 0
    checked_labels = 0
    for where, expression in expressions():
        for match in SELECTOR.finditer(expression):
            raw_name, body = match.group(1), match.group(2)
            labels = labels_in(body)
            if not labels:
                continue
            name = normalize(raw_name)
            if name not in tags:
                # 不是本仓注册的指标（up 等）：指标名本身归 ADR 0141 管，这里不判 label
                continue
            selectors += 1
            for label in labels:
                checked_labels += 1
                if label in SCRAPE_LABELS:
                    continue
                if label not in tags[name]:
                    problems.append(
                        f"{where}：{raw_name}{{{label}=…}} 的 label `{label}` 不在该指标的注册 tag 里"
                        f"（已注册：{', '.join(sorted(tags[name])) or '无'}）"
                    )
        metrics = {normalize(item) for item in METRIC_REF.findall(expression)}
        known = metrics & set(tags)
        for match in AGGREGATION.finditer(expression):
            labels = [item for item in re.findall(r"[A-Za-z_][A-Za-z0-9_]*", match.group(1))]
            if not labels:
                continue
            aggregations += 1
            allowed = set().union(*(tags[name] for name in known)) if known else set()
            for label in labels:
                checked_labels += 1
                if label in SCRAPE_LABELS or label in allowed:
                    continue
                problems.append(
                    f"{where}：聚合 {match.group(0)} 里的 `{label}` 不在本表达式的指标 tag 里"
                    f"（{'/'.join(sorted(known)) or '无本仓指标'} 的 tag：{', '.join(sorted(allowed)) or '无'}）"
                )

    if selectors < MIN_SELECTORS:
        sys.exit(f"[FAIL] 只解析到 {selectors} 个带标签的 selector（守卫 {MIN_SELECTORS}）：解析器可能退化")
    if aggregations < MIN_AGGREGATIONS:
        sys.exit(f"[FAIL] 只解析到 {aggregations} 个聚合子句（守卫 {MIN_AGGREGATIONS}）：解析器可能退化")

    if problems:
        print(f"[FAIL] {len(problems)} 处 label 名在注册点里找不到：")
        for item in problems:
            print(f"  - {item}")
        print("\n在 Java 侧确认 tag 键：grep -rn '\\.tags\\?(' yichen-pay-app/src/main/java | grep -i metrics")
        return 1

    print(
        f"[OK] {len(tagged)} 个带 tag 的指标：规则文件与面板的 {selectors} 个带标签 selector、"
        f"{aggregations} 个聚合子句共 {checked_labels} 个 label 引用全部可溯源"
        f"（抓取标签 {'/'.join(sorted(SCRAPE_LABELS))} 走白名单）"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
