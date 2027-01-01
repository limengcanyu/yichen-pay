#!/usr/bin/env python3
"""观测栈内部的引用必须互相咬得上（ADR 0148）。

`deploy/observability/` 与 `docker-compose.yml` 之间是一堆**字符串引用**：面板里的数据源 uid 指向
provisioning 里定义的 uid、数据源 url 的 host:port 指向 compose 里另一个服务的容器端口、面板供给的
`path` 指向 grafana 的卷挂载、Prometheus 的 `--config.file` 与 `rule_files` 指向 prometheus 的卷挂载、
`prometheus.yml` 里的 `${ENV}` 指向 compose 里该服务的 environment、告警与面板的 `job="…"` 指向
`prometheus.yml` 的 `job_name`。

这些引用全写错一个字都是**静默**的：`docker compose --profile observability up` 成功、两个容器都
Up、`/actuator/health` 正常、`promtool check rules`（只校语法）、`promtool test rules`（用的是测试
文件里伪造的序列）、`mkdocs build` 与任何 Java 测试都不会失败——只有打开 Grafana 看到一片空面板，
或者应用挂掉时那条 `up{job="…"} == 0` 永远不响。

校验六处引用（都是静态的，不需要起容器）：

1. 面板 `datasource` 的 uid → `grafana/provisioning/datasources/*.yml` 的 `uid`
2. 数据源 `url` 的 host:port → compose 里同名服务的容器端口
3. 面板供给 `path` → grafana 服务的卷挂载容器侧，且宿主侧目录里有面板 JSON
4. Prometheus `--config.file` / `rule_files` → prometheus 服务的卷挂载容器侧，且宿主侧文件存在
5. `prometheus.yml` 的 `${NAME}` → prometheus 服务的 environment 键
6. 告警与面板的 `job="…"` / `instance="…"` → `prometheus.yml` 的 `job_name` / 静态 targets

退出码：0 全部咬得上；1 有悬空引用或解析不到（含每条判定的空集守卫）。
"""

from __future__ import annotations

import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "scripts"))
import observability_rule_files as obs_rules  # noqa: E402  规则文件清单的唯一来源（ADR 0240）
COMPOSE = ROOT / "docker-compose.yml"
OBS = ROOT / "deploy/observability"
PROM_YML = OBS / "prometheus.yml"
PROVISIONING = OBS / "grafana/provisioning"
DASHBOARDS = OBS / "grafana/dashboards"

TOP = re.compile(r"^([A-Za-z0-9_.-]+):\s*$")
SERVICE = re.compile(r"^  ([A-Za-z0-9_.-]+):\s*$")
KEY = re.compile(r"^    ([A-Za-z0-9_.-]+):\s*$")
KEY_INLINE = re.compile(r"^    ([A-Za-z0-9_.-]+):\s+(\S.*?)\s*$")
ITEM = re.compile(r"^      -\s*(.+?)\s*$")
# `environment:` 的子项缩进 6 空格（换行写法），`NAME=value` 列表写法由 ITEM 接住
ENV_ITEM = re.compile(r"^      ([A-Za-z_][A-Za-z0-9_]*):\s*(.*?)\s*$")
ENV_REF = re.compile(r"\$\{([A-Za-z_][A-Za-z0-9_]*)")
SELECTOR = re.compile(r"\b(job|instance)\s*=\s*\"([^\"]*)\"")
JOB_NAME = re.compile(r"^\s*-\s*job_name:\s*(\S+)\s*$", re.MULTILINE)
TARGET = re.compile(r"^\s*-\s*targets:\s*\[(.*?)\]\s*$", re.MULTILINE)


def parse_compose(text: str) -> dict[str, dict[str, list[str]]]:
    """行级解析 services：服务名 → {键: [值…]}；只认 2/4/6 三级缩进。"""
    services: dict[str, dict[str, list[str]]] = {}
    top = ""
    service: str | None = None
    key: str | None = None
    for raw in text.split("\n"):
        if not raw.strip() or raw.lstrip().startswith("#"):
            continue
        top_match = TOP.match(raw)
        if top_match:
            top, service, key = top_match.group(1), None, None
            continue
        service_match = SERVICE.match(raw)
        if service_match and top == "services":
            service = service_match.group(1)
            services.setdefault(service, {})
            key = None
            continue
        if service is None:
            continue
        key_match = KEY.match(raw)
        if key_match:
            key = key_match.group(1)
            services[service].setdefault(key, [])
            continue
        if key == "environment":
            env_match = ENV_ITEM.match(raw)
            if env_match:
                services[service].setdefault("__env__", []).append(env_match.group(1))
                continue
        inline_match = KEY_INLINE.match(raw)
        if inline_match:
            services[service].setdefault(inline_match.group(1), []).append(inline_match.group(2))
            key = None
            continue
        item_match = ITEM.match(raw)
        if item_match and key:
            services[service][key].append(item_match.group(1))
    return services


def yaml_list_block(text: str, key: str) -> list[str]:
    """取顶层 `key:` 下的列表项（`  - value`），用于 prometheus.yml 的 rule_files。"""
    values: list[str] = []
    inside = False
    for raw in text.split("\n"):
        if re.match(rf"^{re.escape(key)}:\s*$", raw):
            inside = True
            continue
        if inside:
            match = re.match(r"^\s+-\s*(\S.*?)\s*$", raw)
            if match:
                values.append(match.group(1))
            elif raw.strip() and not raw.startswith((" ", "\t")):
                break
            elif raw.strip() and not re.match(r"^\s+-\s*", raw):
                inside = False
    return values


def split_volume(entry: str) -> tuple[str, str]:
    """`./host:/container:ro` → (host, container)；命名卷同样适用。"""
    parts = entry.split(":")
    if len(parts) < 2:
        return "", ""
    return parts[0], parts[1]


def container_port(entry: str) -> str:
    """`"127.0.0.1:9090:9090"` → `9090`；`8080:8080` → `8080`。"""
    return entry.strip().strip('"').strip("'").split(":")[-1].split("/")[0]


def host_path(value: str) -> Path:
    return (ROOT / value).resolve() if not value.startswith("/") else Path(value)


def provisioning_values(subdir: str, field: str) -> list[str]:
    values: list[str] = []
    for path in sorted((PROVISIONING / subdir).glob("*.yml")):
        for raw in path.read_text(encoding="utf-8").split("\n"):
            match = re.match(rf"^\s*-?\s*{field}:\s*(\S+)\s*$", raw)
            if match:
                values.append(match.group(1).strip('"').strip("'"))
    return values


def dashboard_panels() -> list[dict]:
    panels: list[dict] = []
    for path in sorted(DASHBOARDS.glob("*.json")):
        data = json.loads(path.read_text(encoding="utf-8"))
        panels.extend(data.get("panels", []))
    return panels


def datasource_uid(panel: dict) -> str:
    source = panel.get("datasource")
    if isinstance(source, dict):
        return str(source.get("uid") or "")
    return str(source or "")


def main() -> int:
    problems: list[str] = []
    lines: list[str] = []

    services = parse_compose(COMPOSE.read_text(encoding="utf-8"))
    missing_services = [name for name in ("prometheus", "grafana") if name not in services]
    if missing_services or not services:
        print(f"[FAIL] docker-compose.yml 里没解析到服务 {'/'.join(missing_services)}（结构或缩进变了？）")
        return 1
    prom, graf = services["prometheus"], services["grafana"]

    # 1. 面板数据源 uid → provisioning 定义
    uids = provisioning_values("datasources", "uid")
    if not uids:
        print("[FAIL] grafana/provisioning/datasources 里没解析到任何 uid")
        return 1
    panels = dashboard_panels()
    targets = [target for panel in panels for target in panel.get("targets", [])]
    if not targets:
        print("[FAIL] grafana/dashboards 里没解析到任何面板 target（面板被改名或结构变了？）")
        return 1
    used_uids = sorted({uid for panel in panels if (uid := datasource_uid(panel))})
    for uid in used_uids:
        if uid not in uids:
            problems.append(f"面板引用的数据源 uid `{uid}` 不在 provisioning 的 {uids} 里（打开面板会报 Datasource not found）")
    lines.append(f"面板数据源：{len(targets)} 个 target 引用 uid {'/'.join(used_uids) or '(空)'}，provisioning 定义 {'/'.join(uids)}")

    # 2. 数据源 url 的 host:port → compose 服务容器端口
    urls = provisioning_values("datasources", "url")
    for url in urls:
        match = re.match(r"^https?://([^:/]+):(\d+)", url)
        if not match:
            problems.append(f"数据源 url `{url}` 不是 http://host:port 形态，没法校验")
            continue
        host, port = match.group(1), match.group(2)
        if host not in services:
            problems.append(f"数据源 url 指向 `{host}`，docker-compose.yml 里没有这个服务（面板会 connection refused）")
            continue
        ports = [container_port(item) for item in services[host].get("ports", [])]
        if port not in ports:
            problems.append(f"数据源 url 指向 `{host}:{port}`，但该服务对外暴露的容器端口是 {ports}（面板会 connection refused）")
    lines.append(f"数据源地址：{' / '.join(urls)} 命中 compose 服务与容器端口")

    # 3. 面板供给 path → grafana 卷挂载 + 宿主目录有 JSON
    container_mounts = [split_volume(item)[1] for item in graf["volumes"]]
    dashboard_files = sorted(DASHBOARDS.glob("*.json"))
    for provider_path in provisioning_values("dashboards", "path"):
        if provider_path not in container_mounts:
            problems.append(f"面板供给 path `{provider_path}` 不在 grafana 的卷挂载 {container_mounts} 里（面板不会出现）")
            continue
        host = next((split_volume(item)[0] for item in graf["volumes"] if split_volume(item)[1] == provider_path), "")
        directory = host_path(host) if host else None
        if directory is None or not directory.is_dir():
            problems.append(f"面板供给 path 的宿主侧 `{host}` 不存在")
        elif not dashboard_files:
            problems.append(f"宿主侧 `{host}` 下没有面板 JSON")
    lines.append(f"面板供给：{len(dashboard_files)} 个面板 JSON，path 命中 grafana 卷挂载")

    # 4. Prometheus 配置与规则文件 → prometheus 卷挂载 + 宿主文件存在
    prom_mounts = {split_volume(item)[1]: split_volume(item)[0] for item in prom["volumes"]}
    config_files = [item.split("=", 1)[1] for item in prom.get("command", []) if item.startswith("--config.file=")]
    rule_files = yaml_list_block(PROM_YML.read_text(encoding="utf-8"), "rule_files")
    for target_file in config_files + rule_files:
        if target_file not in prom_mounts:
            problems.append(f"`{target_file}` 没有被挂进 prometheus 容器（卷挂载 {sorted(prom_mounts)}），Prometheus 起不来")
            continue
        if not host_path(prom_mounts[target_file]).is_file():
            problems.append(f"`{target_file}` 的宿主侧 `{prom_mounts[target_file]}` 不存在")
    if not config_files:
        problems.append("prometheus 服务的 command 里没有 `--config.file=`，解析不到主配置")
    lines.append(f"Prometheus 配置：--config.file 与 rule_files 共 {len(config_files) + len(rule_files)} 个文件都在卷挂载内、宿主侧存在")

    # 5. prometheus.yml 的 ${ENV} → prometheus 服务的 environment
    env_refs = sorted(set(ENV_REF.findall(PROM_YML.read_text(encoding="utf-8"))))
    env_keys = sorted(prom.get("__env__", []))
    if not env_keys and env_refs:
        print("[FAIL] compose 的 prometheus 服务里没解析到 environment（缩进或写法变了？）")
        return 1
    for name in env_refs:
        if name not in env_keys:
            problems.append(f"prometheus.yml 引用 `${{{name}}}`，但 compose 的 prometheus 服务没设这个环境变量（容器启动直接失败）")
    lines.append(f"抓取密钥：prometheus.yml 的 {len(env_refs)} 个 ${{ENV}}（{'/'.join(env_refs) or '无'}）都在 prometheus 的 environment 里")

    # 6. job / instance 选择器 → prometheus.yml 的 job_name / 静态 targets
    job_names = JOB_NAME.findall(PROM_YML.read_text(encoding="utf-8"))
    if not job_names:
        print("[FAIL] prometheus.yml 里没解析到任何 job_name")
        return 1
    instances = [item.strip().strip('"').strip("'") for block in TARGET.findall(PROM_YML.read_text(encoding="utf-8")) for item in block.split(",")]
    selectors: list[tuple[str, str]] = []
    for path in obs_rules.rule_files() + sorted(DASHBOARDS.glob("*.json")):
        selectors.extend(SELECTOR.findall(path.read_text(encoding="utf-8")))
    for label, value in selectors:
        if label == "job" and value not in job_names:
            problems.append(f"选择器 `job=\"{value}\"` 不在抓取 job_name {job_names} 里（告警永不触发、面板画空线）")
        if label == "instance" and value not in instances:
            problems.append(f"选择器 `instance=\"{value}\"` 不在静态 targets {instances} 里")
    lines.append(f"选择器：{len(selectors)} 处 job/instance 相等匹配（{'/'.join(sorted({v for _, v in selectors})) or '无'}）命中抓取 job_name {'/'.join(job_names)}")

    if problems:
        print(f"[FAIL] 观测栈里有 {len(problems)} 处引用咬不上：")
        for item in problems:
            print(f"  - {item}")
        return 1

    print("[OK] 观测栈内部引用一致（docker-compose.yml ↔ deploy/observability/）：")
    for line in lines:
        print(f"  {line}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
