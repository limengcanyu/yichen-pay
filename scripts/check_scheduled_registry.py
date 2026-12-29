#!/usr/bin/env python3
"""定时任务的启用矩阵必须与运维文档、面板三方一致（ADR 0210）。

背景：ADR 0208 给 14 个 `@Scheduled` 方法补了「每轮失败计数」，但那只覆盖「跑了之后失败」。
「压根没跑」还有两条指标全无的通道：

  - **不装配**：类上 `@ConditionalOnProperty(havingValue = "true")`、开关默认 false → bean 不存在，
    `yichen.scheduled.failures` 连序列都没有；
  - **装配但早退**：bean 在，但方法体第一句 `if (!props.isEnabled()) return;` → 失败恒 0，
    与「跑得很顺」无法区分。

PromQL 对不存在的序列返回空集、不报错，于是「默认部署 14 个任务里只有 4 个真的在跑」这件事，
在告警与面板上都看不见。而默认不跑的恰好是账本巡检、日终对账、订阅扣款、悬置回查。

判定分七段：

  R1 逐任务注册：每个 `jobMetrics.failed("<task>")` 的 task 必须有一处 `jobMetrics.enabled("<task>"`，
     且两侧集合双向相等。只 failed 不 enabled＝改了失败计数忘了登记启用状态；只 enabled 不 failed
     ＝登记了一个不存在的任务。
  R2 文档覆盖：`docs/operations.md` 默认矩阵表的首列集合 == 代码 task 名集合，双向。
  R3 默认三态：文档「默认」列写的 `跑` / `不装配` / `早退` 必须等于从代码形态 + yml 默认值推导的
     结果。推导只用两种可判定形态（类级 `@ConditionalOnProperty`、方法体首句 `isEnabled()` 早退），
     不猜中文。
  R4 开关键可查：每个非「跑」的任务必须在表内写出开关**键名**，且该键在 `application.yml`
     有定义、默认值不为 `true`（否则「默认不跑」是假的）。
  R5 面板可见：面板 JSON 必须引用 `yichen_scheduled_enabled`——有指标没人看等于没有。
  R6 指标名字面量：`yichen.scheduled.enabled` 必须以字面量出现在 `Gauge.builder("…")` 里，
     写成常量名会让 ADR 0141 的溯源直接失效（0208 踩过一次）。
  R7 自证计数（ADR 0165）：task ≥ 12、`enabled(` 调用数 == task 数、文档行 ≥ 12、
     「跑」的数量在 2–6 之间、开关键 ≥ 3。解析器失灵时必须报错，不能「0 个任务全部合规」。

数据来源沿用既有单一来源：yml 叶子解析复用 `check_timing_config.yml_leaves()` / `yml_default()`
（ADR 0163），不另造解析器。

只读脚本，不修改任何文件。CI 在 console job 里运行。退出码：0 三方一致；1 存在缺口；2 解析下限失守。
"""

from __future__ import annotations

import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "scripts"))
import check_timing_config as timing  # noqa: E402  yml 叶子解析的单一来源（ADR 0163）

APP_JAVA = ROOT / "yichen-pay-app/src/main/java"
OPS_DOC = ROOT / "docs/operations.md"
DASHBOARD = ROOT / "deploy/observability/grafana/dashboards/yichen-pay-overview.json"
METRICS_CLASS = APP_JAVA / "io/github/rock/yichen/pay/app/metrics/ScheduledJobMetrics.java"

GAUGE_NAME = "yichen.scheduled.enabled"
PROM_NAME = GAUGE_NAME.replace(".", "_")

MIN_TASKS = 12
MIN_DOC_ROWS = 12
MIN_RUNNING = 2
MAX_RUNNING = 6
MIN_KEYS = 3

FAILED = re.compile(r'jobMetrics\.failed\(\s*"([a-z0-9-]+)"\s*\)')
ENABLED = re.compile(r'jobMetrics\.enabled\(\s*"([a-z0-9-]+)"')
CONDITIONAL = re.compile(r"@ConditionalOnProperty\s*\(([^)]*)\)")
EARLY = re.compile(r"if\s*\(\s*!\s*(\w+)\.isEnabled\(\)\s*\)")
PARAM = re.compile(r"(\w+Properties)\s+(\w+)\s*[,)]")
PROPS_CLASS = re.compile(
    r'@ConfigurationProperties\s*\(\s*prefix\s*=\s*"([^"]+)"\s*\)'
    r"(?:\s*@[\w.]+(?:\([^)]*\))?)*\s*public\s+class\s+(\w+)"
)
DOC_HEADER = re.compile(r"^\|\s*`task`\s*\|\s*默认\s*\|")
DOC_ROW = re.compile(r"^\|\s*`([a-z0-9-]+)`\s*\|\s*([^|]+?)\s*\|")
DOC_KEY = re.compile(r"`([a-z0-9.-]+)`")
GAUGE_LITERAL = re.compile(r'Gauge\.builder\(\s*"' + re.escape(GAUGE_NAME) + r'"')


def strip_comments(source: str) -> str:
    """去掉 // 与 /* */ 注释，避免示例代码与注释里的字面量被当成事实。"""
    source = re.sub(r"/\*.*?\*/", "", source, flags=re.DOTALL)
    return re.sub(r"//[^\n]*", "", source)


def java_files() -> list[Path]:
    return sorted(APP_JAVA.rglob("*.java"))


def conditional_key(attrs: str) -> str:
    prefix = re.search(r'prefix\s*=\s*"([^"]+)"', attrs)
    name = re.search(r'name\s*=\s*"([^"]+)"', attrs)
    if name is None:
        return ""
    if prefix is None:
        return name.group(1)
    return f"{prefix.group(1)}.{name.group(1)}"


def props_prefixes() -> dict[str, str]:
    """`*Properties` 类名 → `@ConfigurationProperties(prefix)`。"""
    found: dict[str, str] = {}
    for java in java_files():
        for prefix, cls in PROPS_CLASS.findall(java.read_text(encoding="utf-8")):
            found[cls] = prefix
    return found


def default_of(key: str) -> str | None:
    leaves = timing.yml_leaves()
    if key not in leaves:
        return None
    return timing.yml_default(leaves[key])[0]


def file_facts(java: Path, prefixes: dict[str, str]) -> dict[str, object]:
    """一个 Java 文件里与启用矩阵有关的事实。"""
    source = strip_comments(java.read_text(encoding="utf-8"))
    facts: dict[str, object] = {
        "failed": set(FAILED.findall(source)),
        "enabled": set(ENABLED.findall(source)),
        "conditional": CONDITIONAL.search(source),
        "early": EARLY.search(source),
        "params": dict((var, cls) for cls, var in PARAM.findall(source)),
        "prefixes": prefixes,
    }
    return facts


def expected_state(facts: dict[str, object]) -> tuple[str, str | None]:
    """从代码形态 + yml 默认值推导「默认会不会跑」：('跑'|'不装配'|'早退', 键或 None)。"""
    conditional = facts["conditional"]
    if conditional is not None:
        attrs = conditional.group(1)  # type: ignore[union-attr]
        key = conditional_key(attrs)
        if not key:
            return "跑", None
        default = default_of(key)
        match_if_missing = re.search(r"matchIfMissing\s*=\s*true", attrs) is not None
        if match_if_missing or default == "true":
            return "跑", None
        return "不装配", key
    early = facts["early"]
    if early is not None:
        var = early.group(1)  # type: ignore[union-attr]
        cls = facts["params"].get(var)  # type: ignore[union-attr]
        prefixes: dict[str, str] = facts["prefixes"]  # type: ignore[assignment]
        if cls and cls in prefixes:
            key = f"{prefixes[cls]}.enabled"
            if default_of(key) != "true":
                return "早退", key
    return "跑", None


def parse_doc_rows() -> dict[str, tuple[str, str | None]]:
    """`docs/operations.md` 默认矩阵表：task → (态, 键)。"""
    rows: dict[str, tuple[str, str | None]] = {}
    lines = OPS_DOC.read_text(encoding="utf-8").split("\n")
    in_table = False
    for line in lines:
        if DOC_HEADER.match(line):
            in_table = True
            continue
        if not in_table:
            continue
        if not line.strip():
            break
        m = DOC_ROW.match(line)
        if m is None:
            # 表头分隔行 `|---|---|...` 与其它说明行跳过
            continue
        task, cell = m.group(1), m.group(2).strip()
        key_match = DOC_KEY.search(cell)
        key = key_match.group(1) if key_match else None
        if "不装配" in cell:
            state = "不装配"
        elif "早退" in cell:
            state = "早退"
        elif "跑" in cell:
            state = "跑"
        else:
            state = ""
        rows[task] = (state, key)
    return rows


def main() -> int:
    prefixes = props_prefixes()
    failed: dict[str, Path] = {}
    enabled: dict[str, Path] = {}
    for java in java_files():
        source = strip_comments(java.read_text(encoding="utf-8"))
        for task in FAILED.findall(source):
            failed.setdefault(task, java)
        for task in ENABLED.findall(source):
            enabled.setdefault(task, java)

    if len(failed) < MIN_TASKS or len(enabled) < MIN_TASKS:
        print(
            f"[FAIL] 只解析到 {len(failed)} 个 failed、{len(enabled)} 个 enabled，"
            f"低于下限 {MIN_TASKS}——先确认 `jobMetrics.failed(` / `jobMetrics.enabled(` 解析是否咬得住"
        )
        return 2

    problems: list[str] = []

    # R1 双向：每个任务两处登记
    only_failed = sorted(set(failed) - set(enabled))
    only_enabled = sorted(set(enabled) - set(failed))
    for task in only_failed:
        problems.append(f"R1 {task} 有 failed 计数但没有 enabled 登记（{failed[task].name}）")
    for task in only_enabled:
        problems.append(f"R1 {task} 有 enabled 登记但没有 failed 计数（{enabled[task].name}）")

    # R2 文档覆盖
    rows = parse_doc_rows()
    for task in sorted(set(failed) - set(rows)):
        problems.append(f"R2 {task} 在 docs/operations.md 的默认矩阵表里没有行")
    for task in sorted(set(rows) - set(failed)):
        problems.append(f"R2 docs/operations.md 的默认矩阵表写了 {task}，但代码里没有这个任务")

    # R3 默认三态
    facts_cache = {java: file_facts(java, prefixes) for java in set(failed.values())}
    states: dict[str, tuple[str, str | None]] = {}
    for task, java in failed.items():
        if task not in states:
            states[task] = expected_state(facts_cache[java])
    for task, (state, key) in sorted(states.items()):
        if task not in rows:
            continue
        doc_state, doc_key = rows[task]
        if doc_state != state:
            problems.append(f"R3 {task} 文档写「{doc_state or '（空）'}」，代码推导是「{state}」")
        elif key is not None and doc_key != key:
            problems.append(f"R3 {task} 文档写的键是「{doc_key or '（没写）'}」，实际是「{key}」")

    # R4 开关键可查。默认值为 true 的情况进不到这里：expected_state 已经把它判成「跑」，
    # 所以这条只守「非跑的任务必须有键、键必须在 yml 里真实存在」。
    keys: set[str] = set()
    leaves = timing.yml_leaves()
    for task, (state, key) in sorted(states.items()):
        if state == "跑":
            continue
        if key is None:
            problems.append(f"R4 {task} 推导出「{state}」但找不到开关键——形态没被解析器认出来")
            continue
        keys.add(key)
        if task in rows and rows[task][1] is None:
            problems.append(f"R4 {task} 是「{state}」，文档里必须写出开关键 `{key}`")
        if key not in leaves:
            problems.append(f"R4 开关键 {key} 在 application.yml 里没有定义")

    # R5 面板可见：装配数与启用数两个 target 都要在，只留一个等于「装配几个」看不全。
    # 只数 targets 里的 expr，且必须按标识符边界匹配——面板的 description 正文也写了两条 PromQL
    # 当解释，按整份文本计数会被自己的说明文字糊过去；不加边界时 `…_enabled_typo` 也含原名
    # 而被当成命中（M162 反向验证两次踩到）。
    name_at = re.compile(rf"{re.escape(PROM_NAME)}(?![0-9A-Za-z_])")
    panels = json.loads(DASHBOARD.read_text(encoding="utf-8")).get("panels", [])
    exprs = [
        target.get("expr", "")
        for panel in panels
        for target in panel.get("targets", [])
        if name_at.search(target.get("expr", ""))
    ]
    if len(exprs) < 2:
        problems.append(
            f"R5 面板里引用 {PROM_NAME} 的 target 只有 {len(exprs)} 个（装配数与启用数两个都要有）"
        )

    # R6 指标名字面量
    metrics_source = strip_comments(METRICS_CLASS.read_text(encoding="utf-8"))
    if not GAUGE_LITERAL.search(metrics_source):
        problems.append(f'R6 `Gauge.builder("{GAUGE_NAME}"` 不是字面量——ADR 0141 的溯源会失效')

    # R7 自证
    running = [task for task, (state, _) in states.items() if state == "跑"]
    below: list[str] = []
    if len(rows) < MIN_DOC_ROWS:
        below.append(f"文档矩阵表只解析到 {len(rows)} 行（下限 {MIN_DOC_ROWS}）")
    if not MIN_RUNNING <= len(running) <= MAX_RUNNING:
        below.append(f"「跑」的任务是 {len(running)} 个，超出 {MIN_RUNNING}–{MAX_RUNNING} 的合理区间")
    if len(keys) < MIN_KEYS:
        below.append(f"开关键只解析到 {len(keys)} 个（下限 {MIN_KEYS}）")

    if below:
        print("[FAIL] 解析下限失守——先确认解析器，不要当成业务缺口：")
        for item in below:
            print(f"  - {item}")
        return 2

    if problems:
        print(f"[FAIL] 定时任务启用矩阵有 {len(problems)} 处不一致：")
        for item in problems:
            print(f"  - {item}")
        return 1

    tally = {"跑": 0, "不装配": 0, "早退": 0}
    for state, _ in states.values():
        tally[state] += 1
    print("[OK] 定时任务启用矩阵一致：")
    print(
        f"  任务 {len(failed)} 个；failed 与 enabled 双向相等 "
        f"（{len(enabled)} 处 registered）"
    )
    print(f"  默认：跑 {tally['跑']} / 不装配 {tally['不装配']} / 早退 {tally['早退']}")
    print(f"  文档矩阵表 {len(rows)} 行，三态与代码推导逐一相等；开关键 {len(keys)} 个，默认值均不为 true")
    print(f"  面板引用 {PROM_NAME}；Gauge 名字面量在 ScheduledJobMetrics")
    return 0


if __name__ == "__main__":
    sys.exit(main())
