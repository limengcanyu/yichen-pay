#!/usr/bin/env python3
"""校验 scripts/e2e.sh 调用的端点命中 OpenAPI 契约（ADR 0182）。

`scripts/e2e.sh` 是发布前唯一的端到端验收，路径是手抄契约的字面量：

    request GET "/api/payments/$PAYMENT_ID"
    request POST "/api/reconciliation/statements?provider=$PROVIDER"

这些路径从来没有跟契约比对过。ADR 0142 / 0147 守的是控制台前端 TS 的调用，ADR 0181 守的是
文档表格，shell 脚本两头不覆盖。而 e2e 只在 `docker compose up` 之后与发布前跑：方法写错是 405、
路径少一段是 404、query 键改名是「静默回落默认值」，`bash -n` 全都通过，失败信息看起来像环境没起来。

判定分四段加一条结构守卫：

  R1 每个 `request METHOD PATH` 的「方法 + 归一化路径（`$VAR` 抹成 `{}`）」必须命中契约；
  R2 PATH 里的 query 键必须是契约该操作 query 参数的子集；
  R3 不在业务契约里的端点（运行面，如 `/actuator/health`）必须登记进 `OUTSIDE_CONTRACT` 并写明理由，
     且白名单里的键必须真被调用——点了不用的白名单会盖住真实的端点缺失（同 ADR 0178 的反证）；
  R4 不许绕过 `request()`：除函数体内的 `curl "${args[@]}"`、`require curl` 与注释外，
     出现 `curl` 且带 `/api/` 或 `$BASE_URL` 的行都报红（绕过就绕过了状态码收集与 API Key，
     而且守卫看不见）；
  结构守卫：`request()` 定义必须存在，调用数与端点数不得低于下限（防空真，ADR 0165）。

只读脚本，不修改任何文件。CI 在 console job 里运行。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

import yaml

ROOT = Path(__file__).resolve().parent.parent
SPEC = ROOT / "docs/openapi.yaml"
E2E = ROOT / "scripts/e2e.sh"

METHODS = ("GET", "POST", "PUT", "DELETE", "PATCH")

# 不在业务契约里的端点：这是运行面，OpenAPI 只管业务 API。每条必须写理由，且必须真被调用。
OUTSIDE_CONTRACT = {
    ("GET", "/actuator/health"): "运行面健康检查，不属于业务 API 契约（Actuator 端点从不进 openapi.yaml）",
}

# 解析退化的下限：读到的调用太少说明脚本形态变了，不许以 [OK] 退出。
MIN_CALLS = 15
MIN_ENDPOINTS = 8
MIN_SPEC_OPS = 120

CALL = re.compile(r"^\s*request\s+(GET|POST|PUT|DELETE|PATCH)\s+(\"[^\"]*\"|'[^']*'|\S+)", re.M)
FUNC = re.compile(r"^request\(\)\s*\{", re.M)
VARISH = re.compile(r"\$\{[A-Za-z_][A-Za-z0-9_]*\}|\$[A-Za-z_][A-Za-z0-9_]*|\$\(\([^)]*\)\)")
VAR = re.compile(r"\{([A-Za-z0-9_]+)\}")

# request() 体内那一行是唯一允许出现 curl 的地方（收集状态码），其余都要走 request()。
ALLOWED_CURL = ('curl "${args[@]}"', "require curl")


def norm(path: str) -> str:
    """把 `{xxx}` 抹成 `{}`：位置对了才谈得上比名字（同 ADR 0147 / 0181）。"""
    return VAR.sub("{}", path)


def contract_ops() -> dict[tuple[str, str], tuple[str, set[str]]]:
    spec = yaml.safe_load(SPEC.read_text(encoding="utf-8"))
    shared = (spec.get("components") or {}).get("parameters") or {}
    ops: dict[tuple[str, str], tuple[str, set[str]]] = {}
    for path, item in (spec.get("paths") or {}).items():
        for method in METHODS:
            op = item.get(method.lower())
            if not isinstance(op, dict):
                continue
            query: set[str] = set()
            for param in op.get("parameters") or []:
                if isinstance(param, dict) and "$ref" in param:
                    param = shared.get(param["$ref"].split("/")[-1]) or {}
                if isinstance(param, dict) and param.get("in") == "query":
                    query.add(str(param.get("name")))
            key = (method, norm(path))
            if key in ops:
                raise SystemExit(f"契约里两个路径归一化后相同：{ops[key][0]} 与 {path}")
            ops[key] = (path, query)
    return ops


def e2e_calls(text: str) -> list[tuple[str, str, str]]:
    """返回（方法, 归一化路径, 原始路径）——shell 变量一律抹成 `{}`。"""
    calls: list[tuple[str, str, str]] = []
    for method, raw in CALL.findall(text):
        path = raw.strip("\"'")
        # 先抹变量、再切 query：值里带 = 或 & 时先切会把键切错。
        flat = VARISH.sub("{}", path)
        calls.append((method, flat.split("?")[0], path))
    return calls


def bare_curl(text: str) -> list[tuple[int, str]]:
    hits: list[tuple[int, str]] = []
    for number, line in enumerate(text.splitlines(), 1):
        stripped = line.strip()
        if not stripped or stripped.startswith("#"):
            continue
        if "curl" not in stripped:
            continue
        if any(allowed in stripped for allowed in ALLOWED_CURL):
            continue
        if "/api/" in stripped or "$BASE_URL" in stripped:
            hits.append((number, stripped))
    return hits


def main() -> int:
    ops = contract_ops()
    if len(ops) < MIN_SPEC_OPS:
        print(f"[FAIL] 契约只解析出 {len(ops)} 个操作，少于 {MIN_SPEC_OPS}，脚本读错了结构")
        return 2

    text = E2E.read_text(encoding="utf-8")
    if not FUNC.search(text):
        print("[FAIL] scripts/e2e.sh 里找不到 request() 函数定义：解析口径失效（ADR 0182）")
        return 2

    calls = e2e_calls(text)
    if len(calls) < MIN_CALLS:
        print(f"[FAIL] scripts/e2e.sh 只解析出 {len(calls)} 处 request 调用，少于 {MIN_CALLS}，脚本读错了结构")
        return 2

    problems: list[str] = []
    seen: set[tuple[str, str]] = set()
    for method, path, raw in calls:
        seen.add((method, path))
        if (method, path) in OUTSIDE_CONTRACT:
            continue
        hit = ops.get((method, path))
        if hit is None:
            problems.append(f"scripts/e2e.sh 的 request {method} {raw} 在契约里没有这个操作（ADR 0182）")
            continue
        contract_path, allowed = hit
        _, _, query = raw.partition("?")
        if query:
            keys = [part.split("=")[0].strip() for part in query.split("&") if part.strip()]
            stray = sorted(set(keys) - allowed)
            if stray:
                problems.append(
                    f"scripts/e2e.sh 的 {method} {path} 写了契约没有的 query 键 {stray}"
                    f"（契约查询参数：{sorted(allowed)}）：Spring 会静默丢弃并回落默认值（ADR 0182）"
                )

    for (method, path), reason in OUTSIDE_CONTRACT.items():
        if (method, path) not in seen:
            problems.append(
                f"白名单 {method} {path} 并没有被 e2e 调用：点了不用会盖住真实端点缺失（ADR 0182，{reason}）"
            )

    if len(seen) < MIN_ENDPOINTS:
        problems.append(f"e2e 只覆盖了 {len(seen)} 个端点，少于 {MIN_ENDPOINTS}：解析可能没咬住（ADR 0182）")

    for number, line in bare_curl(text):
        problems.append(f"scripts/e2e.sh 第 {number} 行绕过 request() 直接 curl：{line[:80]}（ADR 0182）")

    if problems:
        print(f"[FAIL] e2e 端点与契约不一致：{len(problems)} 处（ADR 0182）")
        for problem in problems[:10]:
            print(f"  - {problem}")
        return 1

    print(
        f"[OK] scripts/e2e.sh {len(calls)} 处 request 调用、{len(seen)} 个端点全部命中契约"
        f"（契约 {len(ops)} 个操作；{len(OUTSIDE_CONTRACT)} 处运行面端点按理由豁免、均真被调用）；"
        "query 键均为契约参数子集；无绕过 request() 的裸 curl"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
