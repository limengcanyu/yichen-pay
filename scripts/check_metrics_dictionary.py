#!/usr/bin/env python3
"""运维文档的指标字典必须覆盖全部注册指标、类型列与注册类型一致、且不残留已删指标（ADR 0214）。

ADR 0141 / 0154 / 0213 守的都是「字典/alerts/面板里写出来的东西能不能溯源到代码」——引用侧
（往外写的）有守卫了，**字典本身是不是一份完整镜像**没人看：

  * **漏列**：代码里注册了、运维文档的指标表里没有这一行。实测首跑缺 **9 个**：`past_due_*`
    5 个（ADR 0039 的逾期宽限收口）、`yichen_payments_late_callbacks`（ADR 0083 关单后迟到的成功
    通知）、`yichen_payments_recover_enabled` 与 `yichen_billing_charge_unknown_enabled`（两条告警
    的启用门，告警描述里让人看它、指标字典里却查不到）、`yichen_scheduled_enabled`（ADR 0210
    的启用矩阵，正文只以 prose 提过、没有带类型的一行）。运维照字典查，查不到就会以为「没这个指标」；
  * **类型列写错**（Counter 写成 Gauge 或反过来）：`rate()` / `increase()` 对 Gauge 用、或对 Counter
    直接取瞬时值，得数看着像样的错；
  * **残留旧名**：指标改名或删除后字典里的旧行没人删，照它查永远是空集（与 ADR 0141 同族）。

与 ADR 0201 对配置参考表做的事情同形（「配置参考表必须列出每个 `yichen.*` 键」），这一期补的是
观测侧的对偶：指标表 ↔ 注册点双向。

校验口径：

  * **注册侧**：`yichen-pay-app` / `yichen-pay-core` 源码里 `Counter/Gauge/Timer/DistributionSummary
    .builder("yichen.x.y")`，按 Micrometer → Prometheus 命名归一化（`.` 转 `_`、剥 `_total` 等后缀），
    同一指标若被注册成两种类型直接报错；
  * **文档侧**：`docs/operations.md` 里首列是反引号包住的 `yichen_...`、次列以类型词开头的表格行，
    从 `{...}` 前取指标名、次列取类型（`Counter（label ...）` 这类括号注记只取首词）；
  * **R1 覆盖**：每个注册指标在指标表里至少有一行（多行同指标属正常：支付按 `result` 逐值分行）；
  * **R2 类型**：每一行的类型词必须等于注册点的 builder 类型；
  * **R3 反方向**：每一行归一化后必须命中注册点，否则是改名/删除后的残留旧行；
  * **R4 命名**：Counter 行必须以 `_total` 结尾，Gauge 行不得以 `_total` 结尾（Prometheus 约定，
    抄进 PromQL 时全靠它决定能不能用 `rate()`）；
  * **自证下限**（ADR 0165）：注册指标 ≥ 60（实测 71）、指标表行 ≥ 55（实测 71）、被覆盖的
    注册指标 ≥ 60；注册侧一侧解析不到下限直接退出码 2。

只读脚本，不修改任何文件。第 57 个脚本 `check_metrics_dictionary.py`，CI 在 docs job 里运行
（紧挨 check_metric_label_values.py）。

退出码：0 字典与注册点双向一致；1 存在漏列 / 类型错 / 残留旧行 / 命名不合约定；2 解析退化。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SOURCE_DIRS = [ROOT / "yichen-pay-app/src/main", ROOT / "yichen-pay-core/src/main"]
DOC = ROOT / "docs/operations.md"

BUILDER = re.compile(r"\b(Counter|Gauge|Timer|DistributionSummary)\.builder\(\s*\"([A-Za-z0-9._]+)\"")
DESCRIPTION = re.compile(r"\.description\(\s*\"([^\"]*)\"")
# 首列是反引号包住的指标名（`{...}` 里可能含 `|`，一律不进切分），次列是类型词
ROW = re.compile(r"^\|\s*`(yichen_[a-z0-9_]+)(?:\{[^`]*\})?`\s*\|\s*([A-Za-z]+)")
TYPE_SUFFIXES = ("_total", "_created", "_sum", "_count", "_bucket", "_info", "_max", "_min")

MIN_METRICS = 60
MIN_ROWS = 55
MIN_COVERED = 60


def normalize(name: str) -> str:
    """把带类型后缀的 Prometheus 名还原成 Micrometer 注册名的下划线形式（与 ADR 0141 / 0154 同口径）。"""
    for suffix in TYPE_SUFFIXES:
        while name.endswith(suffix) and len(name) > len(suffix):
            name = name[: -len(suffix)]
    return name


def registered() -> tuple[dict[str, tuple[str, str, str]], list[str]]:
    """返回 归一化名 -> (builder 类型, 注册处, description) 与同名异型冲突列表。"""
    found: dict[str, tuple[str, str, str]] = {}
    conflicts: list[str] = []
    for directory in SOURCE_DIRS:
        for path in sorted(directory.rglob("*.java")):
            text = path.read_text(encoding="utf-8")
            for match in BUILDER.finditer(text):
                kind, raw = match.group(1), match.group(2)
                name = normalize(raw.replace(".", "_"))
                line = text.count("\n", 0, match.start()) + 1
                where = f"{path.relative_to(ROOT)}:{line}"
                desc = DESCRIPTION.search(text, match.end(), match.end() + 400)
                description = desc.group(1) if desc else ""
                if name in found and found[name][0] != kind:
                    conflicts.append(
                        f"{raw} 在 {where} 注册为 {kind}，但 {found[name][1]} 注册为 {found[name][0]}"
                    )
                    continue
                found.setdefault(name, (kind, where, description))
    return found, conflicts


def documented() -> list[tuple[int, str, str, str]]:
    """返回 (行号, 文档里的指标名, 归一化名, 类型词)。"""
    rows: list[tuple[int, str, str, str]] = []
    for number, line in enumerate(DOC.read_text(encoding="utf-8").splitlines(), start=1):
        match = ROW.match(line)
        if match:
            raw, kind = match.group(1), match.group(2)
            rows.append((number, raw, normalize(raw), kind))
    return rows


def main() -> int:
    regs, conflicts = registered()
    if len(regs) < MIN_METRICS:
        print(f"[FAIL] 只解析到 {len(regs)} 个注册指标（下限 {MIN_METRICS}）：正则或目录结构变了？")
        return 2

    problems: list[str] = list(conflicts)
    rows = documented()

    covered = {norm for _, _, norm, _ in rows}
    for name in sorted(set(regs) - covered):
        kind, where, description = regs[name]
        suggested = f"{name}_total" if kind == "Counter" else name
        problems.append(
            f"operations.md 的指标表缺一行：`{suggested}` | {kind} | {description or '…'}"
            f"（注册处 {where}）"
        )

    for number, raw, norm, kind in rows:
        if norm not in regs:
            problems.append(
                f"operations.md:{number}：`{raw}` 找不到注册点——指标改名或删除后残留的旧行？"
            )
            continue
        registered_kind, where, _ = regs[norm]
        if kind != registered_kind:
            problems.append(
                f"operations.md:{number}：`{raw}` 类型写的是 {kind}，注册处是 {registered_kind}（{where}）"
            )
        if kind == "Counter" and not raw.endswith("_total"):
            problems.append(f"operations.md:{number}：Counter `{raw}` 按约定应以 `_total` 结尾")
        if kind == "Gauge" and raw.endswith("_total"):
            problems.append(f"operations.md:{number}：Gauge `{raw}` 不应以 `_total` 结尾")

    below: list[str] = []
    if len(rows) < MIN_ROWS:
        below.append(f"指标表只解析到 {len(rows)} 行（下限 {MIN_ROWS}）")
    if len(set(regs) & covered) < MIN_COVERED:
        below.append(f"覆盖到的注册指标只有 {len(set(regs) & covered)} 个（下限 {MIN_COVERED}）")

    if problems:
        print(f"[FAIL] 指标字典与注册点有 {len(problems)} 处不一致：")
        for item in problems:
            print(f"  - {item}")
        if below:
            print("  另有解析下限失守（可能是同一次变异导致的连带）：")
            for item in below:
                print(f"  - {item}")
        return 1

    if below:
        print("[FAIL] 解析下限失守——先确认解析器，不要当成业务缺口：")
        for item in below:
            print(f"  - {item}")
        return 2

    print(
        f"[OK] 指标字典与注册点双向一致：{len(regs)} 个注册指标全部有指标行，"
        f"{len(rows)} 行类型与注册类型逐一相等，无残留旧行，Counter/Gauge 后缀合约定"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())