#!/usr/bin/env python3
"""观测栈运行参数必须单一来源：profile / 抓取间隔 / Grafana 匿名只读 / 管理员默认口令（ADR 0236）。

ADR 0148 只校验观测栈内部的引用（uid、host:port、卷挂载、job 名）能否解析，明确不校验
`scrape_interval`、`retention` 这类**取值**；本轮继续盘点 `deploy/observability/`、
`docker-compose.yml` 与 `docs/operations.md` 的手抄参数：

  * `docker-compose.yml` 给 `prometheus` / `grafana` 各写一份 `profiles: ["observability"]`，
    运维文档三处 `--profile observability` 命令 / 说明；compose 改 profile 名后
    `docker compose --profile observability up` 仍成功，只是观测栈两个服务起不来，
    表现成「面板空 / 告警不响」，没有任何报错；
  * `deploy/observability/prometheus.yml` 的 `global.scrape_interval: 15s` 与运维文档
    「抓取间隔 15 秒」各写一份；抓取间隔改大改小后文档仍是旧节拍，告警评估延迟与
    面板分辨率的口径与文档不一致；
  * compose 给 Grafana 设 `GF_AUTH_ANONYMOUS_ENABLED: "true"` 与
    `GF_AUTH_ANONYMOUS_ORG_ROLE: Viewer`，运维文档表格承诺「匿名只读」；把角色改成
    Editor / Admin 或开启匿名时漏改文档，文档仍承诺只读，实际匿名用户可改面板（安全边界）；
  * compose 给 Grafana 设 `GF_SECURITY_ADMIN_PASSWORD: ${GRAFANA_ADMIN_PASSWORD:-admin}`，
    运维文档写「管理员密码取 `GRAFANA_ADMIN_PASSWORD`，未设置时为 `admin`」；变量名或
    默认值改掉而文档不跟着改，运维会照文档设一个不生效的变量、以为已改掉默认口令。

判定分五段：

  R1 profile 单源：`docker-compose.yml` 的 `prometheus` / `grafana` 各自 `profiles` 必须是
     恰好 1 个非空字符串且两者相等，取它作为唯一 profile 名；`docs/operations.md` 的三条
     精确命令 / 说明锚点各恰好命中 1 次且 profile 名相同；服务缺失、YAML 解析失败按解析
     退化退出码 2，profiles 缺失 / 多条 / 两服务不一致 / 文档锚点不一致退出码 1。
  R2 Prometheus 抓取间隔：`deploy/observability/prometheus.yml` 的
     `global.scrape_interval` 与 `global.evaluation_interval` 必须是合法的 Prometheus 时长
     且 > 0（解析退化退出码 2）；`docs/operations.md` 的「抓取间隔 N 秒」恰好命中 1 次且
     换算为秒后等于 `scrape_interval`。
  R3 Grafana 匿名只读：`docker-compose.yml` 的 `grafana.environment` 必须存在
     `GF_AUTH_ANONYMOUS_ENABLED` 且为真、`GF_AUTH_ANONYMOUS_ORG_ROLE` 必须是 `Viewer`；
     `docs/operations.md` 的 Grafana 行必须恰好命中 1 次且说明为「总览面板，匿名只读」。
  R4 Grafana 管理员默认口令：`grafana.environment.GF_SECURITY_ADMIN_PASSWORD` 必须是
     `${ENV:-默认值}` 形态；`docs/operations.md` 的「管理员密码取 `ENV`，未设置时为 `默认值`，
     仅限本地」恰好命中 1 次，变量名与默认值分别等于 compose 的两项。
  R5 自证下限（ADR 0165）：服务 ≥ 2、profile 文档锚点 ≥ 3、参数事实 ≥ 7、文档锚点 ≥ 6；
     任一不足或解析退化退出码 2，不一致 / 锚点命中 0 次或 ≥ 2 次退出码 1。

只读脚本，不修改任何文件。第 77 个脚本 `check_observability_params.py`，CI 在 docs job 里运行
（位于安装文档依赖之后）。
退出码：0 全部一致；1 存在不一致；2 解析退化。
"""

from __future__ import annotations

import re
import sys
from fractions import Fraction
from pathlib import Path

import yaml

ROOT = Path(__file__).resolve().parent.parent
COMPOSE = ROOT / "docker-compose.yml"
PROM_YML = ROOT / "deploy/observability/prometheus.yml"
OPS_DOC = ROOT / "docs/operations.md"

PROFILE_ANCHORS = [
    ("docs/operations.md 观测栈启动命令", r"docker compose --profile ([A-Za-z0-9_-]+) up -d --build"),
    ("docs/operations.md 默认不启动说明", r"不带 `--profile ([A-Za-z0-9_-]+)`"),
    ("docs/operations.md 排障启动命令", r"`compose --profile ([A-Za-z0-9_-]+) up`"),
]
SCRAPE_ANCHOR = re.compile(r"抓取间隔\s*(\d+)\s*秒")
ANON_ROW_ANCHOR = re.compile(r"^\|\s*Grafana\s*\|[^|\n]*\|\s*总览面板，匿名只读\s*\|$", re.MULTILINE)
ADMIN_DOC_ANCHOR = re.compile(
    r"Grafana 管理员密码取 `([A-Za-z_][A-Za-z0-9_]*)`，未设置时为 `([^`]+)`，仅限本地。"
)
ADMIN_ENV = re.compile(r"^\$\{([A-Za-z_][A-Za-z0-9_]*):-(.*)\}$")
DURATION = re.compile(r"^(\d+)(ms|s|m|h|d|w|y)$")
DURATION_SECONDS = {
    "ms": Fraction(1, 1000),
    "s": Fraction(1),
    "m": Fraction(60),
    "h": Fraction(3600),
    "d": Fraction(86400),
    "w": Fraction(604800),
    "y": Fraction(31536000),
}

MIN_SERVICES = 2
MIN_PROFILE_ANCHORS = 3
MIN_VALUE_FACTS = 7
MIN_DOC_ANCHORS = 6


def read_text(path: Path) -> str:
    if not path.exists():
        raise ValueError(f"文件不存在：{path.relative_to(ROOT)}")
    return path.read_text(encoding="utf-8")


def load_yaml(path: Path) -> object:
    try:
        return yaml.safe_load(read_text(path))
    except yaml.YAMLError as exc:
        raise ValueError(f"{path.name} YAML 解析失败：{exc}") from exc


def parse_duration(raw: object, label: str) -> Fraction:
    text = str(raw or "").strip().strip('"').strip("'")
    match = DURATION.fullmatch(text)
    if not match or int(match.group(1)) <= 0:
        raise ValueError(f"{label} 不是合法的 Prometheus 时长：{raw!r}")
    return int(match.group(1)) * DURATION_SECONDS[match.group(2)]


def env_map(raw: object, service: str) -> dict[str, str]:
    if isinstance(raw, dict):
        return {str(k): str(v) for k, v in raw.items()}
    if isinstance(raw, list):
        result: dict[str, str] = {}
        for item in raw:
            text = str(item)
            if "=" not in text:
                raise ValueError(f"{service}.environment 列表项不是 NAME=value：{item!r}")
            name, value = text.split("=", 1)
            result[name] = value
        return result
    raise ValueError(f"{service}.environment 形状不支持：{raw!r}")


def main() -> int:
    try:
        compose = load_yaml(COMPOSE)
        prom = load_yaml(PROM_YML)
        ops_text = read_text(OPS_DOC)
    except Exception as exc:  # noqa: BLE001 - 解析退化统一退出码 2
        print(f"[FAIL] 观测栈参数解析退化：{exc}")
        return 2

    problems: list[str] = []
    checked_services = 0
    profile_anchors = 0
    value_facts = 0
    doc_anchors = 0

    try:
        if not isinstance(compose, dict) or not isinstance(compose.get("services"), dict):
            raise ValueError("docker-compose.yml 里没有 services")
        services = compose["services"]
        profiles: dict[str, list[str]] = {}
        for name in ("prometheus", "grafana"):
            service = services.get(name)
            if not isinstance(service, dict):
                raise ValueError(f"docker-compose.yml 里缺少服务 {name}")
            checked_services += 1
            raw_profiles = service.get("profiles")
            if raw_profiles is None:
                problems.append(f"docker-compose.yml 的 {name} 缺少 profiles（观测栈会随默认栈启动）")
                continue
            if not isinstance(raw_profiles, list):
                raise ValueError(f"docker-compose.yml 的 {name}.profiles 形状不支持：{raw_profiles!r}")
            if len(raw_profiles) != 1 or not isinstance(raw_profiles[0], str) or not raw_profiles[0].strip():
                problems.append(f"docker-compose.yml 的 {name}.profiles 应恰好 1 个非空字符串，实际是 {raw_profiles!r}")
                continue
            profiles[name] = raw_profiles[0].strip()
        if len(profiles) == 2 and profiles["prometheus"] != profiles["grafana"]:
            problems.append(
                f"docker-compose.yml 的 prometheus / grafana profile 不一致："
                f"{profiles['prometheus']!r} vs {profiles['grafana']!r}"
            )
        profile = profiles.get("prometheus", "")
        for label, pattern in PROFILE_ANCHORS:
            matches = re.findall(pattern, ops_text)
            if len(matches) != 1:
                problems.append(f"{label} 应恰好命中 1 次，实际命中 {len(matches)} 次")
                continue
            profile_anchors += 1
            doc_anchors += 1
            if profile and matches[0] != profile:
                problems.append(f"{label} 写 --profile {matches[0]}，compose 定义的是 {profile}")

        # R2：Prometheus 抓取 / 评估间隔
        global_cfg = prom.get("global") if isinstance(prom, dict) else None
        if not isinstance(global_cfg, dict):
            raise ValueError("prometheus.yml 里没有 global")
        scrape = parse_duration(global_cfg.get("scrape_interval"), "prometheus.yml global.scrape_interval")
        value_facts += 1
        parse_duration(global_cfg.get("evaluation_interval"), "prometheus.yml global.evaluation_interval")
        value_facts += 1
        scrape_docs = SCRAPE_ANCHOR.findall(ops_text)
        if len(scrape_docs) != 1:
            problems.append(f"docs/operations.md 的「抓取间隔 N 秒」应恰好命中 1 次，实际命中 {len(scrape_docs)} 次")
        else:
            doc_anchors += 1
            value_facts += 1
            doc_secs = Fraction(int(scrape_docs[0]), 1)
            if doc_secs != scrape:
                problems.append(
                    f"docs/operations.md 写抓取间隔 {scrape_docs[0]} 秒，prometheus.yml 是 {global_cfg.get('scrape_interval')}"
                )

        # R3 / R4：Grafana 匿名只读与管理员默认口令
        grafana = services.get("grafana")
        if not isinstance(grafana, dict):
            raise ValueError("docker-compose.yml 里缺少服务 grafana")
        env = env_map(grafana.get("environment"), "grafana")

        anon_enabled = env.get("GF_AUTH_ANONYMOUS_ENABLED")
        if anon_enabled is None:
            problems.append("grafana.environment 缺少 GF_AUTH_ANONYMOUS_ENABLED")
        else:
            value_facts += 1
            if anon_enabled.strip().lower() != "true":
                problems.append(
                    f"grafana.environment.GF_AUTH_ANONYMOUS_ENABLED 是 {anon_enabled!r}，"
                    "运维文档承诺匿名只读需要开启匿名访问"
                )

        anon_role = env.get("GF_AUTH_ANONYMOUS_ORG_ROLE")
        if anon_role is None:
            problems.append("grafana.environment 缺少 GF_AUTH_ANONYMOUS_ORG_ROLE")
        else:
            value_facts += 1
            if anon_role.strip() != "Viewer":
                problems.append(
                    f"grafana.environment.GF_AUTH_ANONYMOUS_ORG_ROLE 是 {anon_role!r}，"
                    "运维文档承诺匿名只读要求角色为 Viewer"
                )

        anon_rows = ANON_ROW_ANCHOR.findall(ops_text)
        if len(anon_rows) != 1:
            problems.append(
                "docs/operations.md 的 Grafana 启动表行（说明「总览面板，匿名只读」）应恰好命中 1 次，"
                f"实际命中 {len(anon_rows)} 次"
            )
        else:
            doc_anchors += 1

        admin_raw = env.get("GF_SECURITY_ADMIN_PASSWORD")
        admin_var = admin_default = ""
        if admin_raw is None:
            problems.append("grafana.environment 缺少 GF_SECURITY_ADMIN_PASSWORD")
        else:
            match = ADMIN_ENV.fullmatch(admin_raw.strip())
            if match is None:
                problems.append(
                    "grafana.environment.GF_SECURITY_ADMIN_PASSWORD 不是 ${ENV:-默认值} 形态："
                    f"{admin_raw!r}"
                )
            else:
                admin_var, admin_default = match.group(1), match.group(2)
                value_facts += 2

        admin_docs = ADMIN_DOC_ANCHOR.findall(ops_text)
        if len(admin_docs) != 1:
            problems.append(
                "docs/operations.md 的 Grafana 管理员密码句"
                "（取 `ENV`，未设置时为 `默认值`，仅限本地）应恰好命中 1 次，"
                f"实际命中 {len(admin_docs)} 次"
            )
        else:
            doc_anchors += 1
            doc_var, doc_default = admin_docs[0]
            if admin_var and doc_var != admin_var:
                problems.append(
                    f"docs/operations.md 写 Grafana 管理员密码取 `{doc_var}`，compose 读的是 `{admin_var}`"
                )
            if admin_default and doc_default != admin_default:
                problems.append(
                    f"docs/operations.md 写未设置时默认口令 `{doc_default}`，compose 默认值 `{admin_default}`"
                )
    except ValueError as exc:
        print(f"[FAIL] 观测栈参数解析退化：{exc}")
        return 2

    if problems:
        print(f"[FAIL] 观测栈运行参数有 {len(problems)} 处不一致：")
        for problem in problems:
            print(f"  - {problem}")
        return 1

    degraded = (
        checked_services < MIN_SERVICES
        or profile_anchors < MIN_PROFILE_ANCHORS
        or value_facts < MIN_VALUE_FACTS
        or doc_anchors < MIN_DOC_ANCHORS
    )
    if degraded:
        print(
            "[FAIL] 观测栈参数解析退化："
            f"服务 {checked_services} 个（下限 {MIN_SERVICES}）、"
            f"profile 文档锚点 {profile_anchors} 个（下限 {MIN_PROFILE_ANCHORS}）、"
            f"参数事实 {value_facts} 项（下限 {MIN_VALUE_FACTS}）、"
            f"文档锚点 {doc_anchors} 个（下限 {MIN_DOC_ANCHORS}）"
        )
        return 2

    scrape_text = str(global_cfg.get("scrape_interval")).strip()
    eval_text = str(global_cfg.get("evaluation_interval")).strip()
    print(
        f"[OK] 观测栈运行参数单一来源：profile={profile}（{checked_services} 个服务、"
        f"{profile_anchors} 处文档命令）；Prometheus 抓取间隔 {scrape_text}（评估间隔 {eval_text}，"
        f"文档 {scrape_docs[0]} 秒）；Grafana 匿名只读 Viewer；"
        f"管理员默认口令 {admin_default}（{admin_var}）；"
        f"{value_facts} 项参数事实 / {doc_anchors} 处文档锚点一致"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
