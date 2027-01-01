#!/usr/bin/env python3
"""服务监听端口只有一份来源：镜像、编排、观测、脚本与文档必须与 `server.port` 一致（ADR 0231）。

`yichen-pay-app/src/main/resources/application.yml` 的 `server.port` 是应用监听端口的唯一事实。
但这个数字在仓库里还被手抄到了十几处：

  * `Dockerfile` 的 `EXPOSE 8080`、`docker-compose.yml` app 的 `8080:8080` 与 healthcheck 的
    `localhost:8080/actuator/health`、`deploy/observability/prometheus.yml` 的 `targets: ["app:8080"]`
    以及 ServiceDown 告警与测试文案里的 `app:8080`；
  * `scripts/smoke.sh` 的默认宿主端口与容器端口映射、`scripts/e2e.sh` 的默认 `BASE_URL`；
  * `docs/openapi.yaml` 的 `servers[0].url`、`docs/operations.md` 的操作入口表 / 配置参考 /
    排障入口、`README.md` 与 `docs/sdk.md` 的 SDK 示例、`docs/security-audit.md` 的验证命令。

把 `server.port` 从 8080 改成 8081 时，任何一处没跟着改都是静默的：镜像 `EXPOSE` 只是声明、
compose 写 `8080:8080` 会把流量送到没人监听的容器端口，healthcheck 打 8080 直接 unhealthy
（app 自己还活着，而 `docker compose up` 卡在等待健康）；Prometheus 抓 `app:8080` 失败只表现成
`ServiceDown`，告警文案还让值班去看 `app:8080`；smoke / e2e 默认打 8080 报连不上；OpenAPI 与
文档把调用方引到旧端口。`.mvnw verify` 对这些部署工件一无所知。ADR 0211 / 0212 只守 quickstart
与 README 里「带路径的 localhost:PORT」，Dockerfile、compose、观测栈、脚本和其余文档没有守卫。

判定分七段：

  R1 配置单源：`application.yml` 的 `server.port` 必须是 1..65535 的整数字面量，或
     `${ENV:默认端口}` 且默认端口是整数；取这个值作为唯一期望 `port`。
  R2 镜像与编排：`Dockerfile` 的 `EXPOSE` 恰好 1 个端口且等于 `port`；`docker-compose.yml` 的
     app 服务端口映射恰好 1 条，宿主端口与容器端口都等于 `port`；app healthcheck 的
     `http://localhost:端口/...` 恰好 1 处且端口等于 `port`。
  R3 观测栈：`prometheus.yml` 的静态 target 里恰好 1 个 `app:端口` 且等于 `port`；
     全部告警规则文件（`alerts*.yml` 排除 `alerts_test*`）合计恰好 1 处 `app:端口`、
     全部告警测试文件（`alerts_test*.yml`）合计恰好 1 处 `app:端口`，且都等于 `port`。
  R4 运行脚本：`smoke.sh` 的 `PORT="${PORT:-端口}"` 默认值与 `-p "...:${PORT}:端口"` 的容器端口、
     `e2e.sh` 的 `BASE_URL="${BASE_URL:-http://localhost:端口}"` 各自恰好 1 处且等于 `port`。
  R5 契约与文档：`openapi.yaml` 的 `servers` 里至少 1 条 localhost / 127.0.0.1 地址且端口等于
     `port`；`docs/operations.md` 六处端口锚点、`README.md` 四处现行示例锚点、`docs/sdk.md`
     的 `.baseUrl(...)` 各恰好命中 1 次且捕获的全部端口等于 `port`；`docs/security-audit.md` 里
     每处 `localhost:端口` 都等于 `port`。
  R6 自证下限（ADR 0165）：Dockerfile EXPOSE ≥ 1、compose 端口事实 ≥ 3、观测 `app` 端口 ≥ 3、
     脚本端口事实 ≥ 3、运维 / README / SDK 文档端口捕获 ≥ 13、OpenAPI localhost 地址 ≥ 1、
     安全审计文档端口 ≥ 3、开发端口事实 ≥ 3、应用端口消费者 ≥ 9；文件缺失 / YAML 解析失败 /
     端口不是整数 / 低于下限退出码 2，任一处端口不一致或锚点命中 0 / ≥ 2 次退出码 1。
  R7 开发代理与压测默认地址（ADR 0234）：`yichen-pay-console/vite.config.ts` 的
     `server.port` 是控制台开发端口的唯一来源，代理 `/api` 的 `target` 端口必须等于 `server.port`；
     `scripts/load-test.js` 的默认 `BASE_URL`、`README.md` 的 `npm run dev` 注释与 k6 Docker 示例、
     `docs/quickstart.md` 的开发地址 / 代理端口 / 默认监听端口、README「直接对外暴露」与安全审计
     两处裸端口文案，必须分别等于开发端口或应用端口。

只读脚本，不修改任何文件。第 74 个脚本 `check_server_port.py`，CI 在 docs job 里运行
（紧随 `check_readme_examples.py` 之后，位于安装文档依赖之后）。
退出码：0 全部一致；1 存在不一致；2 解析退化。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

import yaml

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "scripts"))
import observability_rule_files as obs_rules  # noqa: E402  规则文件清单的唯一来源（ADR 0240）
APP_YML = ROOT / "yichen-pay-app/src/main/resources/application.yml"
DOCKERFILE = ROOT / "Dockerfile"
COMPOSE = ROOT / "docker-compose.yml"
PROM_YML = ROOT / "deploy/observability/prometheus.yml"
OBS_DIR = ROOT / "deploy/observability"
ALERT_RULE_FILES = obs_rules.rule_files()
ALERT_TEST_FILES = sorted(OBS_DIR.glob("alerts_test*.yml"))
SMOKE = ROOT / "scripts/smoke.sh"
E2E = ROOT / "scripts/e2e.sh"
OPENAPI = ROOT / "docs/openapi.yaml"
OPS_DOC = ROOT / "docs/operations.md"
README = ROOT / "README.md"
SDK_DOC = ROOT / "docs/sdk.md"
SECURITY_DOC = ROOT / "docs/security-audit.md"
VITE_CONFIG = ROOT / "yichen-pay-console/vite.config.ts"
LOAD_TEST = ROOT / "scripts/load-test.js"
QUICKSTART = ROOT / "docs/quickstart.md"

# 文档里的端口锚点：(说明, 文件, 正则)；每个正则恰好命中 1 次，所有捕获组都必须是期望端口
DOC_ANCHORS = [
    (
        "docs/operations.md 本地启动表应用地址",
        OPS_DOC,
        r"\|\s*应用\s*\|\s*http://127\.0\.0\.1:(\d+)\s*\|",
    ),
    (
        "docs/operations.md 配置参考 server.port",
        OPS_DOC,
        r"\|\s*`server\.port`\s*\|\s*`(\d+)`\s*\|",
    ),
    (
        "docs/operations.md smoke 默认端口说明",
        OPS_DOC,
        r"`PORT` 只改宿主端口（默认 (\d+)），容器内始终 (\d+)",
    ),
    (
        "docs/operations.md context-path 部署工件表",
        OPS_DOC,
        r"`docker-compose\.yml`\s*\|\s*app 的 `healthcheck\.test` 里 `localhost:(\d+)<context-path>/actuator/health`",
    ),
    (
        "docs/operations.md Prometheus curl 示例",
        OPS_DOC,
        r'curl -s -H "X-Actuator-Key: \$YICHEN_ACTUATOR_API_KEY" http://localhost:(\d+)/actuator/prometheus',
    ),
    (
        "docs/operations.md 排障 Prometheus 目标端口",
        OPS_DOC,
        r"端口为容器内 (\d+)，\s*\n\s*不要填 `127\.0\.0\.1:(\d+)`",
    ),
    (
        "README.md SDK baseUrl",
        README,
        r'\.baseUrl\("http://localhost:(\d+)"\)',
    ),
    (
        "README.md 启动后访问地址",
        README,
        r"启动后访问 `http://localhost:(\d+)`",
    ),
    (
        "README.md BASE_URL 宿主机改写示例",
        README,
        r"`BASE_URL` 改为 `http://localhost:(\d+)`",
    ),
    (
        "README.md e2e 默认地址注释",
        README,
        r"# 默认 http://localhost:(\d+)",
    ),
    (
        "docs/sdk.md SDK baseUrl",
        SDK_DOC,
        r'\.baseUrl\("http://localhost:(\d+)"\)',
    ),
]

MIN_DOCKER_PORTS = 1
MIN_COMPOSE_PORTS = 3
MIN_OBS_APP_TOKENS = 3
MIN_SCRIPT_PORTS = 3
MIN_DOC_PORTS = 13
MIN_OPENAPI_SERVER_URLS = 1
MIN_SECURITY_PORTS = 3
MIN_DEV_PORTS = 3
MIN_CONSUMER_PORTS = 9

# 开发 / 代理 / 压测的额外文档锚点：(说明, 文件, 正则)，捕获组都是应用端口
APP_DOC_ANCHORS = [
    (
        "README.md k6 Docker BASE_URL 示例",
        README,
        r"-e BASE_URL=http://host\.docker\.internal:(\d+)",
    ),
    (
        "docs/quickstart.md 服务默认监听端口",
        QUICKSTART,
        r"服务默认监听 `(\d+)`，健康检查：",
    ),
    (
        "README.md 演示 Compose 对外暴露声明",
        README,
        r">\s*(\d+) 直接对外暴露",
    ),
    (
        "docs/security-audit.md H-1 裸端口文案",
        SECURITY_DOC,
        r"任何能访问 (\d+) 的调用方",
    ),
    (
        "docs/security-audit.md M-3 裸端口文案",
        SECURITY_DOC,
        r"`app` 的 (\d+) 仍对外发布",
    ),
]

# 同时含开发端口与应用端口的锚点：(说明, 文件, 正则)，group(1)=开发端口，group(2)=应用端口
MIXED_PORT_ANCHORS = [
    (
        "README.md npm run dev 注释",
        README,
        r"npm run dev\s+# http://localhost:(\d+)，/api 代理到 (\d+)",
    ),
    (
        "docs/quickstart.md 前端开发地址与代理",
        QUICKSTART,
        r"访问 `http://localhost:(\d+)`，`/api` 会代理到 (\d+)",
    ),
]

VITE_DEV_PORT = re.compile(r"server:\s*\{[^}]*?\bport:\s*(\d+)", re.S)
VITE_PROXY_TARGET = re.compile(
    r"['\"]/api['\"]\s*:\s*\{[^}]*?target:\s*['\"]http://localhost:(\d+)['\"]", re.S
)
LOAD_TEST_DEFAULT = re.compile(r"const BASE = __ENV\.BASE_URL \|\| 'http://localhost:(\d+)';")


def read_text(path: Path) -> str:
    if not path.exists():
        raise ValueError(f"文件不存在：{path.relative_to(ROOT)}")
    return path.read_text(encoding="utf-8")


def load_yaml(path: Path) -> object:
    try:
        return yaml.safe_load(read_text(path))
    except yaml.YAMLError as exc:
        raise ValueError(f"{path.name} YAML 解析失败：{exc}") from exc


def parse_server_port() -> int:
    data = load_yaml(APP_YML)
    if not isinstance(data, dict):
        raise ValueError("application.yml 顶层不是对象")
    server = data.get("server")
    if not isinstance(server, dict):
        raise ValueError("application.yml 里没有 server 段")
    raw = server.get("port")
    if isinstance(raw, bool):
        raise ValueError("server.port 不能是布尔值")
    if isinstance(raw, int):
        port = raw
    elif isinstance(raw, str):
        stripped = raw.strip()
        hit = re.fullmatch(r"\$\{[^}:]+:(\d+)\}", stripped) or re.fullmatch(r"(\d+)", stripped)
        if not hit:
            raise ValueError(f"server.port 形状不支持：{raw!r}")
        port = int(hit.group(1))
    else:
        raise ValueError(f"server.port 缺失或不是整数：{raw!r}")
    if not 1 <= port <= 65535:
        raise ValueError(f"server.port 不在 1..65535：{port}")
    return port


def parse_port_mapping(entry: object) -> tuple[int, int]:
    text = str(entry).strip().strip("'\"")
    text = text.split("/", 1)[0]
    parts = text.split(":")
    if len(parts) not in (2, 3):
        raise ValueError(f"compose 端口映射形状不支持：{entry!r}")
    host_part, container_part = parts[-2], parts[-1]
    if not host_part.isdigit() or not container_part.isdigit():
        raise ValueError(f"compose 端口映射不是静态端口：{entry!r}")
    return int(host_part), int(container_part)


def main() -> int:
    try:
        port = parse_server_port()
        dockerfile_text = read_text(DOCKERFILE)
        compose = load_yaml(COMPOSE)
        prom = load_yaml(PROM_YML)
        openapi = load_yaml(OPENAPI)
        vite_text = read_text(VITE_CONFIG)
        load_test_text = read_text(LOAD_TEST)
        texts = {
            path: read_text(path)
            for path in [
                *ALERT_RULE_FILES,
                *ALERT_TEST_FILES,
                SMOKE,
                E2E,
                OPS_DOC,
                README,
                SDK_DOC,
                SECURITY_DOC,
                QUICKSTART,
            ]
        }
        dev_port_hits = VITE_DEV_PORT.findall(vite_text)
        if len(dev_port_hits) != 1:
            raise ValueError(f"vite.config.ts 的 server.port 应恰好 1 处，实际是 {dev_port_hits}")
        dev_port = int(dev_port_hits[0])
        if not 1 <= dev_port <= 65535:
            raise ValueError(f"vite.config.ts 的 server.port 不在 1..65535：{dev_port}")
    except Exception as exc:  # noqa: BLE001 - 解析退化统一退出码 2
        print(f"[FAIL] 服务端口解析退化：{exc}")
        return 2

    problems: list[str] = []
    docker_ports = 0
    compose_ports = 0
    obs_app_tokens = 0
    script_ports = 0
    dev_ports = 1
    consumer_ports = 0
    openapi_ports: list[str] = []

    def check_port(label: str, raw: str, expected: int, source: str = "server.port") -> None:
        try:
            actual = int(raw)
        except ValueError as exc:
            raise ValueError(f"{label} 的端口不是整数：{raw!r}") from exc
        if actual != expected:
            problems.append(f"{label} 写 {actual}，{source} 是 {expected}")

    try:
        expose_tokens: list[str] = []
        for raw_line in dockerfile_text.splitlines():
            line = raw_line.strip()
            if not line or line.startswith("#"):
                continue
            if line.upper().startswith("EXPOSE "):
                expose_tokens.extend(line.split()[1:])
        if len(expose_tokens) != 1:
            problems.append(f"Dockerfile 的 EXPOSE 应恰好声明 1 个端口，实际是 {expose_tokens}")
        else:
            token = expose_tokens[0].split("/", 1)[0]
            if not token.isdigit():
                raise ValueError(f"Dockerfile 的 EXPOSE 不是整数端口：{expose_tokens[0]!r}")
            docker_ports += 1
            check_port("Dockerfile EXPOSE", token, port)

        # R2：compose app 的端口映射与 healthcheck
        if not isinstance(compose, dict) or not isinstance(compose.get("services"), dict):
            raise ValueError("docker-compose.yml 里没有 services")
        app = compose["services"].get("app")
        if not isinstance(app, dict):
            raise ValueError("docker-compose.yml 里没有 app 服务")
        raw_ports = app.get("ports")
        if not isinstance(raw_ports, list) or len(raw_ports) != 1:
            problems.append(f"docker-compose.yml 的 app 服务应恰好有 1 条端口映射，实际是 {raw_ports!r}")
        else:
            host_port, container_port = parse_port_mapping(raw_ports[0])
            compose_ports = 2
            check_port("docker-compose.yml app 宿主端口", str(host_port), port)
            check_port("docker-compose.yml app 容器端口", str(container_port), port)
        healthcheck = app.get("healthcheck")
        healthcheck_test = healthcheck.get("test") if isinstance(healthcheck, dict) else None
        if isinstance(healthcheck_test, list):
            healthcheck_text = " ".join(str(item) for item in healthcheck_test)
        elif isinstance(healthcheck_test, str):
            healthcheck_text = healthcheck_test
        else:
            healthcheck_text = ""
        health_ports = re.findall(r"https?://(?:localhost|127\.0\.0\.1):(\d+)", healthcheck_text)
        if len(health_ports) != 1:
            problems.append(
                f"docker-compose.yml 的 app healthcheck 应恰好有 1 处 localhost:端口，实际是 {health_ports}"
            )
        else:
            compose_ports += 1
            check_port("docker-compose.yml app healthcheck", health_ports[0], port)

        # R3：观测栈
        if not isinstance(prom, dict):
            raise ValueError("prometheus.yml 顶层不是对象")
        targets: list[str] = []
        for scrape in prom.get("scrape_configs") or []:
            if not isinstance(scrape, dict):
                continue
            for static in scrape.get("static_configs") or []:
                if isinstance(static, dict):
                    for target in static.get("targets") or []:
                        targets.append(str(target))
        app_targets = [target for target in targets if target.startswith("app:")]
        if len(app_targets) != 1:
            problems.append(f"prometheus.yml 应恰好有 1 个 app:端口 的静态 target，实际是 {app_targets}")
        else:
            match = re.fullmatch(r"app:(\d+)", app_targets[0])
            if not match:
                raise ValueError(f"prometheus.yml 的 app target 形状不支持：{app_targets[0]!r}")
            obs_app_tokens += 1
            check_port("prometheus.yml target", match.group(1), port)
        for label, files in (
            ("告警规则文件", ALERT_RULE_FILES),
            ("告警测试文件", ALERT_TEST_FILES),
        ):
            found = [
                (path.name, match)
                for path in files
                for match in re.findall(r"\bapp:(\d+)\b", texts[path])
            ]
            if len(found) != 1:
                problems.append(f"{label} 合计应恰好有 1 处 app:端口，实际是 {found}")
            else:
                obs_app_tokens += 1
                check_port(f"{found[0][0]} 告警文案", found[0][1], port)

        # R4：smoke / e2e 默认值
        smoke_text = texts[SMOKE]
        smoke_default = re.findall(r'PORT="\$\{PORT:-(\d+)\}"', smoke_text)
        if len(smoke_default) != 1:
            problems.append(f"smoke.sh 的 PORT 默认值应恰好命中 1 次，实际是 {smoke_default}")
        else:
            script_ports += 1
            check_port("scripts/smoke.sh PORT 默认值", smoke_default[0], port)
        smoke_container = re.findall(r'-p\s+"[^"\n]*:\$\{PORT\}:(\d+)"', smoke_text)
        if len(smoke_container) != 1:
            problems.append(f"smoke.sh 的容器端口映射应恰好命中 1 次，实际是 {smoke_container}")
        else:
            script_ports += 1
            check_port("scripts/smoke.sh 容器端口", smoke_container[0], port)
        e2e_default = re.findall(r'BASE_URL="\$\{BASE_URL:-http://localhost:(\d+)\}"', texts[E2E])
        if len(e2e_default) != 1:
            problems.append(f"e2e.sh 的 BASE_URL 默认值应恰好命中 1 次，实际是 {e2e_default}")
        else:
            script_ports += 1
            check_port("scripts/e2e.sh BASE_URL 默认值", e2e_default[0], port)

        # R5：OpenAPI servers
        if not isinstance(openapi, dict) or not isinstance(openapi.get("servers"), list):
            raise ValueError("docs/openapi.yaml 里没有 servers 列表")
        for server in openapi["servers"]:
            if not isinstance(server, dict):
                continue
            url = str(server.get("url") or "")
            hit = re.search(r"https?://(?:localhost|127\.0\.0\.1):(\d+)", url)
            if hit:
                openapi_ports.append(hit.group(1))
        if not openapi_ports:
            problems.append("docs/openapi.yaml 的 servers 里没有 localhost:端口 地址")
        for raw in openapi_ports:
            check_port("docs/openapi.yaml servers.url", raw, port)
    except ValueError as exc:
        print(f"[FAIL] 服务端口解析退化：{exc}")
        return 2

    # R5：doc anchors
    doc_ports = 0
    for label, path, pattern in DOC_ANCHORS:
        matches = list(re.finditer(pattern, texts[path]))
        if len(matches) != 1:
            problems.append(f"{label} 应恰好命中 1 次，实际命中 {len(matches)} 次")
            continue
        for raw in matches[0].groups():
            doc_ports += 1
            check_port(label, raw, port)

    # R5：安全审计文档里的 localhost:端口
    security_ports = 0
    for raw in re.findall(r"localhost:(\d+)", texts[SECURITY_DOC]):
        security_ports += 1
        check_port("docs/security-audit.md localhost:端口", raw, port)

    # R7：Vite 开发端口、代理目标、k6 默认地址与相关文档（ADR 0234）
    proxy_ports = VITE_PROXY_TARGET.findall(vite_text)
    if len(proxy_ports) != 1:
        problems.append(f"vite.config.ts 的 /api 代理 target 应恰好 1 处，实际是 {proxy_ports}")
    else:
        consumer_ports += 1
        check_port(
            "yichen-pay-console/vite.config.ts /api 代理 target",
            proxy_ports[0],
            port,
        )

    load_ports = LOAD_TEST_DEFAULT.findall(load_test_text)
    if len(load_ports) != 1:
        problems.append(f"scripts/load-test.js 的默认 BASE_URL 应恰好 1 处，实际是 {load_ports}")
    else:
        consumer_ports += 1
        check_port("scripts/load-test.js 默认 BASE_URL", load_ports[0], port)

    for label, path, pattern in MIXED_PORT_ANCHORS:
        matches = list(re.finditer(pattern, texts[path]))
        if len(matches) != 1:
            problems.append(f"{label} 应恰好命中 1 次，实际命中 {len(matches)} 次")
            continue
        dev_raw, app_raw = matches[0].groups()
        dev_ports += 1
        check_port(f"{label} 开发端口", dev_raw, dev_port, "vite server.port")
        consumer_ports += 1
        check_port(f"{label} 代理端口", app_raw, port)

    for label, path, pattern in APP_DOC_ANCHORS:
        matches = list(re.finditer(pattern, texts[path]))
        if len(matches) != 1:
            problems.append(f"{label} 应恰好命中 1 次，实际命中 {len(matches)} 次")
            continue
        for raw in matches[0].groups():
            consumer_ports += 1
            check_port(label, raw, port)

    if problems:
        print(f"[FAIL] 服务端口与 server.port={port} 有 {len(problems)} 处不一致：")
        for problem in problems:
            print(f"  - {problem}")
        return 1

    degraded = (
        docker_ports < MIN_DOCKER_PORTS
        or compose_ports < MIN_COMPOSE_PORTS
        or obs_app_tokens < MIN_OBS_APP_TOKENS
        or script_ports < MIN_SCRIPT_PORTS
        or doc_ports < MIN_DOC_PORTS
        or len(openapi_ports) < MIN_OPENAPI_SERVER_URLS
        or security_ports < MIN_SECURITY_PORTS
        or dev_ports < MIN_DEV_PORTS
        or consumer_ports < MIN_CONSUMER_PORTS
    )
    if degraded:
        print(
            "[FAIL] 服务端口解析退化："
            f"Dockerfile EXPOSE {docker_ports} 处（下限 {MIN_DOCKER_PORTS}）、"
            f"compose 端口事实 {compose_ports} 处（下限 {MIN_COMPOSE_PORTS}）、"
            f"观测 app 端口 {obs_app_tokens} 处（下限 {MIN_OBS_APP_TOKENS}）、"
            f"脚本端口 {script_ports} 处（下限 {MIN_SCRIPT_PORTS}）、"
            f"文档端口捕获 {doc_ports} 处（下限 {MIN_DOC_PORTS}）、"
            f"OpenAPI localhost 地址 {len(openapi_ports)} 处（下限 {MIN_OPENAPI_SERVER_URLS}）、"
            f"安全审计 localhost 端口 {security_ports} 处（下限 {MIN_SECURITY_PORTS}）、"
            f"开发端口 {dev_ports} 处（下限 {MIN_DEV_PORTS}）、"
            f"应用端口消费者 {consumer_ports} 处（下限 {MIN_CONSUMER_PORTS}）"
        )
        return 2

    print(
        f"[OK] 服务端口单一来源：server.port={port}；"
        f"Dockerfile EXPOSE {docker_ports} 处 / compose {compose_ports} 项 / "
        f"观测栈 app 端口 {obs_app_tokens} 处 / 脚本默认端口 {script_ports} 处 / "
        f"文档端口 {doc_ports} 处 / OpenAPI servers {len(openapi_ports)} 处 / "
        f"安全审计 {security_ports} 处 / 开发端口 {dev_port}（{dev_ports} 处）/ "
        f"应用端口消费者 {consumer_ports} 处均一致"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
