#!/usr/bin/env python3
"""本地辅助服务端口必须单一来源：PostgreSQL / Prometheus / Grafana（ADR 0235）。

ADR 0231 / 0234 守的是应用监听端口，PostgreSQL 5432、Prometheus 9090、Grafana 3000 这三个本地
辅助服务端口仍各自手抄在 compose、应用连接串、冒烟脚本、Grafana 数据源与运维文档里：

  * `docker-compose.yml` 的 `postgres` / `prometheus` / `grafana` 各写一份 `127.0.0.1:宿主:容器`；
  * `application.yml` 的默认 `spring.datasource.url`、compose `app` 的 `DB_URL`、`scripts/smoke.sh`
    的 `DB_URL` 各写一份 PostgreSQL 端口；
  * `grafana/provisioning/datasources/prometheus.yml` 的 `url` 与运维文档排障句各写一份
    Prometheus 容器端口；
  * `docs/operations.md` 的本地启动表还各写了一份 PostgreSQL / Prometheus / Grafana 的宿主入口。

改某个服务端口时漏改任何一处都不会让构建失败：本地 `spring-boot:run` 连旧端口、冒烟连不进数据库、
Grafana 数据源连不上 Prometheus 只表现成面板无数据、运维照文档打开错误地址；如果 compose 映射
漏了 `127.0.0.1:`，本地数据库 / 观测栈还会对局域网暴露而所有检查仍绿。

判定分五段：

  R1 compose 端口映射：`postgres` / `prometheus` / `grafana` 各自 `ports` 恰好 1 条，形态为
     `127.0.0.1:<宿主端口>:<容器端口>`，宿主端口与容器端口相等（1:1 映射）且都是 1..65535 的整数；
     服务缺失或映射形状不支持按解析退化退出码 2；映射缺失 / 多条 / 绑定地址不是 `127.0.0.1` /
     宿主与容器端口不相等退出码 1。
  R2 PostgreSQL 连接：`application.yml` 的默认 `spring.datasource.url` 端口等于 compose
     `postgres` 宿主端口；compose `app` 的 `DB_URL` 与 `scripts/smoke.sh` 的 `DB_URL` 端口等于
     compose `postgres` 容器端口，compose `DB_URL` 主机必须是服务名 `postgres`。
  R3 Grafana 数据源：`deploy/observability/grafana/provisioning/datasources/prometheus.yml` 的
     `url` 恰好 1 条，主机必须是 `prometheus` 且端口等于 compose `prometheus` 容器端口。
  R4 运维文档锚点：`docs/operations.md` 的 `spring.datasource.url` 配置行端口等于 PostgreSQL 宿主
     端口；本地启动表的 Prometheus / Grafana 地址端口分别等于各自宿主端口；排障句里的
     `http://prometheus:端口` 等于 Prometheus 容器端口；每个锚点恰好命中 1 次。
  R5 自证下限（ADR 0165）：服务 ≥ 3、端口事实（宿主 + 容器）≥ 6、绑定 `127.0.0.1` 的服务 ≥ 3、
     消费者端口 ≥ 8；文件缺失 / YAML 解析失败 / 端口非整数或越界 / 低于下限退出码 2，端口不一致、
     绑定范围不对或锚点命中 0 / ≥ 2 次退出码 1。

只读脚本，不修改任何文件。第 76 个脚本 `check_local_service_ports.py`，CI 在 docs job 里运行
（紧随 `check_server_port.py` 之后，位于安装文档依赖之后）。
退出码：0 全部一致；1 存在不一致；2 解析退化。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

import yaml

ROOT = Path(__file__).resolve().parent.parent
COMPOSE = ROOT / "docker-compose.yml"
APP_YML = ROOT / "yichen-pay-app/src/main/resources/application.yml"
SMOKE = ROOT / "scripts/smoke.sh"
GRAFANA_DS = ROOT / "deploy/observability/grafana/provisioning/datasources/prometheus.yml"
OPS_DOC = ROOT / "docs/operations.md"

SERVICES = ("postgres", "prometheus", "grafana")

APP_DB_URL = re.compile(r"\$\{DB_URL:jdbc:postgresql://(?:localhost|127\.0\.0\.1):(\d+)/yichen\}")
COMPOSE_APP_DB = re.compile(r"jdbc:postgresql://([A-Za-z0-9_.-]+):(\d+)/yichen")
SMOKE_DB = re.compile(r'-e DB_URL="jdbc:postgresql://\$\{DB_NAME\}:(\d+)/yichen"')
GRAFANA_URL = re.compile(r"^https?://([A-Za-z0-9_.-]+):(\d+)$")

# 运维文档锚点：(说明, 正则, 期望端口键, 组号)；期望端口键是 (服务, "host"|"container")
DOC_ANCHORS = [
    (
        "docs/operations.md 配置参考 spring.datasource.url",
        r"\| `spring\.datasource\.url` \| `jdbc:postgresql://localhost:(\d+)/yichen` \|",
        ("postgres", "host"),
    ),
    (
        "docs/operations.md 本地启动表 Prometheus 地址",
        r"\|\s*Prometheus\s*\|\s*http://127\.0\.0\.1:(\d+)\s*\|",
        ("prometheus", "host"),
    ),
    (
        "docs/operations.md 本地启动表 Grafana 地址",
        r"\|\s*Grafana\s*\|\s*http://127\.0\.0\.1:(\d+)\s*\|",
        ("grafana", "host"),
    ),
    (
        "docs/operations.md 排障 Prometheus 数据源地址",
        r"数据源 URL 是否为 `http://prometheus:(\d+)`",
        ("prometheus", "container"),
    ),
]

MIN_SERVICES = 3
MIN_SERVICE_PORT_FACTS = 6
MIN_BOUND_SERVICES = 3
MIN_CONSUMERS = 8


def read_text(path: Path) -> str:
    if not path.exists():
        raise ValueError(f"文件不存在：{path.relative_to(ROOT)}")
    return path.read_text(encoding="utf-8")


def load_yaml(path: Path) -> object:
    try:
        return yaml.safe_load(read_text(path))
    except yaml.YAMLError as exc:
        raise ValueError(f"{path.name} YAML 解析失败：{exc}") from exc


def parse_mapping(entry: object, service: str) -> tuple[str, int, int]:
    text = str(entry).strip().strip("'\"")
    parts = text.split(":")
    if len(parts) == 3:
        bind, host_raw, container_raw = parts
    elif len(parts) == 2:
        bind, host_raw, container_raw = "", parts[0], parts[1]
    else:
        raise ValueError(f"{service} 的端口映射形状不支持：{entry!r}")
    container_raw = container_raw.split("/", 1)[0]
    if not host_raw.isdigit() or not container_raw.isdigit():
        raise ValueError(f"{service} 的端口映射不是静态整数端口：{entry!r}")
    host_port, container_port = int(host_raw), int(container_raw)
    for name, value in (("宿主端口", host_port), ("容器端口", container_port)):
        if not 1 <= value <= 65535:
            raise ValueError(f"{service} 的{name}不在 1..65535：{value}")
    return bind, host_port, container_port


def main() -> int:
    try:
        compose = load_yaml(COMPOSE)
        app_cfg = load_yaml(APP_YML)
        grafana_cfg = load_yaml(GRAFANA_DS)
        smoke_text = read_text(SMOKE)
        ops_text = read_text(OPS_DOC)
    except Exception as exc:  # noqa: BLE001 - 解析退化统一退出码 2
        print(f"[FAIL] 辅助服务端口解析退化：{exc}")
        return 2

    problems: list[str] = []
    ports: dict[str, tuple[int, int]] = {}
    service_ports = 0
    bound_services = 0

    try:
        if not isinstance(compose, dict) or not isinstance(compose.get("services"), dict):
            raise ValueError("docker-compose.yml 里没有 services")
        services = compose["services"]
        for name in SERVICES:
            service = services.get(name)
            if not isinstance(service, dict):
                raise ValueError(f"docker-compose.yml 里缺少服务 {name}")
            raw_ports = service.get("ports")
            if not isinstance(raw_ports, list) or len(raw_ports) != 1:
                problems.append(f"docker-compose.yml 的 {name} 应恰好有 1 条端口映射，实际是 {raw_ports!r}")
                continue
            bind, host_port, container_port = parse_mapping(raw_ports[0], name)
            ports[name] = (host_port, container_port)
            service_ports += 2
            if bind == "127.0.0.1":
                bound_services += 1
            else:
                problems.append(
                    f"docker-compose.yml 的 {name} 端口映射必须绑定 127.0.0.1，实际是 {raw_ports[0]!r}"
                )
            if host_port != container_port:
                problems.append(
                    f"docker-compose.yml 的 {name} 宿主端口 {host_port} 与容器端口 {container_port} "
                    "不一致：本地辅助服务必须 1:1 映射"
                )
    except ValueError as exc:
        print(f"[FAIL] 辅助服务端口解析退化：{exc}")
        return 2

    consumers = 0

    def check_port(label: str, raw: str, expected: int, source: str) -> None:
        try:
            actual = int(raw)
        except ValueError as exc:
            raise ValueError(f"{label} 的端口不是整数：{raw!r}") from exc
        if actual != expected:
            problems.append(f"{label} 写 {actual}，{source} 是 {expected}")

    try:
        # R2：PostgreSQL 连接串
        app_url = app_cfg.get("spring", {}).get("datasource", {}).get("url") if isinstance(app_cfg, dict) else None
        app_hits = APP_DB_URL.findall(str(app_url or ""))
        if len(app_hits) != 1:
            problems.append(
                f"application.yml 的默认 spring.datasource.url 应恰好命中 1 次，实际是 {app_hits}"
            )
        elif "postgres" in ports:
            consumers += 1
            check_port(
                "application.yml 默认 spring.datasource.url",
                app_hits[0],
                ports["postgres"][0],
                "compose postgres 宿主端口",
            )

        app_service = services.get("app")
        app_env = app_service.get("environment") if isinstance(app_service, dict) else None
        db_url = app_env.get("DB_URL") if isinstance(app_env, dict) else None
        db_match = COMPOSE_APP_DB.fullmatch(str(db_url or ""))
        if db_match is None:
            problems.append(f"docker-compose.yml 的 app DB_URL 形状不支持：{db_url!r}")
        else:
            if db_match.group(1) != "postgres":
                problems.append(
                    f"docker-compose.yml 的 app DB_URL 主机是 {db_match.group(1)!r}，应为服务名 postgres"
                )
            if "postgres" in ports:
                consumers += 1
                check_port(
                    "docker-compose.yml app DB_URL",
                    db_match.group(2),
                    ports["postgres"][1],
                    "compose postgres 容器端口",
                )

        smoke_hits = SMOKE_DB.findall(smoke_text)
        if len(smoke_hits) != 1:
            problems.append(f"scripts/smoke.sh 的 DB_URL 应恰好命中 1 次，实际是 {smoke_hits}")
        elif "postgres" in ports:
            consumers += 1
            check_port(
                "scripts/smoke.sh DB_URL",
                smoke_hits[0],
                ports["postgres"][1],
                "compose postgres 容器端口",
            )

        # R3：Grafana 数据源指向 Prometheus
        datasources = grafana_cfg.get("datasources") if isinstance(grafana_cfg, dict) else None
        if not isinstance(datasources, list) or len(datasources) != 1 or not isinstance(datasources[0], dict):
            problems.append(f"Grafana 数据源应恰好 1 条，实际是 {datasources!r}")
        else:
            url = str(datasources[0].get("url") or "")
            url_match = GRAFANA_URL.fullmatch(url)
            if url_match is None:
                problems.append(f"Grafana 数据源 url 形状不支持：{url!r}")
            else:
                if url_match.group(1) != "prometheus":
                    problems.append(
                        f"Grafana 数据源 url 主机是 {url_match.group(1)!r}，应为服务名 prometheus"
                    )
                if "prometheus" in ports:
                    consumers += 1
                    check_port(
                        "Grafana 数据源 url",
                        url_match.group(2),
                        ports["prometheus"][1],
                        "compose prometheus 容器端口",
                    )
    except ValueError as exc:
        print(f"[FAIL] 辅助服务端口解析退化：{exc}")
        return 2

    # R4：运维文档锚点
    for label, pattern, (service, side) in DOC_ANCHORS:
        matches = list(re.finditer(pattern, ops_text))
        if len(matches) != 1:
            problems.append(f"{label} 应恰好命中 1 次，实际命中 {len(matches)} 次")
            continue
        if service not in ports:
            continue
        consumers += 1
        expected = ports[service][0 if side == "host" else 1]
        source = f"compose {service} {'宿主' if side == 'host' else '容器'}端口"
        check_port(label, matches[0].group(1), expected, source)

    if problems:
        print(f"[FAIL] 辅助服务端口有 {len(problems)} 处不一致：")
        for problem in problems:
            print(f"  - {problem}")
        return 1

    degraded = (
        len(ports) < MIN_SERVICES
        or service_ports < MIN_SERVICE_PORT_FACTS
        or bound_services < MIN_BOUND_SERVICES
        or consumers < MIN_CONSUMERS
    )
    if degraded:
        print(
            "[FAIL] 辅助服务端口解析退化："
            f"服务 {len(ports)} 个（下限 {MIN_SERVICES}）、"
            f"端口事实 {service_ports} 个（下限 {MIN_SERVICE_PORT_FACTS}）、"
            f"绑定 127.0.0.1 的服务 {bound_services} 个（下限 {MIN_BOUND_SERVICES}）、"
            f"消费者端口 {consumers} 处（下限 {MIN_CONSUMERS}）"
        )
        return 2

    summary = " / ".join(
        f"{name} 127.0.0.1:{ports[name][0]}→{ports[name][1]}" for name in SERVICES
    )
    print(
        f"[OK] 辅助服务端口单一来源：{summary}；"
        f"{bound_services} 个服务均绑定 127.0.0.1，{consumers} 处消费者一致"
        "（应用默认连接串 / compose DB_URL / smoke DB_URL / Grafana 数据源 / 运维文档锚点）"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
