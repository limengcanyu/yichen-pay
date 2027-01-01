#!/usr/bin/env python3
"""告警测试 `input_series` 里的指标名必须可溯源到注册指标（ADR 0224）。

ADR 0141 的 `check_metric_names.py` 只扫 `alerts.yml` 与 Grafana 面板 expr；ADR 0154 的 label 名
守卫与 ADR 0213 的 label 取值守卫只看 `metric{label="value"}` 形态的 matcher；ADR 0160 的定时
任务计数守卫只看 `@Scheduled` 方法数。**告警语义测试自己喂的 `input_series` 指标名没有任何守卫**：

  - `promtool test rules` 对不存在的指标名不报错，只是把它当成一条普通的输入序列喂进去；
  - 期望「不触发」的用例里，指标名写错等于喂了空集——告警当然不响，测试反而绿（假绿）；
  - 期望「触发」的用例里，指标名拼错会让告警不响，但多半被当成测试本身写错；
  - 多余输入序列里的旧指标名 / 拼写错误与规则无关，promtool 完全不管，测试照样 SUCCESS。

判定：

  R1 指标名可溯源：全部 `alerts_test*.yml` 里每条 `- series: <name>...` 的 `<name>`（去掉 `{...}` 标签部分），
     `up` 是 Prometheus 内置指标走白名单，其余必须能以 `yichen_*` 前缀归一化（剥离 `_total` 等类型
     后缀，与 ADR 0141 同口径）到源码里的一个 `Counter/Gauge/Timer/DistributionSummary.builder` 注册点；
  R2 非 `yichen_*` 且非白名单的外部指标直接判红（防止测试喂了与代码无关的序列）；
  R3 自证下限（ADR 0165）：测试文件 ≥ 2 且每个都有 `input_series` 块、序列行 ≥ 20、唯一指标名 ≥ 15、
     注册指标 ≥ 50；文件缺失或解析不到任何 `series:` 行退出码 2，指标名不可溯源退出码 1。

只读脚本，不修改任何文件。第 67 个脚本 `check_alert_test_series.py`，CI 在 docs job 里运行。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SCRIPTS = ROOT / "scripts"
sys.path.insert(0, str(SCRIPTS))
import check_metric_names as metric_names  # noqa: E402  ADR 0141 的注册点与归一化单一来源

OBS_DIR = ROOT / "deploy/observability"
# 单一来源：新增 alerts_test*.yml 自动纳入指标名溯源（ADR 0238）
TEST_FILES = sorted(OBS_DIR.glob("alerts_test*.yml"))

BUILTIN_SERIES = {"up"}
MIN_FILES = 2
MIN_SERIES = 20
MIN_UNIQUE = 15
MIN_REGISTERED = 50

SERIES_LINE = re.compile(r"^\s*-\s*series:\s*([A-Za-z_:][A-Za-z0-9_:]*)\s*(?:\{|$)")
INPUT_SERIES_BLOCK = re.compile(r"^\s*(?:-\s*)?input_series:\s*$", re.MULTILINE)


def main() -> int:
    registered = metric_names.registered_metrics()
    if len(registered) < MIN_REGISTERED:
        print(
            f"[FAIL] 源码里只解析到 {len(registered)} 个注册指标（下限 {MIN_REGISTERED}）"
            "（正则或目录结构变了？）"
        )
        return 2

    found: list[tuple[str, int, str]] = []
    files_with_block = 0
    for path in TEST_FILES:
        if not path.exists():
            print(f"[FAIL] 缺少告警测试文件：{path.relative_to(ROOT)}")
            return 2
        text = path.read_text(encoding="utf-8")
        if INPUT_SERIES_BLOCK.search(text):
            files_with_block += 1
        for number, line in enumerate(text.splitlines(), start=1):
            match = SERIES_LINE.match(line)
            if match:
                found.append((path.name, number, match.group(1)))

    if files_with_block < MIN_FILES:
        print(
            f"[FAIL] 只有 {files_with_block} 个告警测试文件含 `input_series:` 块（下限 {MIN_FILES}）"
            "——解析器或文件结构变了，不能拿空结果当通过"
        )
        return 2
    if len(found) < MIN_SERIES:
        print(
            f"[FAIL] 告警测试里只扫到 {len(found)} 条 `series:` 行（下限 {MIN_SERIES}）"
            "——格式变了导致正则没咬住"
        )
        return 2

    problems: list[str] = []
    unique = set()
    for filename, number, raw in found:
        unique.add(raw)
        if raw in BUILTIN_SERIES:
            continue
        if not raw.startswith("yichen_"):
            problems.append(
                f"{filename}:{number} 的输入序列 `{raw}` 不是 `yichen_*` 指标，也不在内置白名单"
                f"（{'/'.join(sorted(BUILTIN_SERIES))}）里"
            )
            continue
        normalized = metric_names.normalize(raw)
        if normalized not in registered:
            problems.append(
                f"{filename}:{number} 的输入序列 `{raw}` 找不到注册点"
                f"（归一化为 {normalized}，源码里没有这个指标）——"
                "期望「不触发」时错误名等于喂空集，测试会假绿"
            )

    if len(unique) < MIN_UNIQUE:
        print(f"[FAIL] 告警测试输入序列的唯一指标名只有 {len(unique)} 个（下限 {MIN_UNIQUE}）")
        return 2

    if problems:
        print("[FAIL] 告警测试 input_series 的指标名存在不可溯源项：")
        for problem in problems:
            print(f"  - {problem}")
        return 1

    test_count = len(TEST_FILES)
    print(
        f"[OK] 告警测试 input_series 的指标名全部可溯源到注册指标："
        f"{test_count} 个测试文件 / {len(found)} 条序列 / {len(unique)} 个唯一指标名"
        f"（含内置白名单 {', '.join(sorted(BUILTIN_SERIES))}）；注册指标 {len(registered)} 个"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())