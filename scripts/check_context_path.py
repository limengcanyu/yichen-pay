#!/usr/bin/env python3
"""校验请求路径口径唯一：自研过滤器一律按「剥离 context-path 后的路径」判定（ADR 0202）。

背景：`HttpServletRequest#getRequestURI()` 返回**含 context-path** 的完整路径，而 Spring Security 的
`requestMatchers` 匹配的是 servletPath 域（不含 context-path）。四个自研过滤器此前全用
`getRequestURI()` 判前缀，而 `server.servlet.context-path` 从来没在 yml 里写过（恒为空），两个口径
恰好同值——「不一致」这件事没有任何测试或脚本碰到过。

一旦它非空（应用挂在 `/pay` 下）：`getRequestURI()` 变成 `/pay/api/payments`，`ApiPaths.matches`
判不中，`shouldNotFilter` 返回 `true`，**四个守卫同时静默跳过**——开放 API 的 API Key 鉴权
（Security 那条 `anyRequest().permitAll()` 本来就不管 `/api/**`）、IP 限流、商户配额、
Actuator 运维密钥保护。实测：`/pay/api/payments` 无 Key 返回 404（看起来就是「这单不存在」）、
`/pay/actuator/prometheus` 无密钥返回 200（含商户维度指标对外可读），而构建全绿。

判定分六段：

  R1 口径单一：`app/src/main` 下除 `RequestPaths` 外不得出现 `getRequestURI()` / `getServletPath()`
     用于判路径。
  R2 配置声明：yml 必须显式声明 `server.servlet.context-path`，默认值必须为空。
  R3 部署工件一致：compose healthcheck、Prometheus `metrics_path`、`smoke.sh`、`e2e.sh` 的路径必须等于
     `context-path + base-path` 后接 `/health` 或 `/prometheus`（挂前缀时这四处会同时打错）。
  R4 剥离点唯一：全仓 `getContextPath()` 只允许出现在 `RequestPaths`。
  R5 健康检查豁免同源：`ActuatorSecurityFilter` 的 `isHealth(...)` 实参必须是 `RequestPaths.path(...)`。
  R6 自证计数（ADR 0165）：过滤器 ≥ 4、`RequestPaths.path(` 调用 ≥ 4、`getRequestURI()` 残留 0。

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
REQUEST_PATHS = APP_JAVA / "security/RequestPaths.java"
ACTUATOR_FILTER = APP_JAVA / "security/ActuatorSecurityFilter.java"
COMPOSE = ROOT / "docker-compose.yml"
PROMETHEUS = ROOT / "deploy/observability/prometheus.yml"
SMOKE = ROOT / "scripts/smoke.sh"
E2E = ROOT / "scripts/e2e.sh"

MIN_FILTERS = 4
MIN_CALLS = 4

YML_CONTEXT = re.compile(r"^(\s*)context-path:\s*(\S+)\s*$", re.MULTILINE)
YML_BASE_PATH = re.compile(r"^(\s*)base-path:\s*(\S+)\s*$", re.MULTILINE)
COMPOSE_PATH = re.compile(r"localhost:(\d+)(/[^\s\"]+)")
PROMETHEUS_PATH = re.compile(r"metrics_path:\s*(\S+)")
SMOKE_PATH = re.compile(r"\$BASE_URL(/[^\s\"']+)")
E2E_PATH = re.compile(r"request\s+GET\s+(/\S+)")
FILTER_CLASS = re.compile(r"extends\s+OncePerRequestFilter")
PATH_CALL = re.compile(r"RequestPaths\.path\(")
IS_HEALTH_ARG = re.compile(r"isHealth\(\s*([^)]*)\)")
RAW_PATH_READ = re.compile(r"\.(getRequestURI|getServletPath)\(\)")
CONTEXT_READ = re.compile(r"\.getContextPath\(\)")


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


def strip_hash_comments(src: str) -> str:
    return "\n".join(line.split(" #")[0] if line.lstrip().startswith("#") else line for line in src.split("\n"))


def normalize(raw: str) -> str:
    value = (raw or "").strip().strip("'\"")
    if not value or value == "/":
        return ""
    if not value.startswith("/"):
        value = "/" + value
    return value.rstrip("/") if value != "/" else value


def placeholder_default(raw: str) -> str:
    if raw.startswith("${") and raw.endswith("}"):
        inside = raw[2:-1]
        return inside.split(":", 1)[1] if ":" in inside else ""
    return raw


def read_yml(regex: re.Pattern[str]) -> tuple[str, bool]:
    hit = regex.search(YML.read_text(encoding="utf-8"))
    if not hit:
        return "", False
    return normalize(placeholder_default(hit.group(2))), True


def main() -> int:
    problems: list[str] = []

    context, context_declared = read_yml(YML_CONTEXT)
    base, base_declared = read_yml(YML_BASE_PATH)
    guard = base or "/actuator"

    # R2 配置声明
    if not context_declared:
        problems.append(
            "R2 application.yml 没有显式声明 server.servlet.context-path：它一旦非空，四个守卫会静默跳过（ADR 0202）")
    elif context:
        problems.append(
            f"R2 server.servlet.context-path 的默认值是 {context}（必须为空）：部署工件（healthcheck / "
            "Prometheus / smoke.sh / e2e.sh）写的都是无前缀绝对路径，非空会同时打错")

    # R1 口径单一 / R4 剥离点唯一 / R6 计数
    filters = 0
    calls = 0
    for path in sorted(APP_JAVA.rglob("*.java")):
        text = strip_comments(path.read_text(encoding="utf-8"))
        if FILTER_CLASS.search(text):
            filters += 1
        calls += len(PATH_CALL.findall(text))
        if path == REQUEST_PATHS:
            continue
        for hit in RAW_PATH_READ.findall(text):
            problems.append(
                f"R1 {path.name} 用 {hit}() 判路径：context-path 非空时前缀判不中，守卫会整个跳过，"
                "必须改用 RequestPaths.path(request)")
        if CONTEXT_READ.search(text):
            problems.append(
                f"R4 {path.name} 自己读 getContextPath()：剥离只允许发生在 RequestPaths，两处规范化规则迟早分叉")

    # R5 健康检查豁免同源
    actuator_text = strip_comments(ACTUATOR_FILTER.read_text(encoding="utf-8"))
    arg = IS_HEALTH_ARG.search(actuator_text)
    if not arg:
        problems.append("R5 ActuatorSecurityFilter 里没有 isHealth(...) 调用，脚本没咬住")
    else:
        actual = arg.group(1).strip()
        if "RequestPaths.path(" in actual:
            sourced = True
        elif re.fullmatch(r"[A-Za-z_]\w*", actual):
            sourced = bool(
                re.search(rf"(?:String|var)\s+{re.escape(actual)}\s*=\s*RequestPaths\.path\(", actuator_text))
        else:
            sourced = False
        if not sourced:
            problems.append(
                f"R5 ActuatorSecurityFilter 的 isHealth 实参是 {actual}，必须直接是 RequestPaths.path(...) 或"
                "由它赋值的局部变量：只改 matches 忘了 isHealth，健康检查会被打成 401")

    # R3 部署工件一致
    prefix = context
    expected_health = f"{prefix}{guard}/health"
    expected_metrics = f"{prefix}{guard}/prometheus"
    deploy_points = 0

    def check(origin: str, path: str | None, expected: str, kind: str) -> None:
        nonlocal deploy_points
        if path is None:
            return
        deploy_points += 1
        if path.rstrip("/") != expected:
            problems.append(
                f"R3 {origin} 的{kind}路径是 {path}，与 context-path + base-path 推出的 {expected} 不一致："
                "挂前缀或改 base-path 时这四处必须一起改")

    compose_hit = COMPOSE_PATH.search(strip_hash_comments(COMPOSE.read_text(encoding="utf-8")))
    check("docker-compose.yml", compose_hit.group(2) if compose_hit else None, expected_health, "健康检查")

    prom_hit = PROMETHEUS_PATH.search(PROMETHEUS.read_text(encoding="utf-8"))
    check("deploy/observability/prometheus.yml", prom_hit.group(1) if prom_hit else None, expected_metrics, "抓取")

    smoke_hit = SMOKE_PATH.search(SMOKE.read_text(encoding="utf-8"))
    check("scripts/smoke.sh", smoke_hit.group(1) if smoke_hit else None, expected_health, "健康探测")

    e2e_hit = E2E_PATH.search(E2E.read_text(encoding="utf-8"))
    check("scripts/e2e.sh", e2e_hit.group(1) if e2e_hit else None, expected_health, "健康探测")

    # R6 自证计数
    if filters < MIN_FILTERS:
        problems.append(f"R6 只解析到 {filters} 个 OncePerRequestFilter（下限 {MIN_FILTERS}）：正则没咬住")
    if calls < MIN_CALLS:
        problems.append(
            f"R6 只解析到 {calls} 处 RequestPaths.path( 调用（下限 {MIN_CALLS}）：说明还有过滤器在用自己的路径口径")
    if not base_declared:
        problems.append("R6 application.yml 里没有 base-path 声明，R3 的派生值不可信")

    if problems:
        for p in problems:
            print(f"[FAIL] {p}")
        print(
            f"[FAIL] 请求路径口径：context-path {context or '（空）'} / base {guard} / "
            f"过滤器 {filters} / RequestPaths.path 调用 {calls} / 部署点 {deploy_points}（ADR 0202）")
        return 1

    print(
        f"[OK] 请求路径口径单一：{filters} 个 OncePerRequestFilter 里 {calls} 处路径判定全部走 "
        f"RequestPaths.path（剥掉 context-path），裸 getRequestURI() 残留 0；context-path 默认空且已显式声明；"
        f"四个部署工件与 context-path + base-path（{guard}）一致；health 豁免同源（ADR 0202）")
    return 0


if __name__ == "__main__":
    sys.exit(main())
