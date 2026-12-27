#!/usr/bin/env python3
"""校验契约里声明的 query 数值区间在后端被「显式拒绝」，而不是静默钳制。

背景（ADR 0189）：ADR 0159 守住了「GET query 参数存不存在」，从没问过「取什么值算合法」。
契约里写了 `minimum` / `maximum` 的 query 参数一共 8 个，后端此前的处理分成三种，
没有一种是显式拒绝：

  * `ConsoleSupport.pageSize(size)` = `Math.min(Math.max(size, 1), 100)` —— 静默钳制，
    `?size=500` 拿到 200 + 100 条，调用方无从察觉少了数据；
  * 账本三处 `limit` = `Math.max(1, Math.min(limit, 1000))` —— 同上；
  * `drift-scan` 的 `limit` 直接透传 —— 一个值都不判；
  * `manual-reviews` 自己另写一份钳制，上限还是 200 而不是 100 —— 同一个控制台两套上限。

判定分三段：

  R1 契约 → 后端：契约里每个带 `minimum` / `maximum` 的 query 参数，后端对应方法体里必须
     出现显式区间校验（`requireRange("<参数名>", <形参>, <min>, <max>)`，或走 `ConsoleSupport`
     的 `page` / `pageSize` 这两个已收口的 helper）。
  R2 数值相等：后端校验的上下界实参必须与契约**字面相等**（`NO_UPPER_BOUND` 对应契约里
     没写 `maximum` 的形态）。
  R3 反向：方法体里若用 `Math.min` / `Math.max` 包住该形参，判「静默钳制」——这是本脚本
     存在的理由，钳制与拒绝在 HTTP 上都是 200 之外看不出区别的，必须显式禁止。

自证计数（ADR 0165）：契约侧命中的参数条目与后端侧解析到的 `int` 型 query 参数都必须 ≥ 8。
两侧任何一个扫到 0 条，不许报 OK——解析器不认识某种写法时会静默跳过，只看「有没有报错」
无法区分「全都对」与「一个都没看见」。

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
SUPPORT = JAVA_ROOT / "io" / "github" / "rock" / "yichen" / "pay" / "app" / "console" / "ConsoleSupport.java"

MAPPING = re.compile(r"@(Get|Post|Put|Patch|Delete)Mapping\b")
PREFIX = re.compile(r'@RequestMapping\("([^"]*)"\)')
# requireRange("<name>", <形参>, <min>, <max>)
REQ_RANGE = re.compile(
    r'requireRange\(\s*"([^"]+)"\s*,\s*(\w+)\s*,\s*([^,()]+?)\s*,\s*([^,()]+?)\s*\)'
)
HELPER_CALL = re.compile(r"ConsoleSupport\.(page|pageSize)\(\s*(\w+)\s*\)")
HELPER_DEF = re.compile(r"static int (page|pageSize)\(int (\w+)\)\s*\{")
NO_UPPER = "NO_UPPER"


# ------------------------------------------------------------------ Java 解析


def skip_string(src: str, i: int) -> int:
    """i 指向开引号，返回闭引号之后的位置（处理反斜杠转义）。"""
    i += 1
    n = len(src)
    while i < n:
        if src[i] == "\\":
            i += 2
            continue
        if src[i] == '"':
            return i + 1
        i += 1
    return n


def brace_block(src: str, i: int) -> tuple[str, int]:
    """i 指向 '{'，返回 (块文本, 结束位置)。跳过字符串字面量内的花括号。"""
    depth = 0
    n = len(src)
    start = i
    while i < n:
        c = src[i]
        if c == '"':
            i = skip_string(src, i)
            continue
        if c == "{":
            depth += 1
        elif c == "}":
            depth -= 1
            if depth == 0:
                return src[start : i + 1], i + 1
        i += 1
    return src[start:], n


def method_body(src: str, pos: int) -> tuple[str | None, int]:
    """从 pos 起找圆括号深度 0 的第一个 '{'（方法体），返回 (体文本, 体起始)。"""
    depth = 0
    n = len(src)
    i = pos
    # pos 停在注解的右引号之后，紧跟的是注解自身的闭合括号，先跳过
    while i < n and src[i] in " \t\r\n":
        i += 1
    if i < n and src[i] == ")":
        i += 1
    while i < n:
        c = src[i]
        if c == '"':
            i = skip_string(src, i)
            continue
        if c == "(":
            depth += 1
        elif c == ")":
            depth -= 1
        elif c == ";":
            return None, -1
        elif c == "{" and depth == 0:
            block, _ = brace_block(src, i)
            return block, i
        i += 1
    return None, -1


def matching_paren(src: str, i: int) -> int:
    """i 指向 '('，返回与之配对的 ')' 位置（跳过字符串字面量）。"""
    depth = 0
    n = len(src)
    while i < n:
        c = src[i]
        if c == '"':
            i = skip_string(src, i)
            continue
        if c == "(":
            depth += 1
        elif c == ")":
            depth -= 1
            if depth == 0:
                return i
        i += 1
    return n - 1


def flat(text: str) -> str:
    return re.sub(r"\s+", " ", text)


def int_query_params(signature: str) -> dict[str, str]:
    """方法签名里 `@RequestParam(...) int <name>` 的 {参数名: 形参名}。"""

    # 取最外层括号内容
    start = signature.find("(")
    if start < 0:
        return {}
    depth = 0
    end = -1
    for idx in range(start, len(signature)):
        if signature[idx] == "(":
            depth += 1
        elif signature[idx] == ")":
            depth -= 1
            if depth == 0:
                end = idx
                break
    if end < 0:
        return {}
    params = signature[start + 1 : end]
    out: dict[str, str] = {}
    depth = 0
    chunk: list[str] = []
    parts: list[str] = []
    for c in params:
        if c == "(":
            depth += 1
        elif c == ")":
            depth -= 1
        if c == "," and depth == 0:
            parts.append("".join(chunk))
            chunk = []
        else:
            chunk.append(c)
    parts.append("".join(chunk))
    for raw in parts:
        if "@RequestParam" not in raw:
            continue
        named = re.search(r'@RequestParam\([^)]*?\bname\s*=\s*"([^"]+)"', raw)
        stripped = re.sub(r"@RequestParam\([^)]*\)", " ", raw, flags=re.S).strip()
        type_var = re.search(r"\bint\s+(\w+)\s*$", stripped)
        if not type_var:
            continue
        name = named.group(1) if named else type_var.group(1)
        out[name] = type_var.group(1)
    return out


def backend_methods() -> dict[tuple[str, str], dict]:
    """(方法, 路径模板) -> {params: {query 参数名: 形参名}, body: 方法体扁平文本, file}。"""
    out: dict[tuple[str, str], dict] = {}
    for java in JAVA_ROOT.rglob("*.java"):
        src = java.read_text(encoding="utf-8")
        prefix_hit = PREFIX.search(src)
        prefix = prefix_hit.group(1) if prefix_hit else ""
        for m in MAPPING.finditer(src):
            # 映射注解可带参数（`@GetMapping("/x")`）也可不带（`@GetMapping` 直接用类级前缀）
            j = m.end()
            while j < len(src) and src[j] in " \t\r\n":
                j += 1
            sub = ""
            tail = m.end()
            if j < len(src) and src[j] == "(":
                close = matching_paren(src, j)
                lit = re.search(r'"([^"]*)"', src[j + 1 : close])
                sub = lit.group(1) if lit else ""
                tail = close + 1
            body, _ = method_body(src, tail)
            if body is None:
                continue
            signature = src[tail : tail + 3000]
            key = (m.group(1).upper(), prefix + sub)
            out[key] = {
                "params": int_query_params(signature),
                "body": flat(body),
                "file": java.name,
            }
    return out


def helper_ranges() -> dict[str, dict]:
    """ConsoleSupport 里 page / pageSize 的形态：{helper: {param, min, max, clamped}}。

    helper 自己退化成 `Math.min(Math.max(...))` 时也要认出来——否则调用点会被判成
    「未做边界校验」，方向虽红但文案指错了地方（M141 反向验证 R1 抓到）。
    """
    src = SUPPORT.read_text(encoding="utf-8")
    out: dict[str, dict] = {}
    for m in HELPER_DEF.finditer(src):
        helper, var = m.group(1), m.group(2)
        block, _ = brace_block(src, m.end() - 1)
        flat_block = flat(block)
        hit = REQ_RANGE.search(flat_block)
        if hit:
            out[helper] = {
                "param": hit.group(1),
                "min": parse_bound(hit.group(3)),
                "max": parse_bound(hit.group(4)),
                "clamped": False,
            }
        elif re.search(r"Math\.(?:min|max)\(", flat_block):
            out[helper] = {"param": var, "min": None, "max": None, "clamped": True}
    return out


def parse_bound(token: str):
    token = token.strip()
    if NO_UPPER in token:
        return NO_UPPER
    try:
        return int(token)
    except ValueError:
        return None


# ------------------------------------------------------------------ 契约侧


def contract_ranges() -> list[tuple[str, str, str, object, object]]:
    """(方法, 路径, 参数名, min, max)，只取 in: query 且声明了 minimum / maximum 的。"""
    spec = yaml.safe_load(SPEC.read_text(encoding="utf-8"))
    components = spec.get("components") or {}
    shared = components.get("parameters") or {}
    schemas = components.get("schemas") or {}
    out = []
    for path, item in spec["paths"].items():
        for method, op in item.items():
            if method not in ("get", "post", "put", "patch", "delete") or not isinstance(op, dict):
                continue
            for param in op.get("parameters") or []:
                resolved = param
                if isinstance(param, dict) and "$ref" in param:
                    resolved = shared.get(param["$ref"].split("/")[-1]) or {}
                if resolved.get("in") != "query":
                    continue
                schema = resolved.get("schema") or {}
                if "$ref" in schema:
                    schema = schemas.get(schema["$ref"].split("/")[-1]) or {}
                if "minimum" not in schema and "maximum" not in schema:
                    continue
                out.append(
                    (
                        method.upper(),
                        path,
                        resolved.get("name"),
                        schema.get("minimum", NO_UPPER),
                        schema.get("maximum", NO_UPPER),
                    )
                )
    return out


# ------------------------------------------------------------------ 判定


def judge(body_flat: str, var: str, pname: str, helpers) -> tuple[str, object, object]:
    """返回 (结论, min, max)：结论 ∈ ok / clamp / none / mismatch-ready。"""
    direct = None
    for m in REQ_RANGE.finditer(body_flat):
        if m.group(1) == pname and m.group(2) == var:
            direct = (parse_bound(m.group(3)), parse_bound(m.group(4)))
            break
    if direct is None:
        for m in HELPER_CALL.finditer(body_flat):
            helper, arg = m.group(1), m.group(2)
            if arg != var or helper not in helpers:
                continue
            info = helpers[helper]
            if info["param"] != pname:
                continue
            if info["clamped"]:
                return "clamp", None, None
            direct = (info["min"], info["max"])
            break
    clamped = re.search(
        r"Math\.(?:min|max)\([^;]{0,120}?\b" + re.escape(var) + r"\b", body_flat
    )
    if direct is not None and clamped:
        return "both", direct[0], direct[1]
    if direct is not None:
        return "ok", direct[0], direct[1]
    if clamped:
        return "clamp", None, None
    return "none", None, None


def main() -> int:
    contract = contract_ranges()
    helpers = helper_ranges()
    if len(contract) < 8:
        print(
            f"[FAIL] 契约侧只解析到 {len(contract)} 个带数值区间的 query 参数，少于 8 个——"
            "解析器漏了写法，不许报 OK（ADR 0165）"
        )
        return 1

    methods = backend_methods()
    if sum(len(v["params"]) for v in methods.values()) < 8:
        print(
            f"[FAIL] 后端只解析到 {sum(len(v['params']) for v in methods.values())} 个 int 型 "
            "query 参数，少于 8 个——解析器漏了写法，不许报 OK（ADR 0165）"
        )
        return 1

    problems: list[str] = []
    checked = 0
    for method, path, pname, cmin, cmax in contract:
        info = methods.get((method, path))
        matched = None
        if info is not None and pname in info["params"]:
            matched = (info["body"], info["params"][pname], info["file"])
        if matched is None:
            problems.append(
                f"R1 {method} {path} 的 query 参数 {pname} 在契约里声明了区间，"
                "后端找不到读它的 int 型 @RequestParam"
            )
            continue
        body, var, filename = matched
        verdict, bmin, bmax = judge(body, var, pname, helpers)
        where = f"{method} {path}?{pname}（{filename}）"
        if verdict == "clamp":
            problems.append(
                f"R3 {where} 用 Math.min / Math.max 钳制 {var}，越界被静默截断而不是 400"
            )
            continue
        if verdict == "none":
            problems.append(f"R1 {where} 没有显式区间校验，越界值直接透传")
            continue
        if verdict == "both":
            problems.append(
                f"R3 {where} 同时存在 Math.min/max 钳制与 requireRange，钳制会先改掉值，去掉钳制"
            )
            continue
        checked += 1
        if bmin != cmin:
            problems.append(f"R2 {where} 下界：契约 {cmin}，后端 {bmin}")
        if bmax != cmax:
            problems.append(f"R2 {where} 上界：契约 {cmax}，后端 {bmax}")

    if problems:
        print(f"[FAIL] query 数值区间在契约与后端对不上，共 {len(problems)} 处：")
        for p in problems:
            print(f"  - {p}")
        return 1

    upper = sum(1 for c in contract if c[4] != NO_UPPER)
    print(
        f"[OK] {len(contract)} 个带数值区间的 query 参数全部显式拒绝：{checked} 组逐值对齐"
        f"（{len(contract) - upper} 组只有下界，{upper} 组上下界俱全），"
        f"契约 {len(contract)} 个 / 后端 {sum(len(v['params']) for v in methods.values())} 个 "
        f"int 型 query 参数均 ≥ 8；无一处在用 Math.min / Math.max 静默钳制"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
