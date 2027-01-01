#!/usr/bin/env python3
"""告警与面板引用的指标名必须真实存在（ADR 0141）。

PromQL 对不存在的指标**不报错**，只是返回空集：告警永远不响、面板永远空白。所以指标在 Java 侧
改名或删除后，`alerts.yml` 与 Grafana 面板里的旧名字不会让任何构建失败——这比误报更难发现，
与 ADR 0139 记的 `A > B` 返回空集是同一类问题。

校验方式：扫源码里的 `Counter.builder("yichen.x.y")` / `Gauge.builder(...)` 拿到注册点，按
Micrometer → Prometheus 的命名规则展开（点转下划线，Counter 暴露 `_total` / `_created`，Timer 与
DistributionSummary 暴露 `_count` / `_sum` / `_bucket`），再要求 `alerts.yml` 与面板 JSON 里出现的
每个 `yichen_*` 标识符都能归一化到一个真实注册点。

反向不查：注册了但没被告警/面板引用的指标是正常的（大多数指标只给排障看）。

不依赖第三方库。退出码：0 全部可溯源；1 存在引用不到注册点的指标名。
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

# 引用侧也要有下限：注册侧为空会红（见 main），但「两侧引用都扫到 0 条」会让 problems 恒空——
# 「67 个注册指标：alerts.yml 的 0 个、面板的 0 个引用全部可溯源」是空真，不是通过（ADR 0165）。
# 下限取真实值（17 / 9）的量级留白，不取精确值：真实值随指标增减变化，精确值会让守卫自己失效。
MIN_ALERT_REFS = 12
MIN_DASHBOARD_REFS = 5

METER_BUILDER = re.compile(
    r"\b(?:Counter|Gauge|Timer|DistributionSummary)\.builder\(\s*\"([A-Za-z0-9._]+)\"", re.DOTALL
)
# 只认 `yichen_` 前缀的标识符：PromQL 里其他名字（up、scrape_duration_seconds 等）不归本仓
METRIC_REF = re.compile(r"\byichen_[a-z0-9_]+\b")
# Prometheus 客户端对各类型追加的后缀，归一化时反复剥离
TYPE_SUFFIXES = ("_total", "_created", "_sum", "_count", "_bucket", "_info", "_max", "_min")


def normalize(name: str) -> str:
    """把带类型后缀的 Prometheus 名还原成 Micrometer 注册名的下划线形式。"""
    for suffix in TYPE_SUFFIXES:
        while name.endswith(suffix) and len(name) > len(suffix):
            name = name[: -len(suffix)]
    return name


def registered_metrics() -> dict[str, str]:
    """返回 归一化名 -> 注册处「文件:行」，用于报错时指出撞了哪个注册点。"""
    found: dict[str, str] = {}
    for directory in SOURCE_DIRS:
        for path in sorted(directory.rglob("*.java")):
            text = path.read_text(encoding="utf-8")
            for match in METER_BUILDER.finditer(text):
                line = text.count("\n", 0, match.start()) + 1
                found.setdefault(normalize(match.group(1).replace(".", "_")), f"{path.relative_to(ROOT)}:{line}")
    return found


def yaml_metrics() -> dict[str, str]:
    hits: dict[str, str] = {}
    for path in obs_rules.rule_files():
        for number, line in enumerate(path.read_text(encoding="utf-8").splitlines(), start=1):
            if line.lstrip().startswith("#"):
                continue
            for name in METRIC_REF.findall(line):
                hits.setdefault(name, f"{path.name}:{number}")
    return hits


def dashboard_metrics() -> dict[str, str]:
    """只扫 expr：面板的标题、描述里提到指标名不代表它被查询。"""
    hits: dict[str, str] = {}
    stack: list[object] = [json.loads(DASHBOARD.read_text(encoding="utf-8"))]
    while stack:
        node = stack.pop()
        if isinstance(node, dict):
            for key, value in node.items():
                if key == "expr" and isinstance(value, str):
                    for name in METRIC_REF.findall(value):
                        hits.setdefault(name, "expr")
                else:
                    stack.append(value)
        elif isinstance(node, list):
            stack.extend(node)
    return hits


def main() -> int:
    registered = registered_metrics()
    if not registered:
        sys.exit("[FAIL] 源码里没有解析到任何指标注册点（正则或目录结构变了？）")

    alerts = yaml_metrics()
    dashboard = dashboard_metrics()
    # 引用侧下限：空真守卫，见文件头 MIN_ALERT_REFS 的说明（ADR 0165）
    if len(alerts) < MIN_ALERT_REFS:
        sys.exit(
            f"[FAIL] 告警规则文件里只扫到 {len(alerts)} 个 `yichen_*` 引用（下限 {MIN_ALERT_REFS}）——"
            "要么告警被删空，要么 expr 换了写法导致正则没咬住；先确认是哪种，再谈可溯源"
        )
    if len(dashboard) < MIN_DASHBOARD_REFS:
        sys.exit(
            f"[FAIL] 面板 expr 里只扫到 {len(dashboard)} 个 `yichen_*` 引用（下限 {MIN_DASHBOARD_REFS}）——"
            "要么面板被删，要么查询挪出了 `expr` 字段；0 条时「全部可溯源」是空真"
        )

    problems: list[str] = []
    for name, line in sorted(alerts.items(), key=lambda item: item[1]):
        if normalize(name) not in registered:
            problems.append(
                f"{line} 引用的 {name} 找不到注册点"
                f"（归一化为 {normalize(name)}，源码里没有这个指标）"
            )
    for name in sorted(dashboard):
        if normalize(name) not in registered:
            problems.append(f"面板 expr 引用的 {name} 找不到注册点（归一化为 {normalize(name)}）")

    if problems:
        print(f"[FAIL] {len(problems)} 处指标名引用不到注册点：")
        for item in problems:
            print(f"  - {item}")
        print("\n在 Java 侧确认名字：grep -rn 'Counter.builder(\"yichen' yichen-pay-app/src/main")
        return 1

    print(
        f"[OK] {len(registered)} 个注册指标："
        f"规则文件的 {len(alerts)} 个、面板的 {len(dashboard)} 个引用全部可溯源"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
