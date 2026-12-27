#!/usr/bin/env python3
"""校验错误响应：`message` 由所有出口真实返回，运行时会发生的 429 / 413 在契约里显式声明。

背景（ADR 0191）：契约的 `ErrorResponse` 把 `message` 列为必填，366 个错误响应条目里 356 个
引用它——对调用方的承诺是「任何错误响应都有一句可展示的话」。运行时却有两类出口不满足：

  * 29 处 `new ResponseStatusException(...)` 落到 Spring 兜底 `/error`，body 是
    `{timestamp,status,error,path}`，没有 `message`；前端 `errorMessage()` 读不到就退化成
    axios 的英文串。M141 已经在 `requireRange` 上踩过一次同样的坑；
  * 未映射路径 404、方法不支持 405、CSRF 拒绝 403、未捕获 500 同样走 `/error`。

另一处是状态码集合：运行时确实会返回 429（IP 限流、商户配额、登录失败限制）与 413（请求体上限），
而契约里 `429`、`413` 的声明条数是 0，`Retry-After` 也没有任何地方声明。

判定分七段：

  R1 每个 `@ExceptionHandler` 方法体必须含 `"message"` 键。
  R2 每个 servlet 过滤器写出的 JSON 必须含 `"message"`（含引用常量定义的形态）。
  R3 代码里出现 `new ResponseStatusException` 时，必须存在
     `@ExceptionHandler(ResponseStatusException.class)`。
  R4 必须有自定义 `ErrorAttributes` 且其中写入 `message`（`/error` 兜底被显式接管）。
  R5 契约里所有非 2xx、非 204 响应必须能追到 required 含 `message` 的 schema（跟随 `$ref` 链）。
  R6 每个声明 `ApiKeyAuth` 的操作必须声明 429（限流前缀全覆盖）、带 `requestBody` 的还要声明 413，
     且 429 引用的响应必须声明 `Retry-After` 头。
  R7 自证计数（ADR 0165）：异常处理器 ≥ 10、过滤器错误体 ≥ 3、非 2xx 响应条目 ≥ 300、
     `ApiKeyAuth` 操作 ≥ 31，任何一侧扫到 0 条都不许报 OK。

只读脚本，不修改任何文件。CI 在 console job 里运行。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

import yaml

ROOT = Path(__file__).resolve().parents[1]
SPEC = ROOT / "docs" / "openapi.yaml"
APP = ROOT / "yichen-pay-app" / "src" / "main" / "java"

OPERATIONS = ("get", "post", "put", "patch", "delete")
FAILURES: list[str] = []


def fail(message: str) -> None:
    FAILURES.append(message)


def java_files() -> list[Path]:
    return sorted(APP.rglob("*.java"))


def method_bodies(src: str, marker: str) -> list[str]:
    """返回每个 `marker` 之后第一个方法的方法体（花括号配平）。

    必须跳过注解自己的括号：`@ExceptionHandler({A.class, B.class})` 的 `{` 是注解参数列表，
    从那里开始配平会得到一个没有方法体的「方法」，R1 会把合法的处理器误报成缺 message。
    """

    bodies: list[str] = []
    for hit in re.finditer(re.escape(marker), src):
        cursor = hit.end()
        paren = src.find("(", cursor)
        if paren >= 0 and not src[cursor:paren].strip():
            depth = 0
            for idx in range(paren, len(src)):
                if src[idx] == "(":
                    depth += 1
                elif src[idx] == ")":
                    depth -= 1
                    if depth == 0:
                        cursor = idx + 1
                        break
        brace = src.find("{", cursor)
        if brace < 0:
            continue
        depth = 0
        for idx in range(brace, len(src)):
            char = src[idx]
            if char == "{":
                depth += 1
            elif char == "}":
                depth -= 1
                if depth == 0:
                    bodies.append(src[brace : idx + 1])
                    break
    return bodies


# ------------------------------------------------------------------ R1


def check_exception_handlers() -> int:
    handlers = 0
    for path in java_files():
        src = path.read_text(encoding="utf-8")
        for body in method_bodies(src, "@ExceptionHandler"):
            handlers += 1
            if '"message"' not in body:
                fail(f"R1 {path.name} 里的 @ExceptionHandler 方法体没有 message 键")
    return handlers


# ------------------------------------------------------------------ R2


def check_filter_bodies() -> int:
    bodies = 0
    for path in java_files():
        src = path.read_text(encoding="utf-8")
        constants = dict(re.findall(r'String\s+(\w+)\s*=\s*"((?:[^"\\]|\\.)*)"', src))
        for hit in re.finditer(r"getWriter\(\)\.write\((.+?)\)\s*;", src):
            argument = hit.group(1).strip()
            if argument.startswith('"'):
                payload = argument
            elif re.fullmatch(r"[A-Z][A-Z0-9_]*", argument):
                # 大写常量：必须能追到含 message 的字符串字面量
                payload = constants.get(argument)
            else:
                # 形如 writeJson(..., body) 的转发：函数参数不是错误体本身，跳过
                continue
            bodies += 1
            if payload is None:
                fail(f"R2 {path.name} 写出的错误体 {argument} 找不到字符串定义")
            elif "message" not in payload:
                fail(f"R2 {path.name} 写出的错误体缺少 message 键")
    return bodies


# ------------------------------------------------------------------ R3


def check_status_exception_covered() -> None:
    users = [
        path.name
        for path in java_files()
        if "new ResponseStatusException" in path.read_text(encoding="utf-8")
    ]
    if not users:
        return
    covered = any(
        "@ExceptionHandler(ResponseStatusException.class)" in path.read_text(encoding="utf-8")
        for path in java_files()
    )
    if not covered:
        fail(f"R3 {len(users)} 个文件抛 ResponseStatusException，但没有对应的 @ExceptionHandler（会落到 /error）")


# ------------------------------------------------------------------ R4


def check_fallback_error_attributes() -> None:
    owners = []
    for path in java_files():
        src = path.read_text(encoding="utf-8")
        if re.search(r"extends\s+DefaultErrorAttributes|implements\s+ErrorAttributes", src):
            owners.append((path.name, src))
    if not owners:
        fail("R4 没有任何自定义 ErrorAttributes：Spring 兜底 /error 的 body 不含 message")
        return
    # 要求「写入」而不是「读一下现有的 message」：只读键名也会命中 `attributes.get("message")`，
    # 那样把 put 改成别的键仍然会绿（反向验证 R4 实测过）。
    if not any(re.search(r'put\(\s*"message"', src) for _, src in owners):
        fail("R4 自定义 ErrorAttributes 没有写入 message 键")


# ------------------------------------------------------------------ R5


def resolve(node, components: dict, seen: int = 0):
    while isinstance(node, dict) and "$ref" in node and len(node) == 1 and seen < 6:
        ref = node["$ref"]
        if not ref.startswith("#/components/"):
            return node
        resolved = components
        for part in ref[len("#/components/") :].split("/"):
            resolved = resolved[part]
        node = resolved
        seen += 1
    return node


def requires_message(node, components: dict) -> bool:
    node = resolve(node, components)
    if not isinstance(node, dict):
        return False
    if "message" in (node.get("required") or []):
        return True
    return any(
        requires_message(sub, components)
        for key in ("allOf", "oneOf", "anyOf")
        for sub in (node.get(key) or [])
    )


def contract_operations(spec: dict) -> list[tuple[str, str, dict]]:
    out = []
    for path, item in spec["paths"].items():
        for method, op in item.items():
            if method not in OPERATIONS or not isinstance(op, dict):
                continue
            out.append((method.upper(), path, op))
    return out


def check_contract_error_bodies(spec: dict) -> int:
    components = spec["components"]
    total = 0
    for _, path, op in contract_operations(spec):
        for code, response in (op.get("responses") or {}).items():
            if code.startswith("2"):
                continue
            total += 1
            resolved = resolve(response, components) or {}
            schema = ((resolved.get("content") or {}).get("application/json") or {}).get("schema")
            if schema is None:
                fail(f"R5 {path} 的 {code} 响应没有声明 application/json schema")
            elif not requires_message(schema, components):
                fail(f"R5 {path} 的 {code} 响应 schema 没有 required [message]")
    return total


# ------------------------------------------------------------------ R6


def check_open_api_codes(spec: dict) -> int:
    components = spec["components"]
    total = 0
    for method, path, op in contract_operations(spec):
        schemes = {name for entry in (op.get("security") or []) for name in entry}
        if "ApiKeyAuth" not in schemes:
            continue
        total += 1
        responses = op.get("responses") or {}
        if "429" not in responses:
            fail(f"R6 {method} {path} 声明了 ApiKeyAuth 却没有声明 429")
        else:
            limited = resolve(responses["429"], components) or {}
            if "Retry-After" not in (limited.get("headers") or {}):
                fail(f"R6 {method} {path} 的 429 没有声明 Retry-After 头")
        if "requestBody" in op and "413" not in responses:
            fail(f"R6 {method} {path} 带 requestBody 却没有声明 413")
    return total


# ------------------------------------------------------------------ main


def main() -> int:
    spec = yaml.safe_load(SPEC.read_text(encoding="utf-8"))

    handlers = check_exception_handlers()
    filter_bodies = check_filter_bodies()
    check_status_exception_covered()
    check_fallback_error_attributes()
    error_responses = check_contract_error_bodies(spec)
    open_operations = check_open_api_codes(spec)

    # R7 自证计数（ADR 0165）：任何一侧扫到 0 条都不许报 OK。
    if handlers < 10:
        fail(f"R7 只扫到 {handlers} 个 @ExceptionHandler，疑似解析失效")
    if filter_bodies < 3:
        fail(f"R7 只扫到 {filter_bodies} 处过滤器错误体，疑似解析失效")
    if error_responses < 300:
        fail(f"R7 只扫到 {error_responses} 个非 2xx 响应，疑似解析失效")
    if open_operations < 31:
        fail(f"R7 只扫到 {open_operations} 个 ApiKeyAuth 操作，疑似解析失效")

    if FAILURES:
        for message in FAILURES:
            print(f"[FAIL] {message}")
        return 1
    print(
        f"[OK] 错误响应形状一致：{handlers} 个 @ExceptionHandler、{filter_bodies} 处过滤器错误体都带 message，"
        f"/error 兜底由自定义 ErrorAttributes 接管，{error_responses} 个非 2xx 响应都声明了 required [message]，"
        f"{open_operations} 个开放 API 操作都声明了 429（含 Retry-After）与 413（带 body 的）"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
