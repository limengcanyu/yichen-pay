#!/usr/bin/env python3
"""校验 Actuator 的对外路径只有一份来源，且四处部署工件与它一致（ADR 0199）。

背景：`/actuator` 这个前缀原先硬编码在九处——安全侧三处（`ActuatorSecurityFilter` 判「是不是
Actuator」、`ConsoleSecurityConfig` 的 CSRF 放行与 health 的 `permitAll`、`SpaFallbackResourceResolver`
的「保持 404」清单），部署侧四处（compose healthcheck、Prometheus `metrics_path`、`smoke.sh`、
`e2e.sh`），而 `management.endpoints.web.base-path` 从来没在 yml 里写过。

一旦有人加上 `management.endpoints.web.base-path: /manage`，九处同时静默失效，且失败方向最糟：
运维密钥保护不再命中 `/manage/prometheus`（商户维度指标对外裸奔）、该路径被 SPA 回退成
`index.html`（200 + HTML，只判状态码的探针以为活着）、compose healthcheck 与 `smoke.sh` 打 404、
Prometheus 抓不到导致 `ServiceDown` 误报。`./mvnw verify` 对此全绿：测试不加载部署工件，
ADR 0143 的配置守卫只认 `yichen.*`，ADR 0148 只守观测栈内部引用。

判定分六段：

  R1 单一来源：`yichen-pay-app/src/main` 下除 `ActuatorPaths` 外不得出现 `/actuator` 字面量。
  R2 配置声明：yml 必须显式声明 `management.endpoints.web.base-path`，且它的默认值与
     `ActuatorPaths` 的 `@Value` 默认值一致。
  R3 部署工件一致：compose healthcheck、Prometheus `metrics_path`、`smoke.sh`、`e2e.sh` 里的路径
     必须等于 `base + /health`（健康）或 `base + /prometheus`（抓取）。
  R4 抓取端点已暴露：`metrics_path` 的末段必须在 `management.endpoints.web.exposure.include` 里。
  R5 消费者引用：三个 Java 消费者都必须引用 `ActuatorPaths`，不许自己再取前缀。
  R6 自证计数（ADR 0165）：部署工件里解析到的路径点 ≥ 4、消费者 ≥ 3，任一侧退化为 0 不许报 OK。

只读脚本，不修改任何文件。CI 在 test job 里运行。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
APP_MAIN = ROOT / "yichen-pay-app/src/main"
APP_JAVA = APP_MAIN / "java/io/github/rock/yichen/pay/app"
YML = APP_MAIN / "resources/application.yml"
PATHS_FILE = APP_JAVA / "security/ActuatorPaths.java"
COMPOSE = ROOT / "docker-compose.yml"
PROMETHEUS = ROOT / "deploy/observability/prometheus.yml"
SMOKE = ROOT / "scripts/smoke.sh"
E2E = ROOT / "scripts/e2e.sh"

CONSUMERS = [
    APP_JAVA / "security/ActuatorSecurityFilter.java",
    APP_JAVA / "console/ConsoleSecurityConfig.java",
    APP_JAVA / "console/SpaFallbackResourceResolver.java",
]

MIN_DEPLOY_POINTS = 4
MIN_CONSUMERS = 3

ACTUATOR_LITERAL = re.compile(r'"(/actuator(?:/[^"]*)?)"')
YML_BASE_PATH = re.compile(r"^(\s*)base-path:\s*(\S+)\s*$", re.MULTILINE)
VALUE_DEFAULT = re.compile(
    r'@Value\(\s*"\$\{management\.endpoints\.web\.base-path:([^}]*)\}"\s*\)')
YML_EXPOSURE = re.compile(r"include:\s*(.+)$", re.MULTILINE)
COMPOSE_PATH = re.compile(r"localhost:(\d+)(/[^\s\"]+)")
PROMETHEUS_PATH = re.compile(r"metrics_path:\s*(\S+)")
SMOKE_PATH = re.compile(r"\$BASE_URL(/[^\s\"']+)")
E2E_PATH = re.compile(r"request\s+GET\s+(/\S+)")


def strip_comments(src: str) -> str:
    out: list[str] = []
    i = 0
    while i < len(src):
        c = src[i]
        if c in "\"'":
            quote = c
            j = i + 1
            while j < len(src):
                if src[j] == "\\":
                    j += 2
                    continue
                if src[j] == quote:
                    j += 1
                    break
                j += 1
            out.append(src[i:j])
            i = j
            continue
        if src.startswith("//", i):
            j = src.find("\n", i)
            i = len(src) if j < 0 else j
            continue
        if src.startswith("/*", i):
            j = src.find("*/", i + 2)
            i = len(src) if j < 0 else j + 2
            continue
        out.append(c)
        i += 1
    return "".join(out)


def strip_shell_comments(src: str) -> str:
    return "\n".join(line.split(" #")[0] if line.lstrip().startswith("#") else line for line in src.split("\n"))


def normalize(raw: str) -> str:
    value = (raw or "").strip().strip("'\"")
    if not value or value == "/":
        return ""
    if not value.startswith("/"):
        value = "/" + value
    return value.rstrip("/") if value != "/" else value


def read_yml_base_path() -> tuple[str, bool]:
    """返回 (默认值, 是否显式声明)。占位符写法取冒号后的默认值。"""
    text = YML.read_text(encoding="utf-8")
    hit = YML_BASE_PATH.search(text)
    if not hit:
        return "", False
    raw = hit.group(2)
    if raw.startswith("${") and raw.endswith("}"):
        inside = raw[2:-1]
        raw = inside.split(":", 1)[1] if ":" in inside else ""
    return normalize(raw), True


def read_code_default() -> str:
    text = PATHS_FILE.read_text(encoding="utf-8")
    hit = VALUE_DEFAULT.search(text)
    return normalize(hit.group(1)) if hit else ""


def read_exposure() -> list[str]:
    text = YML.read_text(encoding="utf-8")
    for line in text.split("\n"):
        if line.strip().startswith("include:") and "health" in line:
            return [item.strip().strip("'\"") for item in line.split(":", 1)[1].split(",") if item.strip()]
    return []


def main() -> int:
    problems: list[str] = []

    yml_base, declared = read_yml_base_path()
    code_default = read_code_default()

    # R2 配置声明
    if not declared:
        problems.append("R2 application.yml 没有显式声明 management.endpoints.web.base-path（ADR 0199）")
    elif not code_default:
        problems.append("R2 ActuatorPaths 解析不出 @Value 默认值，脚本没咬住")
    elif yml_base != code_default:
        problems.append(
            f"R2 yml 默认值 {yml_base or '（空）'} 与 ActuatorPaths 默认值 {code_default or '（空）'} 不一致："
            "运维改了 yml，代码里派生的路径却按另一套默认值算"
        )

    base = code_default or yml_base

    # R1 单一来源：除 ActuatorPaths 外不得再出现 /actuator 字面量
    for path in sorted(APP_MAIN.rglob("*.java")):
        if path == PATHS_FILE:
            continue
        text = strip_comments(path.read_text(encoding="utf-8"))
        literals = sorted(set(ACTUATOR_LITERAL.findall(text)))
        if literals:
            problems.append(
                f"R1 {path.name} 里又出现了 Actuator 路径字面量 {literals}，必须引用 ActuatorPaths")

    # R5 消费者引用
    referenced = 0
    for path in CONSUMERS:
        text = strip_comments(path.read_text(encoding="utf-8"))
        if "ActuatorPaths" not in text:
            problems.append(f"R5 {path.name} 没有引用 ActuatorPaths，说明它还在自己取前缀")
            continue
        referenced += 1

    # R3 部署工件一致
    expected_health = (base or "/actuator") + "/health"
    expected_metrics = (base or "/actuator") + "/prometheus"
    deploy_points = 0

    def check(origin: str, path: str, expected: str, kind: str) -> None:
        nonlocal deploy_points
        if path is None:
            return
        deploy_points += 1
        if path.rstrip("/") != expected:
            problems.append(
                f"R3 {origin} 的{kind}路径是 {path}，与 base-path 推出的 {expected} 不一致："
                "改 base-path 时这里必须一起改")

    compose_text = strip_shell_comments(COMPOSE.read_text(encoding="utf-8"))
    compose_hit = COMPOSE_PATH.search(compose_text)
    check("docker-compose.yml", compose_hit.group(2) if compose_hit else None, expected_health, "健康检查")

    prom_text = PROMETHEUS.read_text(encoding="utf-8")
    prom_hit = PROMETHEUS_PATH.search(prom_text)
    check("deploy/observability/prometheus.yml", prom_hit.group(1) if prom_hit else None, expected_metrics, "抓取")

    smoke_text = SMOKE.read_text(encoding="utf-8")
    smoke_hit = SMOKE_PATH.search(smoke_text)
    check("scripts/smoke.sh", smoke_hit.group(1) if smoke_hit else None, expected_health, "健康探测")

    e2e_text = E2E.read_text(encoding="utf-8")
    e2e_hit = E2E_PATH.search(e2e_text)
    check("scripts/e2e.sh", e2e_hit.group(1) if e2e_hit else None, expected_health, "健康探测")

    # R4 抓取端点必须已暴露
    if prom_hit:
        endpoint = prom_hit.group(1).rstrip("/").rsplit("/", 1)[-1]
        exposure = read_exposure()
        if endpoint not in exposure:
            problems.append(
                f"R4 Prometheus 抓 /{endpoint}，但 management.endpoints.web.exposure.include 只有 "
                f"{exposure}：抓取会 404")

    # R6 自证计数
    if deploy_points < MIN_DEPLOY_POINTS:
        problems.append(
            f"R6 只解析到 {deploy_points} 处部署工件路径（下限 {MIN_DEPLOY_POINTS}），正则失效不应报 OK")
    if referenced < MIN_CONSUMERS:
        problems.append(f"R6 只有 {referenced} 个 Java 消费者引用 ActuatorPaths（下限 {MIN_CONSUMERS}）")

    if problems:
        for p in problems:
            print(f"[FAIL] {p}")
        print(f"[FAIL] Actuator 路径 base={base or '（未解析）'} / 部署点 {deploy_points} / 消费者 {referenced}（ADR 0199）")
        return 1

    print(
        f"[OK] Actuator 路径单一来源：base {base}、健康 {expected_health}、抓取 {expected_metrics}；"
        f"四个部署工件（compose / Prometheus / smoke.sh / e2e.sh）与它一致，{referenced} 个 Java 消费者都引用 "
        "ActuatorPaths，抓取端点已在 exposure 里（ADR 0199）"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
