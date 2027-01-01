#!/usr/bin/env python3
"""运维文档与告警测试注释里写死的数量必须对得上单一来源（ADR 0216）。

`docs/operations.md` 与 `deploy/observability/alerts_test.yml` 的文件头里写着一批「现在有多少」：
`@Scheduled` 方法几个、几个类、几个 task、默认几个在跑、几个 cron 带 zone、几个定时配置键、
`alerts_test.yml` 覆盖几条告警、每条至少几个断言。这些数字是手抄的第二事实，源码与规则一改它们
不会跟着变，也没有任何构建会失败：

  - 新增一条告警、测试照写，`alerts_test.yml` 头仍写「覆盖 14 条告警」；
  - 某条告警只写了「会触发」没写「不触发」，头里却写「每条至少两个断言」；
  - 加了一个 `@Scheduled` 方法，文档仍写「14 个方法（9 个类）」「8 个被关掉、2 个早退」；
  - 定时配置键表加了一行，句子里仍是「20 个定时配置键」。

判定八段：

  R1 `docs/operations.md`「N 个 `@Scheduled` 方法（M 个类）」：N == 去注释后的 `@Scheduled`
     注解数，M == 含该注解的文件数；
  R2 「N 个 task 名（与 N 个方法体里的字面量逐条对应）」：N == `jobMetrics.failed("…")` 的不同
     task 名数，也 == `@Scheduled` 方法数（每个方法体挂一个 task 字面量）；
  R3 「默认部署只有 N 个任务真的在跑（ADR 0210）：N 个里的 M 个被 `@ConditionalOnProperty`
     关掉、K 个 bean 在但方法体第一句就 `return`」：按代码形态 + yml 默认值推导三态
     （复用 ADR 0210 的 `expected_state`），total == 跑 + 不装配 + 早退；
  R4 「N 个 cron 型注解的 zone…；M 个 `fixedDelayString` 任务」：cron 注解数与 fixedDelay 注解数
     各自对上，两者之和 == R1 的 N；
  R5 「N 个定时配置键全部列在这里」：N == 紧随其后的清单表数据行数；行键不重复、都在
     `application.yml` 里有定义，且 `@Scheduled` 注解引用的键（ADR 0163 的 `scheduled_keys()`）
     全部在表里——「全部列在这里」是双向的；
  R6 「`alerts_test.yml`（N 条短 for 规则）」：N == 该文件里出现过的不同 `alertname` 数；且
     全部 `alerts_test*.yml` 的 alertname 并集 == `alerts.yml` 的告警条数；
  R7 `alerts_test.yml` 文件头「覆盖 N 条告警」「每条至少 M 个断言」：N == 该文件覆盖的不同
     alertname 数；每条告警的断言数 ≥ M，且每条同时有「不触发」（`exp_alerts: []`）与「触发」
     （非空 `exp_alerts`）两类断言；
  R8 自证下限（ADR 0165）：`@Scheduled` 方法 ≥ 12、告警 ≥ 10、短 for 规则 ≥ 10、定时配置键
     ≥ 15、头部断言的告警 ≥ 10；文档里的每个数字句式必须各命中恰好一次（0 次＝措辞改了、
     2 次＝复制了一份）。源码 / 告警解析不到下限退出码 2，业务不一致退出码 1。

只读脚本，不修改任何文件。第 59 个脚本 `check_ops_doc_counts.py`，CI 在 docs job 里运行。
退出码：0 全部一致；1 存在不一致；2 解析退化。
"""

from __future__ import annotations

import re
import sys
from collections import defaultdict
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "scripts"))
import check_scheduled_registry as sched  # noqa: E402  三态推导与 task 字面量的单一来源（ADR 0210）
import check_timing_config as timing  # noqa: E402  注解键与 yml 叶子解析的单一来源（ADR 0163）
import observability_rule_files as obs_rules  # noqa: E402  规则文件清单的唯一来源（ADR 0240）

OPS_DOC = ROOT / "docs/operations.md"
ALERTS_TEST = ROOT / "deploy/observability/alerts_test.yml"
# 单一来源：新增 alerts_test*.yml 自动纳入并集覆盖（ADR 0238）
ALERT_TEST_FILES = sorted((ROOT / "deploy/observability").glob("alerts_test*.yml"))
APP_JAVA = ROOT / "yichen-pay-app/src/main/java"

MIN_SCHEDULED = 12
MIN_ALERTS = 10
MIN_SHORT_RULES = 10
MIN_TIMING_KEYS = 15
MIN_HEADER_ALERTS = 10

# 文档里的六个数句式（ADR 0165 同族：只认写死的那几种，不猜中文）
CLAIM_SCHEDULED = re.compile(r"(\d+)\s*个\s*`@Scheduled`\s*方法（(\d+)\s*个类）")
CLAIM_TASKS = re.compile(r"(\d+)\s*个\s*task\s*名（与\s*(\d+)\s*个方法体里的字面量逐条对应）")
CLAIM_RUNNING = re.compile(
    r"默认部署只有\s*(\d+)\s*个任务真的在跑\*\*（ADR 0210）："
    r"(\d+)\s*个里的\s*(\d+)\s*个被\s*`@ConditionalOnProperty`\s*关掉[^。]*?"
    r"(\d+)\s*个\s*bean\s*在但方法体第一句就\s*`return`",
    re.DOTALL,
)
CLAIM_CRON = re.compile(r"(\d+)\s*个\s*cron\s*型注解")
CLAIM_FIXED = re.compile(r"(\d+)\s*个\s*`fixedDelayString`\s*任务")
CLAIM_TIMING_KEYS = re.compile(r"(\d+)\s*个定时配置键全部列在这里")
CLAIM_SHORT_RULES = re.compile(r"`alerts_test\.yml`（(\d+)\s*条短\s*for\s*规则）")

# alerts_test.yml 文件头
CLAIM_HEADER_ALERTS = re.compile(r"覆盖\s*(\d+)\s*条告警")
CLAIM_HEADER_ASSERTIONS = re.compile(r"每条至少\s*(\d+)\s*个断言")

ANNOTATION = re.compile(r"@Scheduled\b")
EVAL_BLOCK = re.compile(r"^\s*-\s+eval_time:")
ALERTNAME_LINE = re.compile(r'^\s*alertname:\s*"?([A-Za-z][A-Za-z0-9_]*)"?\s*$')
EMPTY_EXP = re.compile(r"exp_alerts:\s*\[\s*\]")
ALERT_DEF = re.compile(r"^\s*-\s+alert:\s*(\S+)\s*$", re.MULTILINE)


def read(path: Path) -> str:
    if not path.exists():
        sys.exit(f"[FAIL] 缺少文件：{path.relative_to(ROOT)}")
    return path.read_text(encoding="utf-8")


def java_files() -> list[Path]:
    return sorted(APP_JAVA.rglob("*.java"))


def scheduled_facts() -> dict[str, object]:
    """注解数、文件数、cron / fixedDelay 注解块、每个 task 字面量所在文件。"""
    annotations = 0
    files: set[Path] = set()
    cron = 0
    fixed = 0
    task_files: dict[str, Path] = {}
    for java in java_files():
        source = sched.strip_comments(java.read_text(encoding="utf-8"))
        found = ANNOTATION.findall(source)
        if found:
            annotations += len(found)
            files.add(java)
        for block in timing.SCHEDULED.findall(source):
            if re.search(r"\bcron\s*=", block):
                cron += 1
            elif "fixedDelayString" in block:
                fixed += 1
        for task in sched.FAILED.findall(source):
            task_files.setdefault(task, java)
    return {
        "annotations": annotations,
        "files": len(files),
        "cron": cron,
        "fixed": fixed,
        "tasks": task_files,
    }


def tri_state(task_files: dict[str, Path]) -> dict[str, int]:
    """按文件把 task 分到「跑 / 不装配 / 早退」三态（与 ADR 0210 同一套推导）。"""
    prefixes = sched.props_prefixes()
    per_file: dict[Path, int] = defaultdict(int)
    for java in task_files.values():
        per_file[java] += 1
    counts = {"跑": 0, "不装配": 0, "早退": 0}
    for java, count in per_file.items():
        state, _ = sched.expected_state(sched.file_facts(java, prefixes))
        counts[state] = counts.get(state, 0) + count
    return counts


def timing_table(doc: str, sentence: str) -> list[str]:
    """定位「…全部列在这里」那句话之后的第一张表，返回第二列里的键（按行）。"""
    idx = doc.find(sentence)
    if idx < 0:
        return []
    keys: list[str] = []
    started = False
    for line in doc[idx:].splitlines()[1:]:
        stripped = line.strip()
        if not stripped.startswith("|"):
            if started:
                break
            continue
        started = True
        if set(stripped.replace("|", "").replace("-", "").replace(":", "").strip()) == set():
            continue  # 分隔行 |---|---|
        cells = [c.strip() for c in stripped.strip("|").split("|")]
        if len(cells) < 2:
            continue
        if cells[0] in ("任务",):
            continue  # 表头行
        m = re.search(r"`([^`]+)`", cells[1])
        if m:
            keys.append(m.group(1))
    return keys


def alert_assertions(path: Path) -> dict[str, list[str]]:
    """alertname → ['empty' | 'firing', ...]（按 `- eval_time:` 块切）。"""
    found: dict[str, list[str]] = defaultdict(list)
    current: list[str] | None = None
    name: str | None = None

    def flush() -> None:
        if name is not None and current is not None:
            text = "\n".join(current)
            if EMPTY_EXP.search(text):
                found[name].append("empty")
            elif "exp_alerts:" in text:
                found[name].append("firing")

    for line in read(path).splitlines():
        if EVAL_BLOCK.match(line):
            flush()
            current = [line]
            name = None
            continue
        if current is None:
            continue
        current.append(line)
        m = ALERTNAME_LINE.match(line)
        if m:
            name = m.group(1)
    flush()
    return found


def defined_alerts() -> list[str]:
    names: list[str] = []
    for path in obs_rules.rule_files():
        names.extend(ALERT_DEF.findall(read(path)))
    return names


def single(pattern: re.Pattern[str], text: str, label: str, problems: list[str]) -> re.Match[str] | None:
    """句式必须命中恰好一次；0 次＝措辞被改、2 次＝复制了一份，都让守卫失去锚点。"""
    matches = list(pattern.finditer(text))
    if len(matches) != 1:
        problems.append(f"{label}：`{pattern.pattern}` 命中 {len(matches)} 次（应为 1 次）——措辞变了要同步改脚本")
        return None
    return matches[0]


def main() -> int:
    doc = read(OPS_DOC)
    test_header = "\n".join(
        line for line in read(ALERTS_TEST).splitlines()[:30] if line.lstrip().startswith("#")
    )

    facts = scheduled_facts()
    annotations = int(facts["annotations"])  # type: ignore[arg-type]
    files = int(facts["files"])  # type: ignore[arg-type]
    cron = int(facts["cron"])  # type: ignore[arg-type]
    fixed = int(facts["fixed"])  # type: ignore[arg-type]
    task_files: dict[str, Path] = facts["tasks"]  # type: ignore[assignment]
    tasks = len(task_files)
    states = tri_state(task_files)

    alerts = defined_alerts()
    short = alert_assertions(ALERTS_TEST)
    short_names = set(short)
    union: set[str] = set()
    for path in ALERT_TEST_FILES:
        union |= set(alert_assertions(path))

    floors = [
        (annotations, MIN_SCHEDULED, "`@Scheduled` 方法"),
        (len(alerts), MIN_ALERTS, "告警规则文件告警"),
        (len(short_names), MIN_SHORT_RULES, "alerts_test.yml 覆盖的告警"),
        (len(short_names), MIN_HEADER_ALERTS, "带断言的告警"),
    ]
    for actual, minimum, what in floors:
        if actual < minimum:
            print(f"[FAIL] 只解析到 {actual} 个{what}（下限 {minimum}）——解析器退化或内容被搬走，不能当成 OK")
            return 2

    problems: list[str] = []

    # R1 `@Scheduled` 方法与类
    m = single(CLAIM_SCHEDULED, doc, "R1 方法数句", problems)
    if m:
        claimed, claimed_files = int(m.group(1)), int(m.group(2))
        if claimed != annotations:
            problems.append(
                f"R1 `docs/operations.md` 写「{claimed} 个 `@Scheduled` 方法」，源码去注释后是 {annotations} 个"
            )
        if claimed_files != files:
            problems.append(
                f"R1 `docs/operations.md` 写「{claimed_files} 个类」，含 `@Scheduled` 的文件是 {files} 个"
            )

    # R2 task 名字面量
    m = single(CLAIM_TASKS, doc, "R2 task 名句", problems)
    if m:
        claimed, claimed_bodies = int(m.group(1)), int(m.group(2))
        if claimed != tasks:
            problems.append(
                f"R2 `docs/operations.md` 写「{claimed} 个 task 名」，" f"`jobMetrics.failed(…)` 字面量是 {tasks} 个"
            )
        if claimed_bodies != annotations:
            problems.append(
                f"R2 `docs/operations.md` 写「与 {claimed_bodies} 个方法体里的字面量逐条对应」，"
                f"`@Scheduled` 方法是 {annotations} 个"
            )

    # R3 默认三态
    m = single(CLAIM_RUNNING, doc, "R3 默认三态句", problems)
    if m:
        run_claim, total_claim, off_claim, early_claim = (int(g) for g in m.groups())
        actual = (states.get("跑", 0), tasks, states.get("不装配", 0), states.get("早退", 0))
        if (run_claim, total_claim, off_claim, early_claim) != actual:
            problems.append(
                "R3 `docs/operations.md` 写「"
                f"默认在跑 {run_claim} / 共 {total_claim} / 被关掉 {off_claim} / 早退 {early_claim}」，"
                f"从代码形态 + yml 默认值推导是「跑 {actual[0]} / 共 {actual[1]} / 不装配 {actual[2]} / 早退 {actual[3]}」"
            )

    # R4 cron 与 fixedDelay 注解
    m_cron = single(CLAIM_CRON, doc, "R4 cron 注解句", problems)
    m_fixed = single(CLAIM_FIXED, doc, "R4 fixedDelay 任务句", problems)
    if m_cron and int(m_cron.group(1)) != cron:
        problems.append(f"R4 `docs/operations.md` 写「{m_cron.group(1)} 个 cron 型注解」，源码里是 {cron} 个")
    if m_fixed and int(m_fixed.group(1)) != fixed:
        problems.append(
            f"R4 `docs/operations.md` 写「{m_fixed.group(1)} 个 `fixedDelayString` 任务」，源码里是 {fixed} 个"
        )
    if cron + fixed != annotations:
        problems.append(
            f"R4 注解分类对不上总数：cron {cron} + fixedDelay {fixed} != `@Scheduled` {annotations}"
            "（注解形态变了，脚本要先认全）"
        )

    # R5 定时配置键表
    m = single(CLAIM_TIMING_KEYS, doc, "R5 定时配置键句", problems)
    table_keys = timing_table(doc, m.group(0)) if m else []
    if m:
        claimed = int(m.group(1))
        if claimed != len(table_keys):
            problems.append(
                f"R5 `docs/operations.md` 写「{claimed} 个定时配置键」，清单表实际 {len(table_keys)} 行"
            )
        duplicates = sorted({k for k in table_keys if table_keys.count(k) > 1})
        if duplicates:
            problems.append(f"R5 定时配置键表里有重复键：{duplicates}")
        leaves = timing.yml_leaves()
        missing_yml = [k for k in table_keys if k not in leaves]
        if missing_yml:
            problems.append(f"R5 定时配置键表里的键在 application.yml 没有定义：{missing_yml}")
        scheduled = set(timing.scheduled_keys())
        not_listed = sorted(scheduled - set(table_keys))
        if not_listed:
            problems.append(f"R5 「全部列在这里」不成立：`@Scheduled` 引用的键没进表：{not_listed}")
        if len(table_keys) < MIN_TIMING_KEYS:
            print(f"[FAIL] 定时配置键表只解析到 {len(table_keys)} 行（下限 {MIN_TIMING_KEYS}）——解析器退化")
            return 2

    # R6 短 for 规则条数
    m = single(CLAIM_SHORT_RULES, doc, "R6 短 for 规则句", problems)
    if m:
        claimed = int(m.group(1))
        if claimed != len(short_names):
            problems.append(
                f"R6 `docs/operations.md` 写「`alerts_test.yml`（{claimed} 条短 for 规则）」，"
                f"该文件实际断言 {len(short_names)} 条告警"
            )
        if union != set(alerts) or len(alerts) != len(set(alerts)):
            problems.append(
                "R6 全部 `alerts_test*.yml` 的 alertname 并集 != 告警规则文件的告警集："
                f"缺口 {sorted(set(alerts) - union)}，多出 {sorted(union - set(alerts))}"
            )

    # R7 测试文件头的两个承诺
    m_alerts = single(CLAIM_HEADER_ALERTS, test_header, "R7 测试头「覆盖 N 条告警」", problems)
    if m_alerts and int(m_alerts.group(1)) != len(short_names):
        problems.append(
            f"R7 `alerts_test.yml` 头写「覆盖 {m_alerts.group(1)} 条告警」，"
            f"文件里实际断言 {len(short_names)} 条（告警规则文件共 {len(alerts)} 条）"
        )
    m_assert = single(CLAIM_HEADER_ASSERTIONS, test_header, "R7 测试头「每条至少 M 个断言」", problems)
    if m_assert:
        minimum = int(m_assert.group(1))
        for name in sorted(short_names):
            kinds = short[name]
            if len(kinds) < minimum:
                problems.append(
                    f"R7 `alerts_test.yml` 头承诺「每条至少 {minimum} 个断言」，"
                    f"{name} 只有 {len(kinds)} 个（{kinds}）"
                )
            if "empty" not in kinds or "firing" not in kinds:
                problems.append(
                    f"R7 {name} 缺一类断言：不触发={'有' if 'empty' in kinds else '缺'}、"
                    f"触发={'有' if 'firing' in kinds else '缺'}——只写「会响」挡不住「永远响」"
                )

    if problems:
        print(f"[FAIL] {len(problems)} 处数量对不上单一来源：")
        for item in problems:
            print(f"  - {item}")
        print("\n文档：docs/operations.md；告警测试：deploy/observability/alerts_test.yml")
        return 1

    print(
        f"[OK] 运维文档与告警测试注释的数量与单一来源一致："
        f"{annotations} 个 `@Scheduled` 方法（{files} 个类）/ {tasks} 个 task"
        f"（跑 {states.get('跑', 0)} · 不装配 {states.get('不装配', 0)} · 早退 {states.get('早退', 0)}）；"
        f"cron 注解 {cron} 个 + fixedDelay {fixed} 个；定时配置键 {len(table_keys)} 个；"
        f"`alerts_test.yml` 覆盖 {len(short_names)} 条（每条 ≥ {m_assert.group(1) if m_assert else '?'} 个断言，"
        f"不触发与触发齐全），告警规则文件共 {len(alerts)} 条、全部测试文件并集覆盖"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())