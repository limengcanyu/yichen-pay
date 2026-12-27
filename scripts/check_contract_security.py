#!/usr/bin/env python3
"""校验契约的鉴权声明逐操作显式，且与后端的实际保护集合一致。

背景（ADR 0190）：`docs/openapi.yaml` 第 19 行有一条全局 `security: [{ApiKeyAuth: []}]`，
136 个操作里有 10 个（支付、对账、调试）**省略了 `security` 键**，靠继承全局工作。而运行时
它们确实被 `ApiKeyFilter` 保护——正确性挂在那一行全局声明上，没有任何东西检查这件事：

  * 删掉全局那四行，10 个端点当场从「需要 key」变成「无需鉴权」，契约看起来更干净、
    `OpenApiContractTest` 只校验路径与方法、`mkdocs --strict` 只查链接，全部绿；
  * `security: []`（显式公开）与「不写」（继承全局）只差几个字符，语义相反；
  * `PROTECTED_PREFIXES` 把 `/api/plans` 写成 `/api/plan`，21 个操作运行时裸奔，
    契约照旧声明 `ApiKeyAuth`，文档看起来完全正常；
  * 控制台的 permitAll（login / csrf）与契约里那两处 `security: []` 是两处独立手抄。

判定分六段：

  R1 每个操作必须有 `security` 键（`security: []` 也算），省略即红——不许靠继承全局。
  R2 路径命中 `ApiKeyFilter.PROTECTED_PREFIXES` → 必须恰好声明 `ApiKeyAuth`。
  R3 未命中的非控制台操作 → 必须显式空声明（当前只有 `/api/notifications/**`）。
  R4 控制台端点：`ConsoleSecurityConfig` 的 permitAll → 必须空声明；
     其余 → 必须恰好 `ConsoleSession`。
  R5 保护前缀自证：每个前缀至少被一个契约操作命中（拼错即红），且前缀数 ≥ 5。
  R6 自证计数（ADR 0165）：契约操作 ≥ 100、控制台操作 ≥ 50、permitAll 解析 ≥ 2、
     保护前缀 ≥ 5，任何一侧扫到 0 条都不许报 OK。

只读脚本，不修改任何文件。CI 在 console job 里运行。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

import yaml

ROOT = Path(__file__).resolve().parents[1]
SPEC = ROOT / "docs" / "openapi.yaml"
JAVA_ROOT = ROOT / "yichen-pay-app" / "src" / "main" / "java"
API_KEY_FILTER = JAVA_ROOT / "io" / "github" / "rock" / "yichen" / "pay" / "app" / "security" / "ApiKeyFilter.java"
CONSOLE_SECURITY = JAVA_ROOT / "io" / "github" / "rock" / "yichen" / "pay" / "app" / "console" / "ConsoleSecurityConfig.java"

OPERATIONS = ("get", "post", "put", "patch", "delete")
API_KEY_SCHEME = "ApiKeyAuth"
CONSOLE_SCHEME = "ConsoleSession"
# permitAll 里只属于运行面、不在业务契约里的前缀
RUNTIME_ONLY = ("/actuator",)


# ------------------------------------------------------------------ 后端侧


def protected_prefixes() -> list[str]:
    """`ApiKeyFilter.PROTECTED_PREFIXES` 的字面前缀列表。"""

    src = API_KEY_FILTER.read_text(encoding="utf-8")
    hit = re.search(r"PROTECTED_PREFIXES\s*=\s*List\.of\((.*?)\);", src, re.S)
    if not hit:
        return []
    return re.findall(r'"([^"]+)"', hit.group(1))


def permit_all_paths() -> list[str]:
    """`ConsoleSecurityConfig` 里 `requestMatchers(...).permitAll()` 的路径字面量。

    参数块里不许出现括号——`requestMatchers(HttpMethod.GET, "/x")` 是允许的（`HttpMethod.GET`
    是一个方法引用而不是嵌套括号），但一旦允许跨括号，正则会从第一个 `requestMatchers(` 一路吃到
    很后面那个 `.permitAll()`，把中间的 `hasRole("PLATFORM_ADMIN")` 与整片控制台路径都当成
    permitAll 路径（ADR 0190 反向验证 R5 之前先用它试过一次，70 个「permitAll 路径」里 60 多个
    是假的）。`anyRequest().permitAll()` 不是路径，不进清单。
    """

    src = CONSOLE_SECURITY.read_text(encoding="utf-8")
    out: list[str] = []
    for hit in re.finditer(r"requestMatchers\(([^()]*)\)\s*\.permitAll\(\)", src, re.S):
        out.extend(re.findall(r'"([^"]+)"', hit.group(1)))
    return out


def under_prefix(path: str, prefix: str) -> bool:
    """与 `ApiKeyFilter.shouldNotFilter` 同义：等于前缀，或以「前缀 + /」开头。"""

    return path == prefix or path.startswith(prefix + "/")


def match_request(path: str, pattern: str) -> bool:
    """Spring `requestMatchers` 的两种形态：精确路径，或 `/**` 后缀。"""

    if pattern.endswith("/**"):
        base = pattern[: -len("/**")]
        return path == base or path.startswith(base + "/")
    return path == pattern


def under_any(path: str, patterns: list[str]) -> bool:
    return any(match_request(path, p) for p in patterns)


# ------------------------------------------------------------------ 契约侧


def contract_operations() -> list[tuple[str, str, object]]:
    """(方法, 路径, security 原值)；`security` 缺键时原值为 None。"""

    spec = yaml.safe_load(SPEC.read_text(encoding="utf-8"))
    out = []
    for path, item in spec["paths"].items():
        for method, op in item.items():
            if method not in OPERATIONS or not isinstance(op, dict):
                continue
            out.append((method.upper(), path, op.get("security", None), "security" in op))
    return out


def schemes_of(raw) -> set[str]:
    if not raw:
        return set()
    return {name for entry in raw for name in entry}


# ------------------------------------------------------------------ 判定


def main() -> int:
    operations = contract_operations()
    protected = protected_prefixes()
    permits = [p for p in permit_all_paths() if not any(under_prefix(p, rt) for rt in RUNTIME_ONLY)]

    # R6 自证计数先跑：解析器漏读某种写法时，后面的判定会「全都对」
    if len(operations) < 100:
        print(f"[FAIL] 契约只解析到 {len(operations)} 个操作，少于 100 个——解析器漏了写法，不许报 OK（ADR 0165）")
        return 1
    if len(protected) < 5:
        print(f"[FAIL] ApiKeyFilter 只解析到 {len(protected)} 个保护前缀，少于 5 个——保护整族端点会静默裸奔")
        return 1
    if len(permits) < 2:
        print(f"[FAIL] ConsoleSecurityConfig 只解析到 {len(permits)} 个 permitAll 业务路径，少于 2 个——解析口径失效")
        return 1
    console_ops = [o for o in operations if o[1].startswith("/api/console/")]
    if len(console_ops) < 50:
        print(f"[FAIL] 契约只解析到 {len(console_ops)} 个控制台操作，少于 50 个——解析口径失效")
        return 1

    problems: list[str] = []
    counts = {"api_key": 0, "console": 0, "public": 0}
    covered: dict[str, int] = {p: 0 for p in protected}

    for method, path, raw, has_key in operations:
        where = f"{method} {path}"
        if not has_key or raw is None and not has_key:
            problems.append(f"R1 {where} 没有声明 security——靠继承全局，删掉 openapi.yaml 的 security 即静默裸奔")
            continue
        schemes = schemes_of(raw)
        is_protected = any(under_prefix(path, prefix) for prefix in protected)
        if is_protected:
            covered[next(prefix for prefix in protected if under_prefix(path, prefix))] += 1
            if schemes != {API_KEY_SCHEME}:
                problems.append(
                    f"R2 {where} 落在保护前缀下，契约却声明 {sorted(schemes) or '公开'}——文档与运行时相反"
                )
                continue
            counts["api_key"] += 1
            continue
        if path.startswith("/api/console/"):
            if under_any(path, permits):
                if schemes:
                    problems.append(
                        f"R4 {where} 在 ConsoleSecurityConfig 里是 permitAll，契约却声明 {sorted(schemes)}"
                    )
                    continue
                counts["public"] += 1
                continue
            if schemes != {CONSOLE_SCHEME}:
                problems.append(
                    f"R4 {where} 是控制台端点，契约声明 {sorted(schemes) or '公开'}，应为 ConsoleSession"
                )
                continue
            counts["console"] += 1
            continue
        if schemes:
            problems.append(
                f"R3 {where} 不在任何保护前缀下，契约却声明 {sorted(schemes)}——文档说要 key、运行时裸奔"
            )
            continue
        counts["public"] += 1

    for prefix, count in covered.items():
        if count == 0:
            problems.append(f"R5 保护前缀 {prefix} 没有任何契约操作落在其下——拼错即整族端点静默裸奔")

    if problems:
        print(f"[FAIL] 契约的鉴权声明与运行时保护集合对不上，共 {len(problems)} 处：")
        for problem in problems:
            print(f"  - {problem}")
        return 1

    print(
        f"[OK] {len(operations)} 个操作的鉴权声明全部显式且与运行时的保护集合一致："
        f"{counts['api_key']} 个开放 API 声明 ApiKeyAuth、{counts['console']} 个控制台端点声明 ConsoleSession、"
        f"{counts['public']} 个公开端点显式空声明（{', '.join(permits)}）；"
        f"保护前缀 {len(protected)} 个均被契约操作命中；无一处在靠继承全局 security"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
