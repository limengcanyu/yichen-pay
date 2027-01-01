#!/usr/bin/env python3
"""告警 / 面板 / 告警测试 / 指标字典里写死的 label 取值必须能溯源到代码的取值域（ADR 0213）。

ADR 0154 守住了 label **名**（`{state="DEAD"}` 里 `state` 没注册直接红），但 label **值**没人看：
`{status="DEAD"}` 的 `status` 注册了，值是 `DEAD` 还是 `DEAD_LETTER` 没有一处比对。PromQL 对不存在的
取值同样**不报错**，只是返回空集——与 ADR 0141（指标名）是同一类静默失效：

  * `alerts.yml` 的 `yichen_outbox_events{status="DEAD"} > 50`：代码把状态改名后这条告警永远不响；
  * 面板的 `yichen_payments_total{result="succeeded"}`：改名后面板一片空白；
  * `alerts_test.yml` 是最大的盲点：promtool 测试喂的是**手写的同一套值**，测试自己与自己对得上
    就绿——规则与测试一起写错时，语义测试反而把错误钉住了；
  * `docs/operations.md` 的指标字典：写出来的取值越界或漏列，照文档查指标的人找不到那条序列。

校验方式：每个写死的等值 matcher（`label="value"`）按 (指标, label) 找到它在代码里的取值域：

| (指标, label) | 取值域来源 |
|---|---|
| (yichen_payments, result) / (yichen_refunds, result) | `PayMetrics` 里 `counter(registry, "…")` / `refundCounter(registry, "…")` 的实参 |
| (yichen_outbox_events, status) | `PayMetrics.OUTBOX_STATUSES` |
| (yichen_reconciliation_tickets, status) | `ReconTicketStatus` 枚举常量 |
| (yichen_lock_timeouts, zone / target) | `LockScope` 枚举的字段；同时写两个标签时还必须是一对合法组合 |
| (yichen_channel_errors, provider) | 各 `provider()` 的返回字面量（常量引用会在同文件解析一次） |
| (yichen_scheduled_failures, task) | `jobMetrics.failed("…")` 的实参 |
| 任意指标的 job | `deploy/observability/prometheus.yml` 的 `job_name` |

扫三处观测配置：`alerts.yml`、`alerts_test*.yml`、Grafana 面板 expr；
再扫 `docs/operations.md` 指标字典里的 `metric{label="v"}` 与 `label="v1|v2"` 穷举写法（`|` 拆成多个值）。
标为「穷举」的四组域（支付/退款 `result`、Outbox/Ticket `status`）是双向的：代码域里的每个值都必须
在指标字典里出现至少一次；其余域只查文档说出来的值不越界。

不查的东西，附理由：

  * `alerts_test.yml` 的 `exp_labels`：promtool 要求它与 `input_series` 推导出的标签逐字相等，
    而 `input_series` 的取值已经过本脚本，重复校验没有增量；
  * 正则 matcher（`=~` / `!~`）与负向 matcher（`!=`）：不是「写死的取值」，没法按单值比对；
  * `yichen.outbox.events{...}` 这种带点的 Java 写法：不是 PromQL，连指标名都不该出现（ADR 0141 管）。

没登记取值域的 (指标, label) 直接报错——新增标签时必须显式给出它的取值域来源，与 ADR 0178 同一思路。
只读脚本，不修改任何文件。第 56 个脚本 `check_metric_label_values.py`，CI 在 docs job 里运行
（紧挨 check_metric_labels.py）。

退出码：0 全部可溯源；1 存在越界或未登记的取值；2 解析退化（取值域为空或引用条数低于下限）。
"""

from __future__ import annotations

import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "scripts"))
import observability_rule_files as obs_rules  # noqa: E402  规则文件清单的唯一来源（ADR 0240）
MODULE_SOURCES = sorted(ROOT.glob("yichen-pay-*/src/main"))
OBS_DIR = ROOT / "deploy/observability"
PROMETHEUS = OBS_DIR / "prometheus.yml"
# 单一来源：新增 alerts_test*.yml 自动纳入 label 取值溯源（ADR 0238）
ALERT_TESTS = sorted(OBS_DIR.glob("alerts_test*.yml"))
DASHBOARD = OBS_DIR / "grafana/dashboards/yichen-pay-overview.json"
OPS_DOC = ROOT / "docs/operations.md"
PAY_METRICS = ROOT / "yichen-pay-app/src/main/java/io/github/rock/yichen/pay/app/metrics/PayMetrics.java"
LOCK_SCOPE = ROOT / "yichen-pay-app/src/main/java/io/github/rock/yichen/pay/app/lock/LockScope.java"
TICKET_STATUS = (
    ROOT / "yichen-pay-core/src/main/java/io/github/rock/yichen/pay/core/reconciliation/ReconTicketStatus.java"
)

# 指标名前面不能是 `.`（`yichen.outbox.events{...}` 是 Java 名不是 PromQL），也不能是 `$`（`${ENV:...}`）
SELECTOR = re.compile(r"(?<![\w.$])([A-Za-z_][A-Za-z0-9_]*)\s*\{([^}]*)\}")
LABEL_EQ = re.compile(r"^\s*([A-Za-z_][A-Za-z0-9_]*)\s*=\s*\"([^\"]*)\"\s*$")
TYPE_SUFFIXES = ("_total", "_created", "_sum", "_count", "_bucket", "_info", "_max", "_min")
JOB_NAME = re.compile(r"^\s*-?\s*job_name:\s*(\S+)\s*$", re.M)
OUTBOX_LIST = re.compile(r"OUTBOX_STATUSES\s*=\s*List\.of\(([^)]*)\)", re.S)
PAY_COUNTER = re.compile(r"\b(\w+)\s*=\s*(counter|refundCounter)\(registry,\s*\"([a-z_]+)\"\)")
LOCK_CONST = re.compile(r"\b([A-Z][A-Z0-9_]*)\(\s*\"([^\"]+)\"\s*,\s*\"([^\"]+)\"\s*\)")
PROVIDER_RETURN = re.compile(
    r"String\s+provider\(\s*\)\s*\{\s*return\s+(?:\"([^\"]+)\"|([A-Z][A-Z0-9_]*))\s*;"
)
TASK_LITERAL = re.compile(r"jobMetrics\.failed\(\s*\"([^\"]+)\"\s*\)")
ENUM_BODY = re.compile(r"enum\s+\w+\s*\{([^;]*);", re.S)
ENUM_CONST = re.compile(r"\b([A-Z][A-Z0-9_]*)\b")
JAVA_COMMENT = re.compile(r"/\*.*?\*/|//[^\n]*", re.S)

# 指标字典对这些域是「穷举」写法：代码域里的每个值都必须在文档里出现至少一次（双向）
ENUMERATED = {
    ("yichen_payments", "result"),
    ("yichen_refunds", "result"),
    ("yichen_outbox_events", "status"),
    ("yichen_reconciliation_tickets", "status"),
}

# 自证下限（ADR 0165）：真实值分别是 18 / 13 / 2，留量不取精确值
MIN_CHECKED = 12
MIN_DOC_VALUES = 8
MIN_LOCK_PAIRS = 2
MIN_MODULES = 3


def normalize(name: str) -> str:
    """把带类型后缀的 Prometheus 名还原成 Micrometer 注册名的下划线形式（与 ADR 0141 / 0154 同口径）。"""
    for suffix in TYPE_SUFFIXES:
        while name.endswith(suffix) and len(name) > len(suffix):
            name = name[: -len(suffix)]
    return name


def read(path: Path) -> str:
    return path.read_text(encoding="utf-8")


def java_sources():
    for directory in MODULE_SOURCES:
        for path in sorted(directory.rglob("*.java")):
            yield read(path)


def prometheus_jobs() -> set[str]:
    return set(JOB_NAME.findall(read(PROMETHEUS)))


def pay_results() -> dict[str, set[str]]:
    found: dict[str, set[str]] = {"counter": set(), "refundCounter": set()}
    for _field, kind, value in PAY_COUNTER.findall(read(PAY_METRICS)):
        found[kind].add(value)
    return found


def outbox_statuses() -> set[str]:
    match = OUTBOX_LIST.search(read(PAY_METRICS))
    return set(re.findall(r"\"([^\"]+)\"", match.group(1))) if match else set()


def ticket_statuses() -> set[str]:
    match = ENUM_BODY.search(read(TICKET_STATUS))
    if not match:
        return set()
    body = JAVA_COMMENT.sub("", match.group(1))
    return set(ENUM_CONST.findall(body))


def lock_pairs() -> set[tuple[str, str]]:
    return {(zone, target) for _name, zone, target in LOCK_CONST.findall(read(LOCK_SCOPE))}


def provider_values() -> set[str]:
    values: set[str] = set()
    for text in java_sources():
        for literal, constant in PROVIDER_RETURN.findall(text):
            if literal:
                values.add(literal)
            elif constant:
                resolved = re.search(rf"\b{re.escape(constant)}\s*=\s*\"([^\"]+)\"", text)
                if resolved:
                    values.add(resolved.group(1))
    return values


def task_names() -> set[str]:
    found: set[str] = set()
    for text in java_sources():
        found.update(TASK_LITERAL.findall(text))
    return found


def build_domains() -> tuple[
    dict[tuple[str, str], tuple[set[str], str]],
    dict[str, tuple[set[str], str]],
    set[tuple[str, str]],
]:
    """返回 (按指标限定的取值域, 不限指标的取值域, LockScope 合法组合)。"""
    pay = pay_results()
    pairs = lock_pairs()
    scoped = {
        ("yichen_payments", "result"): (pay["counter"], "PayMetrics.counter(registry, …)"),
        ("yichen_refunds", "result"): (pay["refundCounter"], "PayMetrics.refundCounter(registry, …)"),
        ("yichen_outbox_events", "status"): (outbox_statuses(), "PayMetrics.OUTBOX_STATUSES"),
        ("yichen_reconciliation_tickets", "status"): (ticket_statuses(), "ReconTicketStatus 枚举"),
        ("yichen_lock_timeouts", "zone"): ({zone for zone, _ in pairs}, "LockScope.zone()"),
        ("yichen_lock_timeouts", "target"): ({target for _, target in pairs}, "LockScope.target()"),
        ("yichen_channel_errors", "provider"): (provider_values(), "各 provider() 返回字面量"),
        ("yichen_scheduled_failures", "task"): (task_names(), "jobMetrics.failed(…) 字面量"),
    }
    generic = {"job": (prometheus_jobs(), "prometheus.yml 的 job_name")}
    return scoped, generic, pairs


def observability_exprs() -> list[tuple[str, str]]:
    """返回 (位置, 文本) 列表：alerts.yml / 两个告警测试逐行，面板逐 expr。"""
    found: list[tuple[str, str]] = []
    for path in [*obs_rules.rule_files(), *ALERT_TESTS]:
        for number, line in enumerate(read(path).splitlines(), start=1):
            body = line.strip()
            if not body or body.startswith("#"):
                continue
            found.append((f"{path.name}:{number}", body))
    stack: list[object] = [json.loads(read(DASHBOARD))]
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


def eq_matchers(body: str) -> list[tuple[str, str]]:
    """花括号里的等值 matcher `label="value"`；正则 / 负向 matcher 不是写死的单值，跳过。"""
    matched: list[tuple[str, str]] = []
    for chunk in body.split(","):
        match = LABEL_EQ.match(chunk)
        if match:
            matched.append((match.group(1), match.group(2)))
    return matched


def resolve(
    metric: str,
    label: str,
    scoped: dict[tuple[str, str], tuple[set[str], str]],
    generic: dict[str, tuple[set[str], str]],
) -> tuple[set[str], str] | None:
    key = (metric, label)
    if key in scoped:
        return scoped[key]
    if label in generic:
        return generic[label]
    return None


def main() -> int:
    if len(MODULE_SOURCES) < MIN_MODULES:
        print(f"[FAIL] 只找到 {len(MODULE_SOURCES)} 个 `yichen-pay-*/src/main`（下限 {MIN_MODULES}）：目录结构变了？")
        return 2

    scoped, generic, pairs = build_domains()

    empty = [
        f"({metric}, {label}) ← {source}"
        for (metric, label), (values, source) in scoped.items()
        if not values
    ] + [f"(任意指标, {label}) ← {source}" for label, (values, source) in generic.items() if not values]
    if empty:
        print("[FAIL] 以下取值域在代码里一个值都没解析到（提取正则或代码结构变了？）：")
        for item in empty:
            print(f"  - {item}")
        return 2

    problems: list[str] = []
    checked = 0
    lock_checked = 0
    for where, expression in observability_exprs():
        for match in SELECTOR.finditer(expression):
            raw_name, body = match.group(1), match.group(2)
            matchers = eq_matchers(body)
            if not matchers:
                continue
            metric = normalize(raw_name)
            seen: dict[str, str] = {}
            for label, value in matchers:
                seen[label] = value
                checked += 1
                domain = resolve(metric, label, scoped, generic)
                if domain is None:
                    problems.append(
                        f"{where}：{raw_name}{{{label}=\"{value}\"}} 没有登记 (指标, label) 的取值域——"
                        f"新增 label 取值要在脚本的 build_domains 里补一行来源"
                    )
                    continue
                values, source = domain
                if value not in values:
                    problems.append(
                        f"{where}：{raw_name}{{{label}=\"{value}\"}} 的 `{value}` 不在 {source} 的取值域里"
                        f"（{', '.join(sorted(values))}）"
                    )
            if metric == "yichen_lock_timeouts" and {"zone", "target"} <= set(seen):
                lock_checked += 1
                pair = (seen["zone"], seen["target"])
                if pair not in pairs:
                    problems.append(
                        f"{where}：{raw_name} 的 zone={pair[0]}, target={pair[1]} 不是 LockScope 的合法组合"
                        f"（{' / '.join(f'{z}+{t}' for z, t in sorted(pairs))}）"
                    )

    doc_values: dict[tuple[str, str], set[str]] = {}
    doc_checked = 0
    for number, line in enumerate(read(OPS_DOC).splitlines(), start=1):
        for match in SELECTOR.finditer(line):
            raw_name, body = match.group(1), match.group(2)
            metric = normalize(raw_name)
            for label, raw in eq_matchers(body):
                domain = resolve(metric, label, scoped, generic)
                values = [part.strip() for part in raw.split("|") if part.strip()]
                values = [value for value in values if value not in ("…", "...")]
                if not values:
                    continue
                if domain is None:
                    problems.append(
                        f"operations.md:{number}：{raw_name}{{{label}=\"{raw}\"}} 没有登记 (指标, label) 的取值域"
                    )
                    continue
                allowed, source = domain
                for value in values:
                    doc_checked += 1
                    if value not in allowed:
                        problems.append(
                            f"operations.md:{number}：{raw_name}{{{label}=\"{value}\"}} 不在 {source} 的取值域里"
                            f"（{', '.join(sorted(allowed))}）"
                        )
                doc_values.setdefault((metric, label), set()).update(values)

    for key in sorted(ENUMERATED):
        metric, label = key
        allowed, source = scoped[key]
        missing = sorted(allowed - doc_values.get(key, set()))
        if missing:
            problems.append(
                f"operations.md 的指标字典漏列 {metric}{{{label}=…}} 的取值：{', '.join(missing)}"
                f"（{source} 共 {len(allowed)} 个：{', '.join(sorted(allowed))}）"
            )

    below: list[str] = []
    if checked < MIN_CHECKED:
        below.append(f"观测配置里的等值 matcher 只查了 {checked} 个（下限 {MIN_CHECKED}）")
    if doc_checked < MIN_DOC_VALUES:
        below.append(f"指标字典里的取值只查了 {doc_checked} 个（下限 {MIN_DOC_VALUES}）")
    if lock_checked < MIN_LOCK_PAIRS:
        below.append(f"zone+target 成对出现的 selector 只查了 {lock_checked} 个（下限 {MIN_LOCK_PAIRS}）")

    if below and not problems:
        print("[FAIL] 解析下限失守——先确认解析器，不要当成业务缺口：")
        for item in below:
            print(f"  - {item}")
        return 2

    if problems:
        print(f"[FAIL] {len(problems)} 处 label 取值在代码取值域里找不到或被漏列：")
        for item in problems:
            print(f"  - {item}")
        print("\n取值域来源见本脚本 docstring 的表；代码侧改动后同步 alerts / 面板 / 告警测试 / 指标字典。")
        return 1

    print(
        f"[OK] label 取值全部可溯源：观测配置 {checked} 个等值 matcher（含 {lock_checked} 组 zone+target 组合）、"
        f"指标字典 {doc_checked} 个取值全部落在代码取值域内；"
        f"{len(ENUMERATED)} 组穷举域（{len(scoped)} 个按指标限定的域 + {len(generic)} 个通用域）双向一致"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())