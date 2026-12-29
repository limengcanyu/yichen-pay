#!/usr/bin/env python3
"""校验 docs/quickstart.md 的示例与配置能从契约和 yml 里核对出来（ADR 0211）。

quickstart 是新人第一份文档，同时手写了四个事实的第二份：示例 curl 的「方法 + 路径」、示例内联
JSON body 的字段、常用配置表的默认值、示例里的端口。现有守卫一个都不看它——ADR 0181 守
docs/api.md 的端点表、ADR 0182 守 scripts/e2e.sh、ADR 0152 守控制台写操作请求体、
ADR 0201 守 docs/operations.md 的配置参考表、ADR 0202 守的是 context-path 不是端口。

失败方向都是读者侧才炸：契约改了字段名（方案 ADR 0152 在控制台侧就发生过），示例照旧，
读者第一次 curl 拿到 400 却看不出缺哪个字段；yml 调了默认值，表里还是旧数，运维按文档估容量
估错一个数量级；server.port 改了，示例还连 8080。mkdocs build --strict 只查链接与语法，
示例里的字段名对它完全合法。

判定分五段：

  R1 端点：以 /api 开头的请求，其「方法 + 路径」必须命中契约 paths（/actuator/health 与前端
     5173 不算业务示例，不参与；路径按 / 切段，{x} 与 <x> 都算一格占位）。
  R2 占位符名：示例的 <x> 必须与契约同位置的路径变量名相同（<id> 对 {orderNo} 判红，
     这是 ADR 0161 的口径）。
  R3 请求体：内联 JSON 的键集合是契约 requestBody schema 的 properties 子集，且 required 一个不缺。
  R4 配置表：每行 ENV 必须在 application.yml 有 ${ENV:def}，文档默认值等于 yml 的 def。
     两种文档写法单独承认：「空」对应空串；「同 X」是引用形态，只校验 X 存在。
  R5 端口：每处 localhost:PORT 的 PORT 等于 application.yml 的 server.port。

另加自证下限（ADR 0165）：五段各自扫到的条目数低于下限直接 FAIL，否则把 quickstart 删空也能全绿。

只读脚本，不修改任何文件。CI 在 docs job 里运行（与 check_api_doc_contract.py 同 job，都需要 PyYAML）。
"""

from __future__ import annotations

import json
import re
import sys
from pathlib import Path

import yaml

ROOT = Path(__file__).resolve().parent.parent
SPEC = ROOT / "docs/openapi.yaml"
DOC = ROOT / "docs/quickstart.md"
YML = ROOT / "yichen-pay-app/src/main/resources/application.yml"

METHODS = ("GET", "POST", "PUT", "DELETE", "PATCH")
SIDED = ("GET", "POST", "PUT", "DELETE", "PATCH", "HEAD", "OPTIONS")

# 解析退化的下限：读到的条目太少说明格式变了或来源读空，不许以 [OK] 退出。
MIN_API_REQUESTS = 4
MIN_BODIES = 2
MIN_PLACEHOLDERS = 3
MIN_CONFIG_ROWS = 10
MIN_HOST_PORTS = 3

# 一段 curl 逻辑命令：从 curl 起到不带行尾 \ 的行为止（quickstart 用 \ 续行）。
CURL_LINE = re.compile(r"^(\s*)curl\b")
CONT_LINE = re.compile(r"\\\s*$")

# 单条命令里的四样东西。
CURL_METHOD = re.compile(r"-X\s+([A-Z]+)")
# URL 两种写法都认：带 scheme 的 `http://host:8080/x`，与 quickstart 惯用的裸 `localhost:8080/x`
CURL_URL = re.compile(r"(?:https?://[^\s'\"\\]+|localhost:\d+[^\s'\"\\]*)")
# URL 的形态：(scheme)(host)(:port)(/path)
URL_PARTS = re.compile(r"^(?:https?://)?([A-Za-z0-9.\-]+)(?::(\d+))?(/[^\s]*)?$")
# -d 后面的单/双引号内容（不允许内嵌同种引号，quickstart 的 JSON 只用双引号包在单引号里）
CURL_DATA = re.compile(r"-d\s+'([^']*)'")
CURL_DATA2 = re.compile(r'-d\s+"([^"]*)"')
# 示例里的占位符形态 <name>
HOLDER = re.compile(r"<([A-Za-z0-9_]+)>")
# 契约里的路径变量
VAR = re.compile(r"\{([A-Za-z0-9_]+)\}")
LOCAL_HOST = re.compile(r"localhost:(\d+)")
# R5 只认「带路径」的 localhost:PORT（`localhost:8080/api/...`）：裸 `http://localhost:5173`
# 是前端 dev server 的地址，不属于服务端口，把它算进来会误伤。
LOCAL_HOST_PATH = re.compile(r"localhost:(\d+)(/[^\s`'\")\]]*)")
ENV_PLACEHOLDER = re.compile(r"\$\{([A-Z0-9_]+)(?::([^}]*))?\}")
CONFIG_ROW = re.compile(r"^\|\s*`([A-Z][A-Z0-9_]*)`\s*\|\s*(.+?)\s*\|\s*(.+?)\s*\|\s*$", re.M)


def norm(path: str) -> str:
    """把一侧的占位抹成 {}：{x} 与 <x> 都算一格（同 ADR 0147 的归一化思路）。"""
    path = VAR.sub("{}", path)
    return HOLDER.sub("{}", path)


def contract() -> tuple[dict[tuple[str, str], dict[str, object]], dict[str, dict[str, object]]]:
    spec = yaml.safe_load(SPEC.read_text(encoding="utf-8"))
    schemas = (spec.get("components") or {}).get("schemas") or {}
    ops: dict[tuple[str, str], dict[str, object]] = {}
    for path, item in (spec.get("paths") or {}).items():
        if not isinstance(item, dict):
            continue
        for method in METHODS:
            op = item.get(method.lower())
            if not isinstance(op, dict):
                continue
            body_schema: dict[str, object] | None = None
            req = op.get("requestBody")
            if isinstance(req, dict):
                content = req.get("content") or {}
                for media in content.values():
                    if isinstance(media, dict) and isinstance(media.get("schema"), dict):
                        schema = media["schema"]
                        ref = schema.get("$ref")
                        if isinstance(ref, str):
                            name = ref.split("/")[-1]
                            body_schema = schemas.get(name) if isinstance(schemas.get(name), dict) else None
                        else:
                            body_schema = schema
                        break
            ops[(method, norm(path))] = {
                "path": path,
                "vars": VAR.findall(path),
                "schema": body_schema,
            }
    return ops, schemas


def logical_curls(text: str) -> list[str]:
    """把 \\ 续行的 curl 拼成一条逻辑命令；不参与 curl 的行原样跳过。"""
    out: list[str] = []
    cur: list[str] | None = None
    for line in text.splitlines():
        if cur is not None:
            cur.append(line)
            if not CONT_LINE.search(line):
                out.append(" ".join(cur))
                cur = None
            continue
        if CURL_LINE.search(line):
            if CONT_LINE.search(line):
                cur = [line]
            else:
                out.append(line)
    if cur is not None:
        out.append(" ".join(cur))
    return out


def main() -> int:
    doc = DOC.read_text(encoding="utf-8")
    ops, _ = contract()
    problems: list[str] = []

    # ---- R1 / R2 / R3：逐条 curl ----
    api_requests = 0
    bodies = 0
    holders = 0
    unparsed = 0
    for cmd in logical_curls(doc):
        url_match = CURL_URL.search(cmd)
        # 取不到 URL 说明解析器坏了（不是文档写错），计入下限而不是业务缺口（ADR 0165）
        if url_match is None:
            unparsed += 1
            continue
        parts = URL_PARTS.match(url_match.group(0))
        if parts is None:
            unparsed += 1
            continue
        path = (parts.group(3) or "/").split("?")[0].rstrip("/") or "/"
        if not path.startswith("/api"):
            continue  # /actuator/health 之类：不是业务示例
        api_requests += 1
        method = (CURL_METHOD.search(cmd).group(1) if CURL_METHOD.search(cmd) else "GET").upper()
        if method not in SIDED:
            problems.append(f"R1 方法 {method} 不是契约会用的方法")
            continue
        key = (method, norm(path))
        entry = ops.get(key)
        if entry is None:
            problems.append(f"R1 {method} {path} 不在契约里（契约找不到同一形状的操作）")
            continue

        # R2 占位符名：位置对了，再比名字序列
        written = HOLDER.findall(path)
        holders += len(written)
        expected = list(entry["vars"])
        if len(written) != len(expected) or any(w != e for w, e in zip(written, expected)):
            problems.append(
                f"R2 {method} {path} 的占位符 {written} 与契约路径变量 {expected}（{entry['path']}）不一致"
            )

        # R3 请求体
        data = CURL_DATA.search(cmd) or CURL_DATA2.search(cmd)
        if data is None:
            continue
        bodies += 1
        raw = data.group(1)
        try:
            payload = json.loads(raw)
        except json.JSONDecodeError as exc:
            problems.append(f"R3 {method} {path} 的 -d 不是合法 JSON（{exc.msg}）：{raw[:90]}")
            continue
        if not isinstance(payload, dict):
            problems.append(f"R3 {method} {path} 的 -d 不是 JSON 对象")
            continue
        schema = entry["schema"]
        if schema is None:
            problems.append(f"R3 {method} {path} 在契约里没有 requestBody schema，示例却带了 body")
            continue
        props = set((schema.get("properties") or {}).keys())
        required = set(schema.get("required") or [])
        extra = sorted(set(payload.keys()) - props)
        missing = sorted(required - set(payload.keys()))
        if extra:
            problems.append(
                f"R3 {method} {path} 的 body 多出契约没有的键 {extra}（契约 properties={sorted(props)}）"
            )
        if missing:
            problems.append(f"R3 {method} {path} 的 body 缺契约必填键 {missing}")

    # ---- R4 配置表 ----
    env_default: dict[str, set[str]] = {}
    for env, default in ENV_PLACEHOLDER.findall(YML.read_text(encoding="utf-8")):
        env_default.setdefault(env, set()).add(default)
    rows = CONFIG_ROW.findall(doc)
    config_rows = 0
    for env, value, _ in rows:
        config_rows += 1
        value = value.strip()
        if env not in env_default:
            problems.append(f"R4 配置表列了 {env}，application.yml 里没有 ${{{env}:...}} 这个占位符")
            continue
        actual = env_default[env]
        ref = re.match(r"^同\s*`([A-Z][A-Z0-9_]*)`$", value)
        if ref is not None:
            if ref.group(1) not in env_default:
                problems.append(f"R4 配置表 {env} 写「同 {ref.group(1)}」，但 yml 里没有该占位符")
            continue
        literal = "" if value == "空" else value.strip("` ")
        if literal not in actual:
            problems.append(f"R4 配置表 {env} 的默认值写 {value!r}，yml 实际 {sorted(actual)}")

    # ---- R5 端口 ----
    port_match = re.search(r"^server:\s*\n\s+port:\s*(\d+)", YML.read_text(encoding="utf-8"), re.M)
    if port_match is None:
        problems.append("R5 application.yml 里取不到 server.port 字面量")
    else:
        port = port_match.group(1)
        host_ports = LOCAL_HOST_PATH.findall(doc)
        if host_ports:
            for seen in sorted({p for p, _ in host_ports}):
                if seen != port:
                    problems.append(f"R5 文档里写 localhost:{seen}，server.port 是 {port}")

    # ---- 自证下限 ----
    below: list[str] = []
    if unparsed:
        below.append(f"{unparsed} 条 curl 取不到 URL——先查 CURL_URL / URL_PARTS 解析器")
    if api_requests < MIN_API_REQUESTS:
        below.append(f"/api 示例只解析到 {api_requests} 个（下限 {MIN_API_REQUESTS}）")
    if bodies < MIN_BODIES:
        below.append(f"内联 body 只解析到 {bodies} 处（下限 {MIN_BODIES}）")
    if holders < MIN_PLACEHOLDERS:
        below.append(f"路径占位符只解析到 {holders} 个（下限 {MIN_PLACEHOLDERS}）")
    if config_rows < MIN_CONFIG_ROWS:
        below.append(f"配置表只解析到 {config_rows} 行（下限 {MIN_CONFIG_ROWS}）")
    if len(LOCAL_HOST_PATH.findall(doc)) < MIN_HOST_PORTS:
        below.append(
            f"带路径的 localhost:PORT 只出现 {len(LOCAL_HOST_PATH.findall(doc))} 处（下限 {MIN_HOST_PORTS}）"
        )
    if below and not problems:
        print("[FAIL] 解析下限失守——先确认解析器，不要当成业务缺口：")
        for item in below:
            print(f"  - {item}")
        return 2

    if problems:
        print(f"[FAIL] quickstart 与契约/yml 有 {len(problems)} 处不一致：")
        for item in problems:
            print(f"  - {item}")
        if below:
            print("  另有解析下限失守（可能是同一次变异导致的连带）：")
            for item in below:
                print(f"  - {item}")
        return 1

    print("[OK] quickstart 的示例都能从契约和 yml 里核对出来：")
    print(f"  /api 请求 {api_requests} 个，方法 + 路径全部命中契约；占位符 {holders} 个与路径变量同名")
    print(f"  内联 body {bodies} 处，键集合是契约 properties 的子集，required 一个不缺")
    print(f"  配置表 {config_rows} 行，ENV 均在 yml 有占位符、默认值一致")
    print(f"  带路径的 localhost:PORT {len(LOCAL_HOST_PATH.findall(doc))} 处，端口 = server.port = {port}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
