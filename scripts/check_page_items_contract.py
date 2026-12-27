#!/usr/bin/env python3
"""分页容器的元素类型三方守卫：契约 Page → 端点 200 → 前端 PageResult<X>（ADR 0188）。

ADR 0186 把 `PageResult<T>` ↔ 12 个 `XxxPage` 配了对，但比的是容器：`items / total / page / size`
四个字段是否相等。它从没问过**容器里装的是什么**。

两处手抄，中间无守卫：

- 契约 `components.schemas.PaymentPage.items.items.$ref` → 元素 schema 名；
- 前端 `console.ts` 每个 `http.get<PageResult<X>>('/path')` 的 `X`。

静默失效双向：契约改元素而前端不改（`OpenApiContractTest` 只校验 `$ref` 可解析，不校验语义，
前端单测 mock 掉 `http`），或前端省略 `http.get` 泛型（axios 返回 `any`，`PageResult` 蒸发，
`items` 变 `any[]`，`tsc` 不报错）。

校验链条四段：契约元素 → 契约 GET 200 用哪个 Page → 前端调用点声明装什么 → 前端路径拼 baseURL
命中哪个端点。四段接通后要求「前端装的东西」与「端点 200 的 Page 元素」配对，别名走显式登记表。

退出码：0 全部配对；1 有断链，或某个解析段落扫到 0 条。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
API_DIR = ROOT / "yichen-pay-console/src/api"
HTTP_TS = API_DIR / "http.ts"
CONSOLE_TS = API_DIR / "console.ts"
SPEC = ROOT / "docs/openapi.yaml"

# 契约元素 schema → 前端类型名。登记而非推断（ADR 0186）：后缀相近的两个结构可能完全无关。
ALIASES: dict[str, str] = {
    "ChannelStatementRow": "ChannelStatement",
    "PlanDetail": "Plan",
    "Refund": "ConsoleRefund",
    "BatchSummary": "ReconBatch",
}

MIN_PAGES = 12
MIN_CALLS = 12

BASE_URL = re.compile(r"baseURL:\s*['\"]([^'\"]+)['\"]")
SCHEMA_HEAD = re.compile(r"^    ([A-Za-z][A-Za-z0-9_]*):\s*$")
PATH_KEY = re.compile(r"^  (/api/[^\s:]+):\s*$")
METHOD_KEY = re.compile(r"^    (get|post|put|patch|delete):\s*$")
STATUS_KEY = re.compile(r"^        '(\d{3})':\s*$")
REF = re.compile(r"\$ref:\s*'#/components/schemas/([A-Za-z][A-Za-z0-9_]*)'")
TEMPLATE = re.compile(r"\$\{[^}]*\}")
# 前端调用点：http.get<PageResult<X>>('/path'
PAGE_CALL = re.compile(
    r"http\.get<PageResult<([A-Za-z][A-Za-z0-9_]*)>>\(\s*([`'\"])(.*?)\2", re.DOTALL)
# 函数签名返回 Promise<PageResult<X>>
PAGE_RETURN = re.compile(r"Promise<PageResult<([A-Za-z][A-Za-z0-9_]*)>>")
# 函数体内的 http.get（不要求泛型），用来抓「泛型丢失」
ANY_GET = re.compile(r"http\.get\s*[<(]")
FUNC_SPLIT = re.compile(r"^export\s", re.MULTILINE)


def normalize(path: str) -> str:
    path = TEMPLATE.sub("{}", path)
    path = re.sub(r"\{[^}]*\}", "{}", path)
    path = re.sub(r"/+", "/", path)
    if len(path) > 1 and path.endswith("/"):
        path = path[:-1]
    return path


def base_url() -> str:
    match = BASE_URL.search(HTTP_TS.read_text(encoding="utf-8"))
    if not match:
        sys.exit(f"[FAIL] {HTTP_TS.relative_to(ROOT)} 里找不到 baseURL")
    return match.group(1).rstrip("/")


def parse_spec() -> tuple[dict[str, str], dict[str, str], list[str], int]:
    """返回 (Page 元素表, 端点 Page 表, 问题列表, Page 数量)。

    Page 元素表：Page schema 名 → 元素 schema 名。
    端点 Page 表：归一化后的 GET 路径 → 该端点 200 用的 Page schema 名。
    """
    lines = SPEC.read_text(encoding="utf-8").split("\n")
    problems: list[str] = []

    # ---- 第一段：components.schemas 下以 Page 结尾的 schema，抽 items 元素 ----
    elements: dict[str, str] = {}
    in_schemas = False
    schemas_indent_seen = False
    current: str | None = None
    block: list[str] = []
    page_blocks: dict[str, list[str]] = {}
    for raw in lines:
        if raw.rstrip() == "  schemas:":
            in_schemas = True
            schemas_indent_seen = True
            continue
        if in_schemas:
            if raw and not raw.startswith("    "):
                in_schemas = False
                if current:
                    page_blocks[current] = block
                current, block = None, []
                continue
            head = SCHEMA_HEAD.match(raw)
            if head:
                if current:
                    page_blocks[current] = block
                current = head.group(1)
                block = []
                continue
            if current is not None:
                block.append(raw)
    if current:
        page_blocks[current] = block

    if not schemas_indent_seen:
        problems.append(f"契约里找不到 components.schemas 段（{SPEC.relative_to(ROOT)} 结构变了）")

    page_names = [name for name in page_blocks if name.endswith("Page")]
    for name in page_names:
        body = "\n".join(page_blocks[name])
        refs = REF.findall(body)
        if "items" not in body:
            problems.append(f"契约 `{name}` 里找不到 items，分页结构不完整")
            continue
        if not refs:
            problems.append(f"契约 `{name}` 的 items 里抽不到元素 $ref（block / flow 两种写法都没命中）")
            continue
        if len(refs) > 1:
            problems.append(
                f"契约 `{name}` 里有 {len(refs)} 处 $ref（{', '.join(refs)}），"
                f"Page 只该有一个元素类型，需显式裁决（ADR 0188 决策五）")
            continue
        elements[name] = refs[0]

    # 元素 schema 必须真实存在：`$ref` 写了个不存在的名字，OpenAPI 校验与前端都发现不了语义问题
    known = set(page_blocks)
    for page_name, element in sorted(elements.items()):
        if element not in known:
            problems.append(
                f"契约 `{page_name}` 的元素 `{element}` 在 components.schemas 里不存在（ADR 0188 决策五）")

    # ---- 第二段：paths 里每个 GET 的 200 响应指向哪个 Page ----
    endpoints: dict[str, str] = {}
    path: str | None = None
    method: str | None = None
    in_200 = False
    for raw in lines:
        path_match = PATH_KEY.match(raw)
        if path_match:
            path = normalize(path_match.group(1))
            method, in_200 = None, False
            continue
        method_match = METHOD_KEY.match(raw)
        if method_match and path:
            method, in_200 = method_match.group(1).upper(), False
            continue
        status_match = STATUS_KEY.match(raw)
        if status_match:
            in_200 = status_match.group(1) == "200" and method == "GET" and path is not None
            continue
        if in_200:
            ref = REF.search(raw)
            if ref:
                name = ref.group(1)
                if name in elements:
                    endpoints[path] = name
                elif name.endswith("Page"):
                    # 名字看着像分页、却抽不到元素类型：真问题
                    problems.append(
                        f"契约 `GET {path}` 的 200 响应用 `{name}`，但它不是可解析的分页结构")
                in_200 = False

    return elements, endpoints, problems, len(page_names)


def parse_calls() -> tuple[list[tuple[str, str, int]], list[str]]:
    """返回 ([(前端类型, 归一化路径, 行号)], 问题列表)。"""
    text = CONSOLE_TS.read_text(encoding="utf-8")
    base = base_url()
    problems: list[str] = []
    calls: list[tuple[str, str, int]] = []
    for match in PAGE_CALL.finditer(text):
        ts_type, raw_path = match.group(1), match.group(3)
        lineno = text.count("\n", 0, match.start()) + 1
        calls.append((ts_type, normalize(base + raw_path), lineno))

    # 泛型丢失：函数签名返回 Promise<PageResult<X>>，函数体内却有无泛型的 http.get
    for chunk in FUNC_SPLIT.split(text):
        ret = PAGE_RETURN.search(chunk)
        if not ret:
            continue
        name_match = re.match(r"[^\n]*?(?:function\s+)?([A-Za-z][A-Za-z0-9_]*)", chunk)
        name = name_match.group(1) if name_match else "?"
        if PAGE_CALL.search(chunk):
            continue
        if ANY_GET.search(chunk):
            problems.append(
                f"前端 `{name}` 返回 PageResult<{ret.group(1)}>，但函数体内的 http.get 没有"
                f"写成 http.get<PageResult<{ret.group(1)}>>——省略泛型会让 axios 返回 any，"
                f"整条类型链在运行时蒸发（ADR 0188 决策三）")
    return calls, problems


def main() -> int:
    elements, endpoints, problems, page_count = parse_spec()
    calls, call_problems = parse_calls()
    problems.extend(call_problems)

    if page_count < MIN_PAGES:
        problems.append(
            f"契约里只解析出 {page_count} 个 `*Page` schema，少于下限 {MIN_PAGES}——"
            f"解析器可能没看见（ADR 0165）")
    if len(calls) < MIN_CALLS:
        problems.append(
            f"前端只解析出 {len(calls)} 处 http.get<PageResult<…>>，少于下限 {MIN_CALLS}——"
            f"解析器可能没看见（ADR 0165）")

    # 别名表自证：每条登记都必须真实用上
    element_names = set(elements.values())
    ts_names = {ts_type for ts_type, _, _ in calls}
    for element, ts_type in ALIASES.items():
        if element not in element_names:
            problems.append(
                f"别名表登记的契约侧 `{element}` 在没有任何 Page 的元素位置上出现（僵尸别名）")
        if ts_type not in ts_names:
            problems.append(
                f"别名表登记的前端侧 `{ts_type}` 没有被任何 http.get<PageResult<…>> 用到（僵尸别名）")

    paired: list[tuple[str, str, str]] = []
    for ts_type, path, lineno in calls:
        page = endpoints.get(path)
        if not page:
            problems.append(
                f"前端第 {lineno} 行 `{path}` 装 {ts_type}，但契约里没有对应的 GET 200 分页响应")
            continue
        element = elements[page]
        expected = ALIASES.get(element, element)
        if expected != ts_type:
            alias_note = f"，按别名表对应前端 {expected}" if expected != element else ""
            problems.append(
                f"前端第 {lineno} 行 `{path}` 装的是 {ts_type}，"
                f"契约 `{page}` 的元素是 {element}{alias_note}")
            continue
        paired.append((path, page, element))

    if problems:
        print("[FAIL] 分页容器的元素类型三方不一致：")
        for item in problems:
            print(f"  - {item}")
        return 1

    print(
        f"[OK] {page_count} 个分页结构、{len(calls)} 处前端调用点全部配对："
        f"契约 {len(elements)} 个 Page 的 items 元素 → 端点 200 → 前端 PageResult 泛型，"
        f"其中 {len(ALIASES)} 组走显式别名（{', '.join(f'{k}→{v}' for k, v in ALIASES.items())}）；"
        f"{len(paired)} 条链路全部命中")
    return 0


if __name__ == "__main__":
    sys.exit(main())
