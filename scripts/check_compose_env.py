#!/usr/bin/env python3
"""docker-compose.yml 里给 app 容器设的每个环境变量，都必须在 application.yml 里被读到（ADR 0145）。

背景：一条配置要穿过三跳才生效——`application.yml` 的 `${NAME:默认值}` → `docker-compose.yml` 的
`environment` → 容器里的进程环境。ADR 0143 守了「yml 的键有人读」，ADR 0144 守了「裸占位符有定义」，
但**中间这一跳没人守**：compose 里把 `YICHEN_API_KEY` 拼成 `YICHEN_API_KYE` 时，容器照样启动、
健康检查照样 UP，只是 yml 的占位符取到空默认值——**API 鉴权被静默关掉**。

校验只做一个方向：**compose → yml**。yml 里声明了 `${NAME:默认值}` 而 compose 没设是合法的
（本地直接 `./mvnw spring-boot:run` 就用默认值），所以反向不查。

退出码：0 全部被读到；1 存在 compose 设了但 yml 不读的变量。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
COMPOSE = ROOT / "docker-compose.yml"
RESOURCES = ROOT / "yichen-pay-app/src/main/resources"

# compose 里的应用服务名；只有它的 environment 是交给 Spring 的
APP_SERVICE = "app"

# `${NAME}` / `${NAME:默认值}` / `${NAME:-默认值}`：只看变量名
ENV_PLACEHOLDER = re.compile(r"\$\{([A-Za-z_][A-Za-z0-9_]*)")
SERVICE_HEAD = re.compile(r"^  ([A-Za-z0-9_.-]+):\s*$")
ENV_ENTRY = re.compile(r"^\s{6,}([A-Za-z_][A-Za-z0-9_]*):")
ENV_LIST_ITEM = re.compile(r"^\s{6,}-\s*([A-Za-z_][A-Za-z0-9_]*)=")


def compose_env() -> list[tuple[int, str]]:
    """返回 app 服务 `environment` 下的 (行号, 变量名)，兼容映射与 `- NAME=value` 列表两种写法。"""
    lines = COMPOSE.read_text(encoding="utf-8").split("\n")
    start = next(
        (i for i, raw in enumerate(lines) if raw.rstrip() == f"  {APP_SERVICE}:"),
        None,
    )
    if start is None:
        sys.exit(f"[FAIL] docker-compose.yml 里找不到服务 `{APP_SERVICE}`（服务改名了？）")

    found: list[tuple[int, str]] = []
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
            found.append((i + 1, entry.group(1)))
    return found


def yml_env_names() -> set[str]:
    """application*.yml 里所有 `${NAME...}` 的变量名。"""
    names: set[str] = set()
    for path in sorted(RESOURCES.glob("application*.yml")):
        names.update(ENV_PLACEHOLDER.findall(path.read_text(encoding="utf-8")))
    return names


def main() -> int:
    envs = compose_env()
    if not envs:
        sys.exit(f"[FAIL] `{APP_SERVICE}` 服务的 environment 里一个变量都没解析到（写法变了？）")
    known = yml_env_names()
    if not known:
        sys.exit("[FAIL] application*.yml 里一个 ${NAME} 占位符都没解析到（写法变了？）")

    orphans = [(line, name) for line, name in envs if name not in known]
    if orphans:
        print(f"[FAIL] {len(orphans)} 个环境变量在 application*.yml 里没有对应占位符（设了不会被读到）：")
        for line, name in orphans:
            print(f"  - docker-compose.yml:{line}  {name}")
        print("\n两种修法：yml 里补 `${NAME:默认值}`；或删掉 compose 里这个多写的变量。")
        return 1

    print(
        f"[OK] `{APP_SERVICE}` 服务的 {len(envs)} 个环境变量全部被 application*.yml 读到："
        f"yml 共 {len(known)} 个 ${{NAME}} 占位符"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
