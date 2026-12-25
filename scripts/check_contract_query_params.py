#!/usr/bin/env python3
"""校验 GET 的 query 参数在「契约 / 后端 / 前端」三处写的是同一套名字。

背景（ADR 0159）：M104（ADR 0152）只守住了「写操作的请求体」，GET 的 query 参数一直是真空。
同一个过滤条件要写三遍，而三处都可以单方面改名而没人发现：

  1. `docs/openapi.yaml` 的 `parameters`（in: query）—— 对 SDK 与第三方的承诺；
  2. 后端方法上的 `@RequestParam`（名字、是否必填、有没有默认值）—— 真正被读取的那个；
  3. 前端 `src/api/console.ts` 里 `http.get(path, { params })` 的键 —— 真正被发出去的那个。

三种漂移都不会让任何构建失败：

  * 后端把 `size` 改成 `pageSize`，契约与前端仍是 `size`：前端每次请求都带 `size`，
    Spring 认不出来，静默回落默认值 20 —— 分页「看起来能用」，只是第 21 条永远出不来。
  * 前端把 `page` 写成 `pageNo`：同上，翻页永远停在第一页，页面不报错也不提示。
  * 契约写 `required: true` 而后端其实有 `defaultValue`：接入方被文档逼着必传一个
    根本不需要的参数；反过来契约写可选而后端必填，接入方漏传就是 400。

判定分三段：

  R1 契约 ↔ 后端：同一个「方法 + 路径」的 query 参数名集合必须相等，`required` 也必须相等
     （后端「没写 required = false 且没有 defaultValue」才算必填）。
  R2 后端 → 契约：后端每个 `@RequestParam` 必须在契约里出现，契约里每个 query 参数也必须
     真被后端读（契约承诺了一个没人读的参数，等于教接入方传垃圾）。
  R3 前端 ↔ 契约：`http.get` 发出的每个键必须在契约里；契约里 `required` 的 query 参数
     必须真被前端传（漏传就是每次 400）。

不比对类型（`type: string` / `integer` / `format: date`），类型错了通常会在第一次联调暴露，
而且前端 TS 类型与 `@RequestParam` 的 Java 类型之间没有可靠的一一映射（`LocalDate` ↔ `string`）。

只读脚本，不修改任何文件。CI 在 console job 里运行。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

import yaml

ROOT = Path(__file__).resolve().parent.parent
SPEC = ROOT / "docs/openapi.yaml"
JAVA_ROOT = ROOT / "yichen-pay-app/src/main/java"
CONSOLE = ROOT / "yichen-pay-console"
API = CONSOLE / "src/api/console.ts"
TYPES = CONSOLE / "src/api/types.ts"

# 解析退化的下限
MIN_OPS = 35
MIN_PARAMS = 90
MIN_FRONT_CALLS = 45

METHODS = ("get", "post", "put", "patch", "delete")


def norm_path(path: str) -> str:
    """把 `{orderNo}` / `{id}` / `${encodeURIComponent(id)}` 之类统一成 `{}`。

    路径变量的名字在三处可以不同（契约写 `{id}`、后端写 `{subscriptionId}`），
    对客户端没有任何影响：URL 里是同一个位置。比对前先抹平。
    """
    return re.sub(r"\{[^}]*\}", "{}", path)


# ------------------------------------------------------------------ 契约侧


def contract_query_params() -> dict[tuple[str, str], list[tuple[str, bool]]]:
    spec = yaml.safe_load(SPEC.read_text(encoding="utf-8"))
    out: dict[tuple[str, str], list[tuple[str, bool]]] = {}
    for path, item in spec["paths"].items():
        for method, op in item.items():
            if method not in METHODS or not isinstance(op, dict):
                continue
            params = [
                (p["name"], bool(p.get("required", False)))
                for p in (op.get("parameters") or [])
                if p.get("in") == "query"
            ]
            out[(method.upper(), norm_path(path))] = params
    return out


# ------------------------------------------------------------------ 后端侧

REQUEST_PARAM = re.compile(r"@RequestParam\b")
# @DateTimeFormat 之类的后续注解，可能带一层括号
TRAILING_ANNO = re.compile(r"\s*@\w+(?:\([^()]*\))?")
TYPE_AND_VAR = re.compile(r"\s*([\w.<>\[\]]+)\s+(\w+)")


def request_param_name(attrs: str, var: str) -> str:
    hit = re.search(r'(?:value|name)\s*=\s*"([^"]+)"', attrs)
    if hit:
        return hit.group(1)
    bare = re.search(r'(?:^|,)\s*"([^"]+)"', attrs)
    if bare:
        return bare.group(1)
    return var


def request_params(signature: str) -> list[tuple[str, bool]]:
    """取方法签名里的 `@RequestParam`：(名字, 是否必填)。"""
    out: list[tuple[str, bool]] = []
    for m in REQUEST_PARAM.finditer(signature):
        cursor = m.end()
        attrs = ""
        if signature[cursor : cursor + 1] == "(":
            depth, pos = 0, cursor
            while pos < len(signature):
                if signature[pos] == "(":
                    depth += 1
                elif signature[pos] == ")":
                    depth -= 1
                    if depth == 0:
                        break
                pos += 1
            attrs = signature[cursor + 1 : pos]
            cursor = pos + 1
        rest = signature[cursor:]
        while True:
            skip = TRAILING_ANNO.match(rest)
            if not skip:
                break
            rest = rest[skip.end() :]
        type_var = TYPE_AND_VAR.match(rest)
        if not type_var:
            continue
        var = type_var.group(2)
        # 默认值意味着「不传也有值」，与 required = false 等价
        has_default = "defaultValue" in attrs
        required = ("required = false" not in attrs) and not has_default
        out.append((request_param_name(attrs, var), required))
    return out


def backend_query_params() -> dict[tuple[str, str], list[tuple[str, bool]]]:
    out: dict[tuple[str, str], list[tuple[str, bool]]] = {}
    for java in JAVA_ROOT.rglob("*.java"):
        src = java.read_text(encoding="utf-8")
        prefix_hit = re.search(r'@RequestMapping\("([^"]*)"\)', src)
        prefix = prefix_hit.group(1) if prefix_hit else ""
        pattern = re.compile(r"@(Get|Post|Put|Delete|Patch)Mapping\s*(?:\(([^)]*)\))?(.*?)\{", re.S)
        for m in pattern.finditer(src):
            method = m.group(1).upper()
            args = m.group(2) or ""
            sub_hit = re.search(r'"([^"]*)"', args)
            sub = sub_hit.group(1) if sub_hit else ""
            params = request_params(m.group(3))
            if not params:
                continue
            out[(method, norm_path(prefix + sub or "/"))] = params
    return out


# ------------------------------------------------------------------ 前端侧


def interfaces() -> dict[str, list[str]]:
    out: dict[str, list[str]] = {}
    for path in (API, TYPES):
        src = path.read_text(encoding="utf-8")
        for m in re.finditer(r"export interface (\w+)(?:[^{]*)\{([^}]*)\}", src, re.S):
            out[m.group(1)] = re.findall(r"^\s*(\w+)\??\s*:", m.group(2), re.M)
    return out


def keys_of_object(text: str) -> set[str]:
    """`{ a: 1, b }` 或内联类型 `{ a: string; b?: string }` 的键集合。

    键后面必须紧跟 `?` / `:` / `,` / `}`，且不允许跨行：内联类型是多行写的，
    `limit?: number\n}` 里的 `number` 后面隔了一个换行才碰到 `}`，那不是键。
    """
    return set(re.findall(r"([A-Za-z_]\w*)[ \t]*(?=[?:,}])", text))


def params_object(text: str) -> str | None:
    """从 `params: X ? { ... } : undefined` 这类表达式里取出对象字面量。"""
    text = text.strip()
    if "?" in text:
        ternary = re.search(r"\?\s*(\{.*?\})\s*:", text, re.S)
        if ternary:
            return ternary.group(1)
    if text.startswith("{"):
        depth, pos = 0, 0
        while pos < len(text):
            if text[pos] == "{":
                depth += 1
            elif text[pos] == "}":
                depth -= 1
                if depth == 0:
                    return text[: pos + 1]
            pos += 1
    return None


def frontend_calls() -> list[tuple[str, str, set[str] | None]]:
    """(函数名, 规范化路径, 发出的键集合或 None 表示没带 params)。"""
    src = API.read_text(encoding="utf-8")
    known = interfaces()
    out: list[tuple[str, str, set[str] | None]] = []
    for m in re.finditer(r"export (?:async function|const) (\w+)", src):
        name = m.group(1)
        head = re.match(r"export async function \w+\s*(?:<[^>]*>)?\s*\(([^)]*)\)", src[m.start() :], re.S)
        signature = head.group(1) if head else ""
        tail = src[m.end() :]
        nxt = re.search(r"\nexport ", tail)
        body = tail[: nxt.start()] if nxt else tail
        call = re.search(r"http\.get\b[^(]*\(\s*(`[^`]*`|'[^']*')", body, re.S)
        if not call:
            continue
        raw = call.group(1).strip("`'\"")
        path = norm_path("/api/console" + re.sub(r"\$\{[^}]*\}", "{}", raw))
        after = body[call.end() : call.end() + 400]
        # 三种写法：对象字面量 `{...}`、标识符 `query`、三元 `flag ? {...} : {...}`
        pm = re.search(r"params:\s*(\{[^}]*\}|[\w.]+\s*\?\s*\{[^}]*\}|[\w.]+)", after, re.S)
        keys: set[str] | None = None
        if pm:
            arg = pm.group(1).strip()
            ternary_first = re.match(r"[\w.]+\s*\?\s*(\{[^}]*\})", arg, re.S)
            literal = ternary_first.group(1) if ternary_first else params_object(arg)
            if literal:
                keys = keys_of_object(literal)
            else:
                typed = re.search(rf"\b{arg}\s*:\s*(\w+)", signature)
                if typed and typed.group(1) in known:
                    keys = set(known[typed.group(1)])
                else:
                    inline = re.search(rf"\b{arg}\s*:\s*(\{{[^}}]*\}})", signature, re.S)
                    if inline:
                        keys = keys_of_object(inline.group(1))
                    else:
                        keys = {f"<无法回溯 {arg}>"}
        out.append((name, path, keys))
    return out


# ------------------------------------------------------------------ 主流程


def main() -> int:
    contract = contract_query_params()
    backend = backend_query_params()

    contract_ops = {k: v for k, v in contract.items() if v}
    if len(contract_ops) < MIN_OPS:
        raise SystemExit(f"[FAIL] 契约里只解析出 {len(contract_ops)} 个带 query 参数的操作（下限 {MIN_OPS}）")
    total_params = sum(len(v) for v in contract_ops.values())
    if total_params < MIN_PARAMS:
        raise SystemExit(f"[FAIL] 契约里只解析出 {total_params} 个 query 参数（下限 {MIN_PARAMS}）")

    problems: list[str] = []

    # R1 / R2：契约 ↔ 后端，双向
    for key in sorted(set(contract_ops) | set(backend)):
        method, path = key
        in_contract = contract_ops.get(key)
        in_backend = backend.get(key)
        if in_contract is None:
            problems.append(
                f"R2 后端 {method} {path} 读了 query 参数 {sorted(n for n, _ in in_backend)}，契约里没有这个操作"
            )
            continue
        if in_backend is None:
            problems.append(
                f"R2 契约 {method} {path} 声明了 query 参数 {sorted(n for n, _ in in_contract)}，后端没有对应方法读它"
            )
            continue
        cnames = {n for n, _ in in_contract}
        bnames = {n for n, _ in in_backend}
        for extra in sorted(bnames - cnames):
            problems.append(f"R1 后端 {method} {path} 读的 {extra} 在契约里没有（接入方不会知道要传它）")
        for lost in sorted(cnames - bnames):
            problems.append(f"R1 契约 {method} {path} 的 {lost} 后端不读（传了被 Spring 静默丢弃）")
        creq = {n for n, r in in_contract if r}
        breq = {n for n, r in in_backend if r}
        for name in sorted(creq ^ breq):
            side = "契约必填、后端可选" if name in creq else "契约可选、后端必填"
            problems.append(f"R1 {method} {path} 的 {name} required 不一致（{side}）")

    # R3：前端 ↔ 契约
    calls = frontend_calls()
    if len(calls) < MIN_FRONT_CALLS:
        raise SystemExit(f"[FAIL] 前端只解析出 {len(calls)} 个 GET 调用（下限 {MIN_FRONT_CALLS}）")
    for name, path, keys in calls:
        params = contract.get(("GET", path))
        if params is None:
            problems.append(f"R3 {name} 调 GET {path}，契约里没有这个操作")
            continue
        cnames = {n for n, _ in params}
        creq = {n for n, r in params if r}
        sent = keys or set()
        for key in sorted(k for k in sent if k not in cnames):
            hint = "（解析不出键集合）" if key.startswith("<") else "（Spring 会静默丢弃）"
            problems.append(f"R3 {name} 发 GET {path} 带了 {key}{hint}")
        for key in sorted(creq - sent):
            problems.append(f"R3 {name} 调 GET {path} 没带契约必填的 {key}（每次请求都会 400）")

    if problems:
        print(f"[FAIL] query 参数在契约、后端、前端三处对不上，共 {len(problems)} 处：")
        for p in problems:
            print(f"  - {p}")
        return 1

    print(
        f"[OK] query 参数三方一致：契约 {len(contract_ops)} 个操作 / {total_params} 个参数，"
        f"后端 {len(backend)} 个方法逐个对上名字与必填性；"
        f"前端 {len(calls)} 个 GET 调用发出的键全部落在契约里，契约必填的参数一个不漏"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
