#!/usr/bin/env python3
"""docker-compose.yml 里给 app 容器设的每个环境变量都要真的生效（ADR 0145 / ADR 0146）。

背景：一条配置要穿过三跳才生效——`application.yml` 的 `${NAME:默认值}` → `docker-compose.yml` 的
`environment` → 容器里的进程环境。ADR 0143 守「yml 的键有人读」，ADR 0144 守「裸占位符有定义」，
这个脚本守中间那一跳，分两段：

1. **能不能被读到**：compose 里设的每个变量名，必须作为 `${NAME}` 出现在 `application*.yml`。
   compose 把 `YICHEN_API_KEY` 拼成 `YICHEN_API_KYE` 时容器照样启动、`/actuator/health` 照样 UP，
   只是 yml 的占位符取到空默认值——**API 鉴权被静默关闭**。只做 compose → yml 单向。

2. **两边的默认值是否一致**（ADR 0146）：同时写在 yml 与 compose 里的变量，默认值不同会让
   `./mvnw spring-boot:run` 与 `docker compose up` 行为不一样，而两边各自的测试都是绿的。
   故意的差异（如本地演示放宽 `dev-endpoints`）要在该行**上一行**写注释：

       # compose-default-ok: 本地演示需要 /api/dev 模拟渠道回调，生产必须设 false

   理由为空视为没有豁免；标了豁免但两边其实一致视为**多余的标记**（防止标记腐烂）。

退出码：0 两段都通过；1 存在没人读的变量、默认值漂移或空豁免。
"""

from __future__ import annotations

import re
import sys
from dataclasses import dataclass
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
COMPOSE = ROOT / "docker-compose.yml"
RESOURCES = ROOT / "yichen-pay-app/src/main/resources"

APP_SERVICE = "app"
WAIVER = "compose-default-ok:"

SERVICE_HEAD = re.compile(r"^  ([A-Za-z0-9_.-]+):\s*$")
ENV_ENTRY = re.compile(r"^\s{6,}([A-Za-z_][A-Za-z0-9_]*):\s*(.*?)\s*$")
ENV_LIST_ITEM = re.compile(r"^\s{6,}-\s*([A-Za-z_][A-Za-z0-9_]*)=(.*?)\s*$")


@dataclass(frozen=True)
class EnvRow:
    line: int
    name: str
    value: str
    waiver: str  # 上一行 `# compose-default-ok: 理由` 的理由，没有则空串


def split_placeholder(text: str, start: int) -> tuple[str, str | None, int]:
    """`text[start]` 指向 `$`，返回 (变量名, 默认值或 None, 右花括号之后的位置)。"""
    i, depth = start + 2, 1
    while i < len(text) and depth:
        if text.startswith("${", i):
            depth += 1
            i += 2
            continue
        if text[i] == "}":
            depth -= 1
        i += 1
    var, sep, default = text[start + 2:i - 1].partition(":")
    if sep and default.startswith("-"):
        # compose 允许 ${X:-默认值} 与 ${X-默认值} 两种写法，`-` 只是语法
        default = default[1:]
    return var, (default if sep else None), i


def expand(value: str, depth: int = 0) -> str:
    """把嵌套默认值展开成字面量：`${YICHEN_GATEWAYS:${YICHEN_GATEWAY:fake}}` → `fake`。

    内层没有默认值的占位符展开成本脚本的哨兵 `<裸>`——这种情况由 ADR 0144 的检查负责，
    这里不重复判，只要两边写法一致就算一致。
    """
    if "${" not in value or depth > 8:
        return value
    out: list[str] = []
    i = 0
    while i < len(value):
        j = value.find("${", i)
        if j < 0:
            out.append(value[i:])
            break
        out.append(value[i:j])
        _, default, end = split_placeholder(value, j)
        out.append("<裸>" if default is None else expand(default, depth + 1))
        i = end
    return "".join(out)


def normalize(value: str) -> str:
    """比较前的标准化：去引号、去首尾空格、布尔统一小写。"""
    text = value.strip().strip("'\"")
    return {"TRUE": "true", "True": "true", "FALSE": "false", "False": "false"}.get(text, text)


def compose_env() -> list[EnvRow]:
    """返回 app 服务 `environment` 下的每一行，兼容映射与 `- NAME=value` 列表两种写法。"""
    lines = COMPOSE.read_text(encoding="utf-8").split("\n")
    start = next(
        (i for i, raw in enumerate(lines) if raw.rstrip() == f"  {APP_SERVICE}:"),
        None,
    )
    if start is None:
        sys.exit(f"[FAIL] docker-compose.yml 里找不到服务 `{APP_SERVICE}`（服务改名了？）")

    rows: list[EnvRow] = []
    in_env = False
    for i in range(start + 1, len(lines)):
        raw = lines[i]
        if SERVICE_HEAD.match(raw):
            break  # 下一个服务，app 段结束
        body = raw.strip()
        if not body or body.startswith("#"):
            continue
        indent = len(raw) - len(raw.lstrip(" "))
        if indent <= 4:
            in_env = body == "environment:"
            continue
        if not in_env:
            continue
        entry = ENV_ENTRY.match(raw) or ENV_LIST_ITEM.match(raw)
        if entry:
            rows.append(EnvRow(i + 1, entry.group(1), entry.group(2), waiver_above(lines, i)))
    return rows


def waiver_above(lines: list[str], index: int) -> str:
    """该行上一行若是豁免注释，返回理由（可能为空串）。"""
    if index == 0:
        return ""
    above = lines[index - 1].strip()
    if not above.startswith("#"):
        return ""
    marker = above.find(WAIVER)
    return "" if marker < 0 else above[marker + len(WAIVER):].strip()


def yml_env_names() -> set[str]:
    """application*.yml 里所有 `${NAME...}` 的变量名。"""
    names: set[str] = set()
    for path in sorted(RESOURCES.glob("application*.yml")):
        names.update(
            var for var, _, _ in placeholders(path.read_text(encoding="utf-8"))
        )
    return names


def placeholders(text: str):
    """逐个吐出 (变量名, 默认值或 None, 结束位置)。"""
    i = 0
    while True:
        j = text.find("${", i)
        if j < 0:
            return
        var, default, end = split_placeholder(text, j)
        yield var, default, end
        i = end


def yml_defaults() -> dict[str, str]:
    """application*.yml 里每个 `${NAME:默认值}` 的默认值（同名取第一次出现的）。"""
    defaults: dict[str, str] = {}
    for path in sorted(RESOURCES.glob("application*.yml")):
        for var, default, _ in placeholders(path.read_text(encoding="utf-8")):
            if default is not None:
                defaults.setdefault(var, default)
    return defaults


def check_reachable(rows: list[EnvRow], known: set[str]) -> bool:
    orphans = [r for r in rows if r.name not in known]
    if not orphans:
        print(
            f"[OK] `{APP_SERVICE}` 服务的 {len(rows)} 个环境变量全部被 application*.yml 读到："
            f"yml 共 {len(known)} 个 ${{NAME}} 占位符"
        )
        return True
    print(f"[FAIL] {len(orphans)} 个环境变量在 application*.yml 里没有对应占位符（设了不会被读到）：")
    for row in orphans:
        print(f"  - docker-compose.yml:{row.line}  {row.name}")
    print("\n两种修法：yml 里补 `${NAME:默认值}`；或删掉 compose 里这个多写的变量。")
    return False


def check_defaults(rows: list[EnvRow], defaults: dict[str, str]) -> bool:
    compared = drifted = waived = skipped = 0
    problems: list[str] = []
    stale: list[str] = []
    for row in rows:
        if not (row.value.startswith("${") and row.value.endswith("}")):
            skipped += 1  # 字面量（DB_URL 等），与 yml 不同源，不比较
            continue
        ref, compose_default, _ = split_placeholder(row.value, 0)
        if compose_default is None or ref != row.name:
            skipped += 1  # `${OTHER:-x}`、`${NAME}` 这类形态没有可比的两边默认值
            continue
        compared += 1
        yml_default = defaults.get(row.name)
        left = normalize(expand(yml_default)) if yml_default is not None else None
        right = normalize(expand(compose_default))
        if left == right:
            if row.waiver:
                stale.append(f"docker-compose.yml:{row.line}  {row.name}")
            continue
        if row.waiver:
            waived += 1
            continue
        drifted += 1
        problems.append(f"docker-compose.yml:{row.line}  {row.name}：yml={left!r} compose={right!r}")

    if problems:
        print(f"[FAIL] {drifted} 个变量的默认值两边不一致（spring-boot:run 与 compose up 行为会不同）：")
        for line in problems:
            print(f"  - {line}")
        print(
            "\n对齐两边；若差异是故意的，在该行上一行写 `# compose-default-ok: 理由`。"
        )
        return False

    if stale:
        print(f"[FAIL] {len(stale)} 处豁免标记是多余的（两边默认值其实一致，标记该删）：")
        for line in stale:
            print(f"  - {line}")
        return False

    agreed = compared - waived
    print(
        f"[OK] 比较了 {compared} 个变量：{agreed} 个两边默认值一致，"
        f"{waived} 处已申明差异，{skipped} 个是字面量或非同引用形态不比较"
    )
    return True


def main() -> int:
    rows = compose_env()
    if not rows:
        sys.exit(f"[FAIL] `{APP_SERVICE}` 服务的 environment 里一个变量都没解析到（写法变了？）")
    known = yml_env_names()
    if not known:
        sys.exit("[FAIL] application*.yml 里一个 ${NAME} 占位符都没解析到（写法变了？）")
    defaults = yml_defaults()
    if not defaults:
        sys.exit("[FAIL] application*.yml 里一个 ${NAME:默认值} 都没解析到（写法变了？）")

    reachable = check_reachable(rows, known)
    consistent = check_defaults(rows, defaults)
    return 0 if reachable and consistent else 1


if __name__ == "__main__":
    sys.exit(main())
