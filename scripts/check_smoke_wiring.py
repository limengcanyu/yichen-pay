#!/usr/bin/env python3
"""校验「CI 真的把构建产物起起来跑一遍」这条链还在（ADR 0194）。

背景：`docker` job 会构建出 `yichen-pay:ci` 并用 Trivy 扫它，但从来没有 `docker run` 过它。
`scripts/e2e.sh` 的端到端断言只在开发者的机器上跑过；`check_e2e_endpoints.py` 保证的是
「脚本里写的 URL 都在契约里」，不保证「服务能起来」。ADR 0194 补上 `scripts/smoke.sh`
并把它接进 CI，本脚本守住这条链接不被静默拆掉——静态脚本守不住「跑起来对不对」，
但能守住「这一步还在不在」。

判定分七段：

  R1 位置：`ci.yml` 的 `docker` job 里必须在「构建镜像」之后出现调用 `scripts/smoke.sh` 的步骤；
     步骤早于构建（镜像还不存在）或落到别的 job 都算红。
  R2 真跑 e2e：`smoke.sh` 必须调用 `scripts/e2e.sh` 并把 `BASE_URL` 传过去——否则它只是个
     「起容器」脚本，红绿与功能无关。
  R3 不吞退出码：调用 e2e 的那一行不许带 `||`（`|| true` / `|| exit 0` 是这类脚本最常见的
     自宫写法），且必须把 `e2e_rc` 透传出去。
  R4 不许 `continue-on-error`：冒烟步骤失败必须是红的。
  R5 清理范围与脚本健壮性：脚本里不许出现 `docker rm -f $(` / `docker ps -aq` 这类全机级过滤
     ——本机多仓并行，误删别人的容器比不清理更糟；必须按精确名清理且有 `trap … EXIT`。
     变量后面紧跟中文时必须是 `${VAR}` 形式：`$APP_NAME）` 会让 bash 把多字节字符的前半截
     当成变量名，在 `set -u` 下报 unbound variable，清理函数就此中断、容器全留下。
  R6 自证计数（ADR 0165）：e2e 断言数 ≥ 20、冒烟容器名 3 个、健康检查超时可配；任一侧扫到 0
     条不许报 OK。
  R7 文档条数（ADR 0237）：`README.md`「脚本依赖 `curl` 与 `jq`，共 N 项检查」与
     `docs/operations.md`「跑一遍 `scripts/e2e.sh`（N 项断言）」各恰好 1 次，且 N 等于 e2e 实际
     断言数；历史里程碑与验收记录里的旧数字不追改。

只读脚本，不修改任何文件。CI 在 docs job 里运行。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

import yaml

ROOT = Path(__file__).resolve().parents[1]
CI = ROOT / ".github" / "workflows" / "ci.yml"
SMOKE = ROOT / "scripts" / "smoke.sh"
E2E = ROOT / "scripts" / "e2e.sh"
README = ROOT / "README.md"
OPS_DOC = ROOT / "docs" / "operations.md"

SMOKE_JOB = "docker"
BUILD_ACTION = "docker/build-push-action"
MIN_E2E_ASSERTS = 20
CLAIM_README = re.compile(r"脚本依赖 `curl` 与 `jq`，共\s*(\d+)\s*项检查：")
CLAIM_OPS = re.compile(r"跑一遍 `scripts/e2e\.sh`（\s*(\d+)\s*项断言）")


def steps_of(job: str) -> list[dict]:
    data = yaml.safe_load(CI.read_text(encoding="utf-8"))
    jobs = data.get("jobs") or {}
    node = jobs.get(job)
    if not isinstance(node, dict):
        return []
    return list(node.get("steps") or [])


def run_text(step: dict) -> str:
    run = step.get("run")
    return run if isinstance(run, str) else ""


def judge_smoke_step(steps: list[dict]) -> tuple[int | None, list[str]]:
    """返回 (冒烟步骤下标, 问题列表)。"""
    problems: list[str] = []
    build_at = None
    smoke_at = None
    for i, step in enumerate(steps):
        if BUILD_ACTION in str(step.get("uses") or ""):
            build_at = i if build_at is None else build_at
        if "scripts/smoke.sh" in run_text(step):
            smoke_at = i if smoke_at is None else smoke_at

    if build_at is None:
        problems.append(f"R1 `{SMOKE_JOB}` job 里找不到 `{BUILD_ACTION}` 构建步骤")
    if smoke_at is None:
        problems.append(
            f"R1 `{SMOKE_JOB}` job 里没有任何步骤调用 `scripts/smoke.sh`"
            "——镜像构建完就被扔掉，从来没有启动过"
        )
        return None, problems
    if build_at is not None and smoke_at < build_at:
        problems.append(
            f"R1 冒烟步骤（第 {smoke_at + 1} 步）排在构建镜像（第 {build_at + 1} 步）之前，"
            "那时镜像还不存在"
        )
    return smoke_at, problems


def judge_flags(step: dict) -> list[str]:
    problems: list[str] = []
    if step.get("continue-on-error"):
        problems.append("R4 冒烟步骤声明了 continue-on-error，镜像起不来会变成绿的")
    if not step.get("name"):
        problems.append("R4 冒烟步骤没有 name，CI 页面上看不出它在干什么")
    return problems


def judge_smoke_script(text: str) -> tuple[list[str], int]:
    problems: list[str] = []
    lines = text.splitlines()
    # 注释里会**引用**被禁止的写法（说明「不要这么写」），判据只看真正的命令行
    code_lines = [l for l in lines if not l.strip().startswith("#")]

    e2e_lines = [(i, l) for i, l in enumerate(lines) if "e2e.sh" in l and not l.strip().startswith("#")]
    if not e2e_lines:
        problems.append("R2 `scripts/smoke.sh` 没有调用 `scripts/e2e.sh`——起了容器却没验功能")
        return problems, 0

    for _, line in e2e_lines:
        if "||" in line:
            problems.append(f"R3 调用 e2e 的那一行带 `||`，失败会被吞掉：{line.strip()}")
        if "BASE_URL" not in line:
            problems.append(f"R2 调用 e2e 时没有传 BASE_URL，脚本会去打 8080：{line.strip()}")

    if not re.search(r"exit\s+\"?\$\{?e2e_rc\}?\"?", text):
        problems.append("R3 没有把 e2e 的退出码透传出去（找不到 `exit \"$e2e_rc\"`）")

    if "trap " not in text or "EXIT" not in text:
        problems.append("R5 没有 `trap … EXIT`，中途失败会留下容器")
    for name in ("APP_NAME", "DB_NAME"):
        if f'docker rm -f "${name}"' not in text:
            problems.append(f"R5 没有按精确名清理 `${name}`")

    whole_machine = [
        r"docker\s+rm\s+-f\s+\$\(",
        r"docker\s+ps\s+-aq?",
        r"--filter\s+[\"']?label=",
    ]
    for pattern in whole_machine:
        if re.search(pattern, "\n".join(code_lines)):
            problems.append(
                f"R5 出现全机级 docker 过滤（`{pattern}`）：本机多仓并行，会误删别的项目的容器"
            )

    for line in code_lines:
        if re.search(r"\$[A-Za-z_][A-Za-z0-9_]*[^ -~]", line):
            problems.append(
                "R5 变量后面紧跟多字节字符却没写 `${VAR}`，`set -u` 下会报 unbound variable："
                f"{line.strip()}"
            )

    return problems, len(e2e_lines)


def count_asserts(text: str) -> int:
    return len(re.findall(r"^\s*(?:expect_code|expect_jq)\s", text, re.MULTILINE))


def judge_doc_claims(asserts: int) -> tuple[list[str], int]:
    problems: list[str] = []
    matched = 0
    claims = (
        ("README.md 端到端验收", README, CLAIM_README),
        ("docs/operations.md 镜像冒烟", OPS_DOC, CLAIM_OPS),
    )
    for label, path, pattern in claims:
        if not path.exists():
            problems.append(f"R7 缺少文件 {path.relative_to(ROOT)}")
            continue
        values = pattern.findall(path.read_text(encoding="utf-8"))
        if len(values) != 1:
            problems.append(
                f"R7 `{label}` 的断言条数句应恰好命中 1 次，实际 {len(values)} 次"
                "——措辞改了或复制了一份"
            )
            continue
        matched += 1
        claimed = int(values[0])
        if claimed != asserts:
            problems.append(
                f"R7 `{label}` 写 {claimed} 项断言，`scripts/e2e.sh` 实际 {asserts} 处"
            )
    if matched < 2:
        problems.append(f"R7 文档断言条数锚点只命中 {matched} 处（期望 2 处）")
    return problems, matched


def main() -> int:
    problems: list[str] = []

    for path in (CI, SMOKE, E2E):
        if not path.exists():
            problems.append(f"R1 缺少文件 {path.relative_to(ROOT)}")

    if problems:
        print("[FAIL] 冒烟链路的前提文件不齐：")
        for p in problems:
            print(f"  - {p}")
        return 1

    steps = steps_of(SMOKE_JOB)
    if not steps:
        print(f"[FAIL] R1 `ci.yml` 里读不到 `{SMOKE_JOB}` job 的 steps（写法变了？）")
        return 1

    smoke_at, step_problems = judge_smoke_step(steps)
    problems.extend(step_problems)
    if smoke_at is not None:
        problems.extend(judge_flags(steps[smoke_at]))

    smoke_text = SMOKE.read_text(encoding="utf-8")
    e2e_text = E2E.read_text(encoding="utf-8")
    script_problems, e2e_refs = judge_smoke_script(smoke_text)
    problems.extend(script_problems)

    asserts = count_asserts(e2e_text)
    doc_problems, doc_claims = judge_doc_claims(asserts)
    problems.extend(doc_problems)
    container_names = len(re.findall(r"^[A-Z_]+_NAME=", smoke_text, re.MULTILINE))
    timeout_key = "HEALTH_TIMEOUT" in smoke_text

    if e2e_refs == 0:
        problems.append("R6 一个 e2e 调用点都没扫到（解析没咬住？）")
    if asserts < MIN_E2E_ASSERTS:
        problems.append(
            f"R6 `e2e.sh` 只扫到 {asserts} 处断言（期望 ≥ {MIN_E2E_ASSERTS}）——解析退化了，不许报 OK"
        )
    if container_names < 3:
        problems.append(f"R6 `smoke.sh` 只解析到 {container_names} 个容器/网络名（期望 3 个）")
    if not timeout_key:
        problems.append("R6 `smoke.sh` 里没有 HEALTH_TIMEOUT，健康检查等待不可配")

    if problems:
        print(f"[FAIL] CI 与冒烟脚本对不上，共 {len(problems)} 处：")
        for p in problems:
            print(f"  - {p}")
        return 1

    print(
        f"[OK] `{SMOKE_JOB}` job 在构建镜像之后第 {smoke_at + 1} 步调用 `scripts/smoke.sh`："
        f"{e2e_refs} 处 e2e 调用传了 BASE_URL 且不吞退出码，退出码经 `exit \"$e2e_rc\"` 透传；"
        f"无 continue-on-error，清理按 {container_names} 个精确名且有 trap EXIT，"
        f"无全机级 docker 过滤；e2e {asserts} 处断言 ≥ {MIN_E2E_ASSERTS}，"
        f"README 与 docs/operations.md 的 {asserts} 项声明一致（{doc_claims} 处锚点）"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
