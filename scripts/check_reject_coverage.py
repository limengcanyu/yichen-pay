#!/usr/bin/env python3
"""校验契约声明的拒绝响应覆盖代码里真实存在的拒绝出口（ADR 0203）。

背景：ADR 0191 的 `check_error_responses.py` 把「429 / 413 必须声明」绑在一条错误的判据上——
R6 只要求「声明了 `ApiKeyAuth` 的操作」声明 429 与 413。但两个过滤器的覆盖范围与鉴权方式无关：

  * `RequestBodyLimitFilter` 只判 `maxBytes <= 0` 才关闭（`shouldNotFilter` 里没有路径判断），
    **任何带请求体的请求都可能 413**——控制台 27 个带 body 的写操作一个都没声明。
  * `RateLimitFilter` / `MerchantRateLimitFilter` 只覆盖 `ApiPaths.PROTECTED`（后者是前者子集），
    控制台确实不需要 429；但 `ConsoleLoginAttemptLimiter` 会抛 `LoginAttemptsExceededException`，
    由 `ApiExceptionHandler` 映射成 429 并带 `Retry-After`——`POST /api/console/auth/login`
    是唯一不在 PROTECTED 里却真的会 429 的端点，契约只写了 200 / 401。
  * 更刺眼的是 401：10 个最核心的开放 API（创建支付、查支付、退款、关单、对账三件、调试回款）
    声明了 429 却没声明 401——调用方按契约生成客户端，看不出这些端点要带 `X-API-Key`。

三处都属同一件事：**「代码里真的会返回这个码」与「契约里承诺了这个码」是两份独立知识，
没有任何东西比对它们**。判定分六段：

  R1 请求体上限：契约里每个带 `requestBody` 的操作必须声明 413（与鉴权方式无关）；
     反过来，声明了 413 的操作必须真的带请求体（否则是死声明）。
  R2 限流：`ApiPaths.PROTECTED` 内每个操作必须声明 429（IP 限流 + 商户配额都在这条前缀里）；
     登录端点也必须声明 429（登录失败限流），且 `429` 引用的响应必须声明 `Retry-After` 头。
     反过来，声明 429 的操作必须落在 PROTECTED 或登录端点里。
  R3 鉴权：声明 `ApiKeyAuth` 的操作必须声明 401；反向豁免——`security: []` 的登录端点也真的会
     401（密码错），所以 401 不做「必须在鉴权集合内」的反向判定，只要求出口存在。
  R4 出口收敛：能产出 413 的 Java 文件只能是 `RequestBodyLimitFilter`（过滤器直接拒）与
     `ApiExceptionHandler`（chunked 请求被截断后 Jackson 抛 `HttpMessageNotReadableException`，
     按原因转 413）；能产出 429 的只能是 `RateLimitFilter` / `MerchantRateLimitFilter` /
     `ApiExceptionHandler`（登录失败限流）；能产出 401 的只能是 `ApiKeyFilter` /
     `ActuatorSecurityFilter` / `ConsoleSecurityConfig` / `ApiExceptionHandler`。
     清单与真实文件**双向**比对：多一个文件说明绕过了统一出口，少一个说明清单僵化。
     判定只认 `setStatus(...)` / `status(HttpStatus.X)` / `SC_UNAUTHORIZED` / `sendError(...)`
     这几种**真的写出状态**的形态——`StatusMessages` 是「状态码 → 中文文案」的映射表（ADR 0191），
     不产出响应，若按「出现码值/常量名」判定会把整张文案表扫成出口。
  R5 组件形状：`PayloadTooLarge` / `RateLimited` 两个共享响应必须存在、都 `$ref` 到 `ErrorResponse`，
     `RateLimited` 必须声明 `Retry-After`；`Unauthorized` 同样 `$ref` 到 `ErrorResponse`。
  R6 自证计数（ADR 0165）：带请求体操作 ≥ 35、ApiKeyAuth 操作 ≥ 30、413 声明 ≥ 35、
     429 声明 ≥ 30、401 声明 ≥ 120、出口文件 ≥ 7；任何一侧退化都不许报 OK。

只读脚本，不修改任何文件。CI 在 console job 里运行。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

import yaml

ROOT = Path(__file__).resolve().parents[1]
SPEC = ROOT / "docs" / "openapi.yaml"
APP = ROOT / "yichen-pay-app/src/main/java"
APP_PKG = APP / "io/github/rock/yichen/pay/app"

OPERATIONS = ("get", "post", "put", "patch", "delete")
LOGIN_PATH = "/api/console/auth/login"

# R4 出口清单：码值 → 允许产出它的文件名。
EXIT_OWNERS = {
    "413": {"RequestBodyLimitFilter.java", "ApiExceptionHandler.java"},
    "429": {"RateLimitFilter.java", "MerchantRateLimitFilter.java", "ApiExceptionHandler.java"},
    "401": {
        "ApiKeyFilter.java",
        "ActuatorSecurityFilter.java",
        "ConsoleSecurityConfig.java",
        "ApiExceptionHandler.java",
    },
}

# 只认「真的写出这个状态」的调用形态。`StatusMessages` 那种「状态码 → 文案」的映射表虽然不是出口，
# 但它里面同样有 `HttpStatus.UNAUTHORIZED.value()` 这类比较；把判断放宽到「出现码值/常量名」会把
# 文案表整张扫成出口，所以这里只匹配 setStatus / status(HttpStatus.X) / sendError 三种写法。
CODE_PATTERNS = {
    "413": re.compile(
        r"setStatus\(\s*(?:413\b|HttpServletResponse\.SC_REQUEST_ENTITY_TOO_LARGE)"
        r"|status\(\s*HttpStatus\.PAYLOAD_TOO_LARGE"
        r"|sendError\(\s*413\b"
    ),
    "429": re.compile(
        r"setStatus\(\s*(?:429\b|HttpServletResponse\.SC_TOO_MANY_REQUESTS)"
        r"|status\(\s*HttpStatus\.TOO_MANY_REQUESTS"
        r"|sendError\(\s*429\b"
    ),
    # 过滤器的 401 走私有 helper `writeJson(response, HttpServletResponse.SC_UNAUTHORIZED, ...)`，
    # 状态码是实参不是 `setStatus(...)` 的字面量，所以这一条直接认常量名（`StatusMessages` 用的是
    # `HttpStatus.UNAUTHORIZED.value()`，不含 `SC_UNAUTHORIZED`，不会被误扫）。
    "401": re.compile(
        r"setStatus\(\s*(?:401\b|HttpServletResponse\.SC_UNAUTHORIZED)"
        r"|status\(\s*HttpStatus\.UNAUTHORIZED"
        r"|SC_UNAUTHORIZED"
        r"|sendError\(\s*401\b"
    ),
}

MIN_BODY_OPS = 35
MIN_API_KEY_OPS = 30
MIN_413 = 35
MIN_429 = 30
MIN_401 = 120
MIN_EXIT_FILES = 7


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


def read_protected_prefixes() -> list[str]:
    text = strip_comments((APP_PKG / "security/ApiPaths.java").read_text(encoding="utf-8"))
    block = re.search(r"PROTECTED\s*=\s*List\.of\((.*?)\);", text, re.DOTALL)
    if not block:
        return []
    return re.findall(r'"([^"]+)"', block.group(1))


def under(path: str, prefix: str) -> bool:
    return path == prefix or path.startswith(prefix + "/")


def operations() -> list[dict[str, object]]:
    doc = yaml.safe_load(SPEC.read_text(encoding="utf-8"))
    found: list[dict[str, object]] = []
    for path, ops in doc["paths"].items():
        for method, op in ops.items():
            if method not in OPERATIONS:
                continue
            security = op.get("security") or []
            found.append(
                {
                    "path": path,
                    "method": method,
                    "op": op,
                    "codes": set((op.get("responses") or {}).keys()),
                    "body": "requestBody" in op,
                    "api_key": any("ApiKeyAuth" in one for one in security),
                }
            )
    return found


def ref_response(doc: dict[str, object], name: str) -> dict[str, object] | None:
    responses = (doc.get("components") or {}).get("responses") or {}
    return responses.get(name)


def points_to_error_response(component: dict[str, object] | None) -> bool:
    if not component:
        return False
    for media in (component.get("content") or {}).values():
        ref = ((media or {}).get("schema") or {}).get("$ref", "")
        if str(ref).endswith("/ErrorResponse"):
            return True
    return False


def main() -> int:
    problems: list[str] = []
    ops = operations()
    prefixes = read_protected_prefixes()
    doc = yaml.safe_load(SPEC.read_text(encoding="utf-8"))

    body_ops = [o for o in ops if o["body"]]
    api_key_ops = [o for o in ops if o["api_key"]]

    def where(one: dict[str, object]) -> str:
        return f'{one["method"].upper()} {one["path"]}'

    # R1 请求体上限
    for one in body_ops:
        if "413" not in one["codes"]:
            problems.append(
                f"R1 {where(one)} 带请求体却没声明 413：RequestBodyLimitFilter 对所有路径生效，"
                "请求体超限时它真的会返回 413")
    for one in ops:
        if "413" in one["codes"] and not one["body"]:
            problems.append(f"R1 {where(one)} 声明了 413 却没有请求体，这条声明永远不会发生")

    # R2 限流
    for one in ops:
        limited = any(under(str(one["path"]), prefix) for prefix in prefixes)
        login = one["path"] == LOGIN_PATH
        if limited and "429" not in one["codes"]:
            problems.append(
                f"R2 {where(one)} 落在 /api/* 受保护前缀下却没声明 429：IP 限流与商户配额都会返回 429")
        if login and "429" not in one["codes"]:
            problems.append(f"R2 {where(one)} 是登录端点却没声明 429：登录失败限流（ADR 0025）会返回 429")
        if "429" in one["codes"] and not limited and not login:
            problems.append(
                f"R2 {where(one)} 声明了 429 却既不在受保护前缀下、也不是登录端点，没有任何出口会产生它")
    rate_limited = ref_response(doc, "RateLimited") or {}
    if "Retry-After" not in (rate_limited.get("headers") or {}):
        problems.append("R2 RateLimited 组件没有声明 Retry-After 头：限流器真的会带这个头")

    # R3 鉴权
    for one in api_key_ops:
        if "401" not in one["codes"]:
            problems.append(
                f"R3 {where(one)} 声明了 ApiKeyAuth 却没声明 401：缺 Key 或 Key 错误时 ApiKeyFilter 返回 401")

    # R4 出口收敛
    actual: dict[str, set[str]] = {code: set() for code in EXIT_OWNERS}
    for path in sorted(APP.rglob("*.java")):
        text = strip_comments(path.read_text(encoding="utf-8"))
        for code, pattern in CODE_PATTERNS.items():
            if pattern.search(text):
                actual[code].add(path.name)
    for code, owners in EXIT_OWNERS.items():
        extra = actual[code] - owners
        missing = owners - actual[code]
        for name in sorted(extra):
            problems.append(
                f"R4 {name} 直接产出 {code}，但 {code} 只允许由 {sorted(owners)} 产出："
                "绕开统一出口的拒绝响应不会带 message，也不会被契约覆盖")
        for name in sorted(missing):
            problems.append(f"R4 出口清单写着 {name} 会产生 {code}，但它已经不再产出：清单僵化，删掉这一项")

    # R5 组件形状
    for name in ("PayloadTooLarge", "RateLimited", "Unauthorized"):
        if not points_to_error_response(ref_response(doc, name)):
            problems.append(f"R5 components.responses.{name} 不存在或没引用 ErrorResponse")

    # R6 自证计数
    counts = {
        "带请求体的操作": (len(body_ops), MIN_BODY_OPS),
        "ApiKeyAuth 操作": (len(api_key_ops), MIN_API_KEY_OPS),
        "413 声明": (sum(1 for o in ops if "413" in o["codes"]), MIN_413),
        "429 声明": (sum(1 for o in ops if "429" in o["codes"]), MIN_429),
        "401 声明": (sum(1 for o in ops if "401" in o["codes"]), MIN_401),
        "出口文件": (len(set().union(*actual.values())), MIN_EXIT_FILES),
    }
    for label, (value, floor) in counts.items():
        if value < floor:
            problems.append(f"R6 {label}只解析到 {value}（下限 {floor}）：解析器退化了，不许报 OK")

    if problems:
        for one in problems:
            print(f"[FAIL] {one}")
        print(f"[FAIL] 拒绝响应覆盖：{len(problems)} 处不一致（ADR 0203）")
        return 1

    print(
        f"[OK] 拒绝响应覆盖：{len(body_ops)} 个带请求体操作全部声明 413、"
        f"{len(api_key_ops)} 个 ApiKeyAuth 操作全部声明 401、"
        f"{sum(1 for o in operations() if '429' in o['codes'])} 个 429 声明与限流前缀逐一对上；"
        "401 / 413 / 429 三个码的出口各收敛在唯一组件里，共享响应都引用 ErrorResponse（ADR 0203）")
    return 0


if __name__ == "__main__":
    sys.exit(main())
