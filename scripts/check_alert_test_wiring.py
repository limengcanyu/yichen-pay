#!/usr/bin/env python3
"""告警语义测试文件清单必须单一来源（ADR 0238）。

`deploy/observability/alerts_test*.yml` 是 `promtool test rules` 的输入文件清单。新增一个测试文件
（例如把某个告警的边界用例拆出去）时，如果只把文件放进目录：

  - CI 的 `promtool test rules /rules/alerts_test.yml /rules/alerts_test_long_for.yml` 不会执行它；
  - `docs/operations.md` 里的本地复跑命令同样漏掉它；
  - `alerts_test.yml` 文件头的运行示例只列了短 for 文件，本地照抄会跳过长 for 规则（既有漂移）；
  - 现有四个静态守卫（`check_alert_coverage.py` / `check_alert_test_series.py` /
    `check_metric_label_values.py` / `check_ops_doc_counts.py`）各自硬编码两个文件名，新文件里的
    `alertname` / `input_series` / label 取值完全不会被扫到。

判定分五段：

  R1 单源发现：`deploy/observability/alerts_test*.yml` 按文件名排序作为唯一清单（≥ 2 个），
     每个文件非空且包含顶层 `rule_files:` 与 `tests:`；缺失 / 不足下限 / 结构不像测试文件退出码 2。
  R2 CI 命令：解析 `.github/workflows/ci.yml` 的 `docs` job，`promtool … test rules` 命令行恰好
     1 条；`/rules/<name>` 参数不得重复、不得有清单外文件、不得漏文件（集合相等，顺序不限）。
  R3 运维文档本地命令：`docs/operations.md` 中 `--entrypoint promtool … test rules` 行恰好 1 条，
     文件参数序列与 CI 命令行逐项相等（本地复跑与 CI 同一条命令）。
  R4 测试文件头注释：`alerts_test.yml` 里的 `# … --entrypoint promtool … test rules` 行恰好 1 条，
     文件参数序列与 CI 命令行逐项相等（文件头的运行示例不能漏掉别的测试文件）。
  R5 自证下限（ADR 0165）：测试文件 ≥ 2、三处命令各恰好 1 条、每条命令至少 2 个文件参数；
     任一侧扫到 0 不许报 OK。

只读脚本，不修改任何文件。第 78 个脚本 `check_alert_test_wiring.py`，CI 在 docs job 里运行。
退出码：0 全部一致；1 存在不一致；2 解析退化或前提文件缺失。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

import yaml

ROOT = Path(__file__).resolve().parent.parent
CI = ROOT / ".github" / "workflows" / "ci.yml"
OPS_DOC = ROOT / "docs" / "operations.md"
OBS_DIR = ROOT / "deploy" / "observability"
SHORT_TEST = OBS_DIR / "alerts_test.yml"

MIN_TEST_FILES = 2
CI_JOB = "docs"

PROMTOOL_TEST = re.compile(r"\bpromtool\s+\S+\s+test\s+rules\s+([^\n]+)")
DOC_TEST_LINE = re.compile(
    r"^\s*(?:#\s*)?--entrypoint\s+promtool\s+\S+\s+test\s+rules\s+([^\n]+)$",
    re.MULTILINE,
)
RULE_FILE_ARG = re.compile(r"^/rules/([A-Za-z0-9_.-]+\.yml)$")


def read(path: Path) -> str:
    if not path.exists():
        print(f"[FAIL] 缺少文件：{path.relative_to(ROOT)}")
        sys.exit(2)
    return path.read_text(encoding="utf-8")


def test_files() -> list[Path]:
    files = sorted(OBS_DIR.glob("alerts_test*.yml"))
    if len(files) < MIN_TEST_FILES:
        print(
            f"[FAIL] 只发现 {len(files)} 个告警测试文件（下限 {MIN_TEST_FILES}）"
            "——`deploy/observability/alerts_test*.yml` 解析退化或文件被搬走"
        )
        sys.exit(2)
    for path in files:
        text = read(path)
        if not text.strip():
            print(f"[FAIL] 告警测试文件为空：{path.relative_to(ROOT)}")
            sys.exit(2)
        if not re.search(r"^rule_files:\s*$", text, re.MULTILINE) or not re.search(
            r"^tests:\s*$", text, re.MULTILINE
        ):
            print(
                f"[FAIL] {path.relative_to(ROOT)} 缺少顶层 `rule_files:` 或 `tests:`"
                "——不像 promtool 规则测试文件，不能计入清单"
            )
            sys.exit(2)
    return files


def parse_args(tail: str) -> list[str]:
    """把命令末尾的 `/rules/xxx.yml` 参数解析成文件名；非法路径保留原样供报错。"""
    args: list[str] = []
    for token in tail.split():
        match = RULE_FILE_ARG.match(token)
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
        problems.append(f"{label} 漏掉测试文件：{missing}（文件存在但 promtool 不会执行它）")
    if extra:
        problems.append(f"{label} 多出不在清单里的参数：{extra}")
    return problems


def ci_commands() -> list[list[str]]:
    try:
        data = yaml.safe_load(read(CI))
    except yaml.YAMLError as exc:
        print(f"[FAIL] `.github/workflows/ci.yml` YAML 解析失败：{exc}")
        sys.exit(2)
    jobs = (data or {}).get("jobs") or {}
    job = jobs.get(CI_JOB)
    if not isinstance(job, dict):
        print(f"[FAIL] `.github/workflows/ci.yml` 里找不到 `{CI_JOB}` job")
        sys.exit(2)
    commands: list[list[str]] = []
    for step in job.get("steps") or []:
        run = step.get("run") if isinstance(step, dict) else None
        if not isinstance(run, str):
            continue
        for match in PROMTOOL_TEST.finditer(run):
            commands.append(parse_args(match.group(1)))
    return commands


def main() -> int:
    files = test_files()
    expected = [path.name for path in files]

    problems: list[str] = []

    ci_cmds = ci_commands()
    if len(ci_cmds) != 1:
        problems.append(
            f"R2 `{CI_JOB}` job 里 `promtool … test rules` 命令行应恰好 1 条，实际 {len(ci_cmds)} 条"
        )
        ci_args: list[str] = []
    else:
        ci_args = ci_cmds[0]
        problems.extend(judge_coverage("R2 CI 的 `promtool test rules`", ci_args, expected))

    ops_text = read(OPS_DOC)
    doc_cmds = [parse_args(m.group(1)) for m in DOC_TEST_LINE.finditer(ops_text)]
    if len(doc_cmds) != 1:
        problems.append(
            f"R3 `docs/operations.md` 里 `--entrypoint promtool … test rules` 命令行应恰好 1 条，"
            f"实际 {len(doc_cmds)} 条"
        )
    else:
        docs_args = doc_cmds[0]
        if ci_cmds and docs_args != ci_args:
            problems.append(
                f"R3 `docs/operations.md` 本地命令的文件参数是 {docs_args}，"
                f"与 CI 的 {ci_args} 不一致（本地复跑与 CI 不是同一条命令）"
            )
        problems.extend(judge_coverage("R3 运维文档本地命令", docs_args, expected))

    short_text = read(SHORT_TEST)
    comment_cmds = [
        parse_args(m.group(1))
        for line in short_text.splitlines()
        if line.lstrip().startswith("#")
        for m in [DOC_TEST_LINE.match(line)]
        if m
    ]
    if len(comment_cmds) != 1:
        problems.append(
            "R4 `alerts_test.yml` 文件头注释里 `--entrypoint promtool … test rules` 命令行应恰好 1 条，"
            f"实际 {len(comment_cmds)} 条"
        )
    else:
        comment_args = comment_cmds[0]
        if ci_cmds and comment_args != ci_args:
            problems.append(
                f"R4 `alerts_test.yml` 文件头注释的文件参数是 {comment_args}，"
                f"与 CI 的 {ci_args} 不一致（照文件头复跑会漏测试文件）"
            )
        problems.extend(judge_coverage("R4 测试文件头注释", comment_args, expected))

    if len(expected) < MIN_TEST_FILES:
        print(f"[FAIL] 测试文件参数少于 {MIN_TEST_FILES} 个，解析退化")
        return 2

    if problems:
        print(f"[FAIL] 告警语义测试文件清单存在 {len(problems)} 处不一致：")
        for problem in problems:
            print(f"  - {problem}")
        return 1

    print(
        f"[OK] 告警语义测试文件清单单一来源：{len(expected)} 个文件"
        f"（{' / '.join(expected)}），CI 的 `{CI_JOB}` job、docs/operations.md 本地命令与 "
        f"`alerts_test.yml` 文件头注释三处命令一致"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
