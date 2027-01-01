#!/usr/bin/env python3
"""校验定时任务的每轮失败都必须被计数，而不是只留一行日志（ADR 0208）。

背景：仓库里 14 个 `@Scheduled` 方法（9 个类）全部写成 `try { runOnce(); } catch (RuntimeException ex)
{ log.warn(…); }`。这个形态是对的——一个任务崩一次不能带倒其它任务（ADR 0163），但它同时把失败
变成了**完全静默**：

  - 日志走 `ConsoleAppender`，容器里等于 stdout，由宿主机轮转决定留存；
  - `up{job="yichen-pay"}` 与 `/actuator/health` 都还是绿的，抓取成功与进程存活和任务跑没跑成无关；
  - `alerts.yml` 的 15 条告警没有一条盯「定时任务失败」，三个指标类也没有任务级失败计数。

后果是：账本巡检、日终对账、扣款收口连续失败两周，面板上与「一切正常」长得一样。其中四条是钱/账
（`ledger-integrity` / `reconciliation` / `billing-charge` / `charge-resolve`），`webhook-backlog`
更是「告警的检查器自己死了」。

判定分五段：

  R1 逐方法：每个 `@Scheduled` 方法的**方法体**里必须**恰好一次** `jobMetrics.failed("<任务名>")`。
     0 次＝新增任务忘了计数；2 次＝一次失败涨两份，告警次数失真。
  R2 名字唯一：全仓的 `<任务名>` 两两不同，且总数等于 `@Scheduled` 方法数。两个任务共用一个名字，
     告警与面板上无法区分是谁挂了。
  R3 注册点：`yichen.scheduled.failures` 必须以字面量出现在 `Counter.builder("…")` 里。脚本只认
     字面量（ADR 0141 / 0154 的同一口径）：写成常量名会让指标名溯源直接失效。
  R4 告警接线：`alerts.yml` 必须至少一条 `expr` 引用 `yichen_scheduled_failures_total`，
     `alerts_test.yml` 必须有同名 `alertname` 断言。有指标没告警时面板看得到、但没人被叫醒。
  R5 自证计数（ADR 0165）：解析到的 `@Scheduled` 方法 ≥ 12、任务名 ≥ 12、涉及文件 ≥ 6。
     解析器失灵时必须报错，不能「0 个方法全部合规」。

数据来源沿用既有单一来源：`@Scheduled` 的去注释与括号配平复用 `check_schedule_zone.py`
（ADR 0200）的 `strip_comments` / `match_paren`，不另造解析器。

只读脚本，不修改任何文件。CI 在 test job 里运行。退出码：0 全部合规；1 存在违规；2 解析下限失守。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "scripts"))
import observability_rule_files as obs_rules  # noqa: E402  规则文件清单的唯一来源（ADR 0240）
sys.path.insert(0, str(ROOT / "scripts"))
import check_schedule_zone as schedule_zone  # noqa: E402  去注释与括号配平的单一来源（ADR 0200）

APP_JAVA = ROOT / "yichen-pay-app/src/main/java"
ALERTS_TEST = ROOT / "deploy/observability/alerts_test.yml"

METRIC = "yichen.scheduled.failures"
# Micrometer 的 Counter 在 Prometheus 里带 _total 后缀；告警与面板写的是这个名字
PROM_NAME = METRIC.replace(".", "_") + "_total"
ALERT_NAME = "YichenScheduledJobFailures"

MIN_METHODS = 12
MIN_TASKS = 12
MIN_FILES = 6

SCHEDULED = re.compile(r"@Scheduled\s*\(")
# 14 个方法都是无参 public void：有参的任务方法在解析阶段就会报错，逼着人先想清楚怎么计数
METHOD = re.compile(r"public\s+void\s+(\w+)\s*\(\s*\)\s*\{")
FAILED_CALL = re.compile(r'jobMetrics\.failed\(\s*"([^"]+)"\s*\)')
BUILDER = re.compile(r'Counter\.builder\(\s*"' + re.escape(METRIC) + r'"\s*\)')

problems: list[str] = []


def fail(msg: str) -> None:
    problems.append(msg)


def brace_match(src: str, i: int) -> int:
    """src[i] 是 '{'，返回配对的 '}' 之后的位置。字符串里的括号不算。"""
    depth = 0
    while i < len(src):
        c = src[i]
        if c in "\"'":
            i = schedule_zone.skip_string(src, i)
            continue
        if c == "{":
            depth += 1
        elif c == "}":
            depth -= 1
            if depth == 0:
                return i + 1
        i += 1
    return len(src)


def read_methods() -> tuple[list[dict[str, str]], set[str]]:
    """返回每个 @Scheduled 方法的信息（文件、方法名、方法体）与涉及文件集合。"""
    methods: list[dict[str, str]] = []
    files: set[str] = set()
    for path in sorted(APP_JAVA.rglob("*.java")):
        raw = path.read_text(encoding="utf-8")
        if "@Scheduled" not in raw:
            continue
        src = schedule_zone.strip_comments(raw)
        for hit in SCHEDULED.finditer(src):
            close = schedule_zone.match_paren(src, hit.end() - 1)
            method = METHOD.search(src, close)
            if not method:
                fail(f"{path.name}: @Scheduled 之后找不到 `public void xxx()` 方法声明，无法核对是否计数")
                continue
            body_start = method.end() - 1
            body = src[body_start : brace_match(src, body_start)]
            methods.append({"file": path.name, "method": method.group(1), "body": body})
            files.add(path.name)
    return methods, files


def check_methods(methods: list[dict[str, str]]) -> dict[str, list[str]]:
    """R1 + R2：每个方法恰好一次计数、任务名两两不同且总数等于方法数。"""
    owners: dict[str, list[str]] = {}
    for m in methods:
        calls = FAILED_CALL.findall(m["body"])
        label = f"{m['file']}#{m['method']}"
        if not calls:
            fail(f"R1 {label}: 方法体里没有 jobMetrics.failed(...)，这一轮失败不会有任何指标")
            continue
        if len(calls) > 1:
            fail(f"R1 {label}: 方法体里出现 {len(calls)} 次 jobMetrics.failed(...)，一次失败会涨多份")
        for task in calls:
            owners.setdefault(task, []).append(label)

    for task, who in sorted(owners.items()):
        if len(who) > 1:
            fail(f"R2 任务名 `{task}` 被 {len(who)} 个方法共用：{'、'.join(who)}")
    if len(owners) != len(methods):
        fail(f"R2 任务名 {len(owners)} 个 ≠ @Scheduled 方法 {len(methods)} 个：每个方法必须有自己的名字")
    return owners


def check_registration() -> None:
    """R3：指标名必须以字面量出现在注册点。"""
    hits = 0
    where: list[str] = []
    for path in sorted(APP_JAVA.rglob("*.java")):
        text = path.read_text(encoding="utf-8")
        n = len(BUILDER.findall(text))
        if n:
            hits += n
            where.append(f"{path.name}({n})")
    if hits == 0:
        fail(f"R3 源码里找不到 `Counter.builder(\"{METRIC}\")`：指标名被改名或写成了常量，"
             "alerts.yml 与面板的引用会变成空集（ADR 0141）")
    elif hits > 1:
        fail(f"R3 注册点出现 {hits} 次（{'、'.join(where)}）：同一个指标只能注册一处")


def check_alert_wiring() -> None:
    """R4：告警规则与语义测试都必须接上这个指标。"""
    alerts = obs_rules.all_text()
    exprs = re.findall(r"^\s+expr:\s*(.+)$", alerts, re.MULTILINE)
    refs = [e.strip() for e in exprs if PROM_NAME in e]
    if not refs:
        fail(f"R4 告警规则文件没有任何 expr 引用 {PROM_NAME}：指标有了，但没人被叫醒")
    if ALERT_NAME not in alerts:
        fail(f"R4 告警规则文件里没有 `{ALERT_NAME}` 这条规则名")

    test = ALERTS_TEST.read_text(encoding="utf-8")
    if not re.search(r"alertname:\s*\"?" + re.escape(ALERT_NAME) + r"\"?\s*$", test, re.MULTILINE):
        fail(f"R4 alerts_test.yml 没有 `alertname: {ALERT_NAME}` 的语义断言："
             "promtool test rules 不覆盖它，改阈值/窗口不会有任何测试变红")


def main() -> int:
    methods, files = read_methods()
    owners = check_methods(methods)
    check_registration()
    check_alert_wiring()

    # R5 自证：解析下限与真实值同量级留白，取精确值会让守卫随任务增减自己失效
    if len(methods) < MIN_METHODS:
        print(f"[FAIL] R5 只解析到 {len(methods)} 个 @Scheduled 方法（下限 {MIN_METHODS}）："
              "解析器失灵时各段都会「全部合规」")
        return 2
    if len(owners) < MIN_TASKS:
        print(f"[FAIL] R5 只解析到 {len(owners)} 个任务名（下限 {MIN_TASKS}）")
        return 2
    if len(files) < MIN_FILES:
        print(f"[FAIL] R5 只涉及 {len(files)} 个文件（下限 {MIN_FILES}）")
        return 2

    if problems:
        print(f"[FAIL] {len(problems)} 处定时任务失败没有可见出口：")
        for p in problems:
            print(f"  - {p}")
        print("\n修法：在该方法体的 catch 里加一行 `jobMetrics.failed(\"<任务名>\")`，任务名见 docs/operations.md")
        return 1

    tasks = "、".join(sorted(owners))
    print(f"[OK] {len(methods)} 个 @Scheduled 方法（{len(files)} 个文件）各自恰好一次计数，"
          f"共 {len(owners)} 个任务名：{tasks}")
    print(f"     指标 {METRIC} 有注册点、被 {ALERT_NAME} 盯住、有 promtool 语义测试")
    return 0


if __name__ == "__main__":
    sys.exit(main())
