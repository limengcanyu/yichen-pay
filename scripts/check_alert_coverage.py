#!/usr/bin/env python3
"""告警规则、语义测试与运维文档的一致性自检（ADR 0140）。

只做**名字级覆盖**校验，不校验语义（语义归 `promtool test rules`）。四份文件由人工同步，
任何一处漏改都只能靠人眼发现，因此把「名字对齐」变成构建期硬约束：

1. `alerts.yml` 的每条 `alert` 必须在 `alerts_test.yml` / `alerts_test_long_for.yml` 里有
   `alertname` 断言；
2. 每条 `alert` 必须在 `docs/operations.md` 的告警处置表里有一行；
3. 每条 `record` 必须在 `docs/operations.md` 的记录规则表里有一行；
4. Grafana 面板引用的 `yichen:` 序列必须都是 `alerts.yml` 里的记录规则；
5. 反向：测试 / 文档 / 面板里出现 `alerts.yml` 没有的名字也报错——改名只改一半同样会漏。

不依赖第三方库，CI docs job 直接 `python3 scripts/check_alert_coverage.py`。

退出码：0 全部对齐；1 存在不一致（逐条列出）。
"""

from __future__ import annotations

import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
ALERTS = ROOT / "deploy/observability/alerts.yml"
TEST_FILES = [
    ROOT / "deploy/observability/alerts_test.yml",
    ROOT / "deploy/observability/alerts_test_long_for.yml",
]
OPERATIONS = ROOT / "docs/operations.md"
DASHBOARD = ROOT / "deploy/observability/grafana/dashboards/yichen-pay-overview.json"

ALERT_DEF = re.compile(r"^\s*-\s+alert:\s*(\S+)\s*$", re.MULTILINE)
RECORD_DEF = re.compile(r"^\s*-\s+record:\s*(\S+)\s*$", re.MULTILINE)
TEST_ASSERTION = re.compile(r"alertname:\s*\"?([A-Za-z][A-Za-z0-9_]*)\"?")
# 运维文档里的两张表：告警表用首字母大写的告警名，记录规则表用 yichen: 冒号命名
DOC_ALERT_ROW = re.compile(r"^\|\s*`(Yichen[A-Za-z0-9_]+)`\s*\|", re.MULTILINE)
DOC_RECORD_ROW = re.compile(r"^\|\s*`(yichen:[a-z0-9_:]+)`\s*\|", re.MULTILINE)
SERIES_REF = re.compile(r"yichen:[a-z0-9_:]+")


def read(path: Path) -> str:
    if not path.exists():
        sys.exit(f"[FAIL] 缺少文件：{path.relative_to(ROOT)}")
    return path.read_text(encoding="utf-8")


def defined_alerts() -> set[str]:
    return set(ALERT_DEF.findall(read(ALERTS)))


def defined_records() -> set[str]:
    return set(RECORD_DEF.findall(read(ALERTS)))


def tested_alerts() -> dict[str, str]:
    """返回 alertname -> 首次出现的测试文件（用于报错时指路）。"""
    found: dict[str, str] = {}
    for path in TEST_FILES:
        for name in TEST_ASSERTION.findall(read(path)):
            found.setdefault(name, path.name)
    return found


def dashboard_series() -> set[str]:
    """面板查询里引用的 yichen: 冒号序列（原始指标 yichen_xxx_total 不会被匹配）。"""
    raw = json.loads(read(DASHBOARD))
    refs: set[str] = set()
    stack = [raw]
    while stack:
        node = stack.pop()
        if isinstance(node, dict):
            for key, value in node.items():
                if key == "expr" and isinstance(value, str):
                    refs.update(SERIES_REF.findall(value))
                else:
                    stack.append(value)
        elif isinstance(node, list):
            stack.extend(node)
    return refs


def report(problems: list[str], alerts: set[str], records: set[str]) -> int:
    if not problems:
        print(
            f"[OK] {len(alerts)} 条告警 / {len(records)} 条记录规则："
            "语义测试、运维文档、面板引用全部对齐"
        )
        return 0
    print(f"[FAIL] {len(problems)} 处不一致：")
    for item in problems:
        print(f"  - {item}")
    return 1


def main() -> int:
    alerts = defined_alerts()
    records = defined_records()
    tests = tested_alerts()
    operations = read(OPERATIONS)
    doc_alerts = set(DOC_ALERT_ROW.findall(operations))
    doc_records = set(DOC_RECORD_ROW.findall(operations))
    panel = dashboard_series()

    problems: list[str] = []

    if not alerts:
        problems.append(f"{ALERTS.relative_to(ROOT)} 里没有解析到任何 alert（正则或文件结构变了？）")
    if not records:
        problems.append(f"{ALERTS.relative_to(ROOT)} 里没有解析到任何 record")

    for name in sorted(alerts - set(tests)):
        problems.append(f"缺语义测试：{name} 在 alerts.yml 有，测试文件里没有 alertname 断言")
    for name in sorted(set(tests) - alerts):
        problems.append(f"测试多余：{name} 出现在 {tests[name]}，alerts.yml 里没有这条告警")

    for name in sorted(alerts - doc_alerts):
        problems.append(f"缺文档：{name} 没有出现在 docs/operations.md 的告警处置表")
    for name in sorted(doc_alerts - alerts):
        problems.append(f"文档多余：{name} 在告警处置表里，alerts.yml 里没有这条告警")

    for name in sorted(records - doc_records):
        problems.append(f"缺文档：记录规则 {name} 没有出现在 docs/operations.md 的记录规则表")
    for name in sorted(doc_records - records):
        problems.append(f"文档多余：记录规则 {name} 在文档表里，alerts.yml 里没有这条规则")

    for series in sorted(panel - records):
        problems.append(f"面板引用不存在：Grafana 查询用到 {series}，它不是 alerts.yml 里的记录规则")

    return report(problems, alerts, records)


if __name__ == "__main__":
    sys.exit(main())
