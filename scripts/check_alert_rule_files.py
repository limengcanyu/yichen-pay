#!/usr/bin/env python3
"""告警规则文件清单必须单一来源（ADR 0239）。

`deploy/observability/alerts*.yml`（排除 `alerts_test*.yml`）是 Prometheus 加载的告警 / 记录规则
文件，但目前有多处各自手抄「规则文件有哪些」：

  - `deploy/observability/prometheus.yml` 的 `rule_files`：生产观测栈实际加载的规则文件，漏列一个
    规则文件后 Prometheus 正常启动、容器 Up、`/actuator/health` 正常，只是新规则永远不评估、不告警；
  - `.github/workflows/ci.yml` `docs` job 的 `promtool check rules` 参数：漏列后新规则文件不做语法校验；
  - `docs/operations.md` 的本地 `promtool check rules` 命令：运维 / 开发者照文档在本地只校验旧文件；
  - 每个 `alerts_test*.yml` 的 `rule_files:` 列表：漏列后语义测试根本看不到新规则文件里的规则，
    `promtool test rules` 仍绿只因为它只测测试文件自己引用的规则。

ADR 0148 只检查 `prometheus.yml` 的 `rule_files` 指向的宿主文件存在；ADR 0238 只守测试文件清单，
明确把「规则文件清单」留在判据之外。新增第二个规则文件（例如把某组告警拆出去）只把文件放进目录，
上面四处任何一处漏改都不会让现有检查失败——又是一次「写了规则、永远不评估」的静默失效。

判定分六段：

  R1 单源发现：`deploy/observability/alerts*.yml` 中排除 `alerts_test*.yml` 后按文件名排序作为
     唯一规则文件清单（≥ 1 个）；每个文件可解析、非空、顶层 `groups:` 非空且不得出现顶层 `tests:`
     （像测试文件混进规则清单）；解析失败 / 为空 / 不足下限 / 结构不对 exit 2。
  R2 Prometheus `rule_files`：`deploy/observability/prometheus.yml` 的 `rule_files` 必须是
     `/etc/prometheus/<name>` 形式且与清单集合相等，不得重复、漏文件或多出清单外文件。
  R3 CI `check rules`：`.github/workflows/ci.yml` 的 `docs` job 里 `promtool … check rules` 命令行
     恰好 1 条；`/rules/<name>` 参数不得重复、不得有清单外文件、不得漏文件（集合相等）。
  R4 运维文档本地命令：`docs/operations.md` 中 `--entrypoint promtool … check rules` 行恰好 1 条，
     文件参数序列与 CI 命令行逐项相等（本地复跑与 CI 同一条命令）。
  R5 语义测试 `rule_files`：每个 `alerts_test*.yml` 的顶层 `rule_files` 列表不得重复、不得漏清单
     内文件、不得多清单外文件（集合相等），条目必须是裸文件名（`alerts.yml` 这种，不带路径）。
  R6 自证下限（ADR 0165）：规则文件 ≥ 1 且均有 `groups`、测试文件 ≥ 2 且均有 `rule_files`、
     三处命令各恰好 1 条且参数 ≥ 1；任一侧扫到 0 不许报 OK。
  R7 静态守卫不得硬编码单个规则文件（ADR 0240）：`scripts/check_*.py` 里不得再出现
     `ALERTS = ...alerts.yml` 这种单文件路径常量——新增第二个规则文件后只读一个文件的守卫
     会静默漏扫新规则；所有读取规则文件的守卫必须经 `observability_rule_files.rule_files()`。

只读脚本，不修改任何文件。第 79 个脚本 `check_alert_rule_files.py`，CI 在 docs job 里运行。
退出码：0 全部一致；1 存在不一致；2 解析退化或前提文件缺失。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

import yaml

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "scripts"))
import observability_rule_files as obs_rules  # noqa: E402  规则文件清单的唯一来源（ADR 0240）

CI = ROOT / ".github" / "workflows" / "ci.yml"
OPS_DOC = ROOT / "docs" / "operations.md"
OBS_DIR = ROOT / "deploy" / "observability"
PROM_YML = OBS_DIR / "prometheus.yml"
SCRIPTS = ROOT / "scripts"

MIN_RULE_FILES = 1
MIN_TEST_FILES = 2
MIN_GUARD_SCRIPTS = 50
CI_JOB = "docs"
HARDCODED_RULE_FILE = re.compile(
    r"^\s*[A-Za-z_][A-Za-z0-9_]*\s*=\s*.*[\"'][^\"']*alerts\.yml[\"']"
)

PROMTOOL_CHECK = re.compile(r"\bpromtool[ \t]+\S+[ \t]+check[ \t]+rules[ \t]+([^\n]+)")
DOC_CHECK_LINE = re.compile(
    r"^[ \t]*(?:#[ \t]*)?--entrypoint[ \t]+promtool[ \t]+\S+[ \t]+check[ \t]+rules[ \t]+([^\n]+)$",
    re.MULTILINE,
)
RULE_ARG = re.compile(r"^/rules/([A-Za-z0-9_.-]+\.yml)$")
BARE_YML = re.compile(r"^[A-Za-z0-9_.-]+\.yml$")
PROM_RULE_PATH = re.compile(r"^/etc/prometheus/([A-Za-z0-9_.-]+\.yml)$")


def read(path: Path) -> str:
    if not path.exists():
        print(f"[FAIL] 缺少文件：{path.relative_to(ROOT)}")
        sys.exit(2)
    return path.read_text(encoding="utf-8")


def load_yaml(path: Path, label: str) -> dict:
    try:
        data = yaml.safe_load(read(path))
    except yaml.YAMLError as exc:
        print(f"[FAIL] {label} YAML 解析失败：{exc}")
        sys.exit(2)
    if not isinstance(data, dict):
        print(f"[FAIL] {label} 顶层不是映射：{path.relative_to(ROOT)}")
        sys.exit(2)
    return data


def rule_files() -> list[Path]:
    files = obs_rules.rule_files()
    if len(files) < MIN_RULE_FILES:
        print(
            f"[FAIL] 只发现 {len(files)} 个告警规则文件（下限 {MIN_RULE_FILES}）"
            "——`deploy/observability/alerts*.yml`（排除 alerts_test*）解析退化或文件被搬走"
        )
        sys.exit(2)
    for path in files:
        data = load_yaml(path, f"规则文件 {path.name}")
        groups = data.get("groups")
        if not isinstance(groups, list) or not groups:
            print(f"[FAIL] 规则文件 {path.name} 缺少非空顶层 `groups:`——不像 Prometheus 规则文件")
            sys.exit(2)
        if "tests" in data:
            print(f"[FAIL] 规则文件 {path.name} 含顶层 `tests:`——这是测试文件，不能计入规则清单")
            sys.exit(2)
    return files


def test_files() -> list[Path]:
    files = sorted(OBS_DIR.glob("alerts_test*.yml"))
    if len(files) < MIN_TEST_FILES:
        print(
            f"[FAIL] 只发现 {len(files)} 个告警测试文件（下限 {MIN_TEST_FILES}）"
            "——`deploy/observability/alerts_test*.yml` 解析退化或文件被搬走"
        )
        sys.exit(2)
    return files


def parse_args(tail: str) -> list[str]:
    """把命令末尾的 `/rules/xxx.yml` 参数解析成文件名；非法路径保留原样供报错。"""
    args: list[str] = []
    for token in tail.split():
        match = RULE_ARG.match(token)
        args.append(match.group(1) if match else f"<非法路径:{token}>")
    return args


def judge_coverage(label: str, args: list[str], expected: list[str]) -> list[str]:
    problems: list[str] = []
    duplicate = sorted({a for a in args if args.count(a) > 1})
    if duplicate:
        problems.append(f"{label} 的文件参数有重复：{duplicate}")
    missing = [name for name in expected if name not in args]
    extra = [name for name in args if name not in expected]
    if missing:
        problems.append(f"{label} 漏掉规则文件：{missing}（文件存在但不会被加载或校验）")
    if extra:
        problems.append(f"{label} 多出不在清单里的参数：{extra}")
    return problems


def ci_check_commands(ci_data: dict) -> list[list[str]]:
    jobs = ci_data.get("jobs") or {}
    job = jobs.get(CI_JOB)
    if not isinstance(job, dict):
        print(f"[FAIL] `.github/workflows/ci.yml` 里找不到 `{CI_JOB}` job")
        sys.exit(2)
    commands: list[list[str]] = []
    for step in job.get("steps") or []:
        run = step.get("run") if isinstance(step, dict) else None
        if not isinstance(run, str):
            continue
        for match in PROMTOOL_CHECK.finditer(run):
            commands.append(parse_args(match.group(1)))
    return commands


def main() -> int:
    files = rule_files()
    expected = [path.name for path in files]
    tests = test_files()

    problems: list[str] = []

    prom = load_yaml(PROM_YML, "prometheus.yml")
    raw_rule_files = prom.get("rule_files")
    if not isinstance(raw_rule_files, list):
        print("[FAIL] `prometheus.yml` 缺少顶层 `rule_files:` 列表")
        return 2
    prom_args: list[str] = []
    for entry in raw_rule_files:
        if not isinstance(entry, str):
            problems.append(f"R2 `prometheus.yml` 的 rule_files 条目不是字符串：{entry!r}")
            prom_args.append(f"<非法条目:{entry!r}>")
            continue
        match = PROM_RULE_PATH.match(entry)
        if not match:
            problems.append(
                f"R2 `prometheus.yml` 的 rule_files 条目 {entry!r} 不是 "
                "`/etc/prometheus/<name>.yml` 形式"
            )
            prom_args.append(f"<非法路径:{entry}>")
        else:
            prom_args.append(match.group(1))
    problems.extend(judge_coverage("R2 `prometheus.yml` 的 rule_files", prom_args, expected))

    ci_data = load_yaml(CI, "ci.yml")
    ci_cmds = ci_check_commands(ci_data)
    if len(ci_cmds) != 1:
        problems.append(
            f"R3 `{CI_JOB}` job 里 `promtool … check rules` 命令行应恰好 1 条，实际 {len(ci_cmds)} 条"
        )
        ci_args: list[str] = []
    else:
        ci_args = ci_cmds[0]
        problems.extend(judge_coverage("R3 CI 的 `promtool check rules`", ci_args, expected))

    ops_text = read(OPS_DOC)
    doc_cmds = [parse_args(m.group(1)) for m in DOC_CHECK_LINE.finditer(ops_text)]
    if len(doc_cmds) != 1:
        problems.append(
            f"R4 `docs/operations.md` 里 `--entrypoint promtool … check rules` 命令行应恰好 1 条，"
            f"实际 {len(doc_cmds)} 条"
        )
    else:
        docs_args = doc_cmds[0]
        if ci_cmds and docs_args != ci_args:
            problems.append(
                f"R4 `docs/operations.md` 本地命令的文件参数是 {docs_args}，"
                f"与 CI 的 {ci_args} 不一致（本地复跑与 CI 不是同一条命令）"
            )
        problems.extend(judge_coverage("R4 运维文档本地命令", docs_args, expected))

    for path in tests:
        data = load_yaml(path, f"测试文件 {path.name}")
        raw = data.get("rule_files")
        if not isinstance(raw, list) or not raw:
            problems.append(f"R5 测试文件 {path.name} 缺少非空顶层 `rule_files:` 列表")
            continue
        args: list[str] = []
        for entry in raw:
            if not isinstance(entry, str) or not BARE_YML.match(entry):
                problems.append(
                    f"R5 测试文件 {path.name} 的 rule_files 条目 {entry!r} 不是裸文件名"
                    "（只能写 `alerts.yml` 这种）"
                )
                args.append(f"<非法条目:{entry!r}>")
            else:
                args.append(entry)
        problems.extend(judge_coverage(f"R5 测试文件 {path.name} 的 rule_files", args, expected))

    if len(expected) < MIN_RULE_FILES or len(tests) < MIN_TEST_FILES:
        print("[FAIL] 规则文件或测试文件数量低于自证下限，解析退化")
        return 2
    for label, cmds in (("CI", ci_cmds), ("docs/operations.md", doc_cmds)):
        if cmds and any(not args for args in cmds):
            problems.append(f"R6 {label} 的 check rules 命令没有文件参数")

    guard_scripts = sorted(SCRIPTS.glob("check_*.py"))
    if len(guard_scripts) < MIN_GUARD_SCRIPTS:
        print(
            f"[FAIL] 只发现 {len(guard_scripts)} 个校验脚本（下限 {MIN_GUARD_SCRIPTS}）"
            "——目录或命名变了，R7 不能静默退化成空集"
        )
        return 2
    hardcoded: list[str] = []
    for path in guard_scripts:
        for number, line in enumerate(path.read_text(encoding="utf-8").splitlines(), start=1):
            if HARDCODED_RULE_FILE.match(line):
                hardcoded.append(f"{path.name}:{number}")
    if hardcoded:
        problems.append(
            "R7 校验脚本仍在硬编码单个规则文件 "
            f"alerts.yml：{hardcoded}（新增第二个规则文件后会静默漏扫，"
            "必须改用 observability_rule_files.rule_files()）"
        )

    if problems:
        print(f"[FAIL] 告警规则文件清单存在 {len(problems)} 处不一致：")
        for problem in problems:
            print(f"  - {problem}")
        return 1

    print(
        f"[OK] 告警规则文件清单单一来源：{len(expected)} 个规则文件"
        f"（{' / '.join(expected)}），prometheus.yml rule_files、CI 的 `{CI_JOB}` job、"
        f"docs/operations.md 本地命令与 {len(tests)} 个测试文件的 rule_files 一致"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
