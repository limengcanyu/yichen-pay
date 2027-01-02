#!/usr/bin/env python3
"""控制台写操作前端可提交的请求体字段类型与必填性必须被契约接受（ADR 0259）。

M152 / ADR 0152 的 `check_console_request_fields.py` 守住了三层**字段名集合**与数组形态：
前端发出的键 == 契约 requestBody schema properties == 后端 `@RequestBody` record 组件名；
M206 / ADR 0254 守后端 record 字段标量类型与基本类型 required；M211 前的 M208 / M209 / M210
只覆盖响应类型（`types.ts` 响应 interface 与 `console.ts` 响应泛型）。但**前端提交时每个
请求体字段到底允许什么类型、哪些字段必须给**仍是无人核对的第三处手抄：

- 契约请求体字段是 `integer`，前端输入类型写成 `string`：TS 编译、mock 单测（只断言自己构造的
  payload）、lint、build、`OpenApiContractTest` 与 M152 / M206 全绿，真机 `JSON.stringify` 发出
  字符串，后端反序列化 400 或按 0 处理；
- 契约字段是 `string enum: [...]`，前端写成 `conclusion: string`（或联合里多一个值）：页面下拉
  以后新增选项 / 拼错一个值，TS 不报错，提交后后端 400；
- 契约要求必填，前端输入类型写成可选 `field?: T`（或函数可选形参）：调用方漏传后请求体缺字段，
  后端校验失败只有运行时才知道；
- 契约字段不可为 null，前端写成 `field: T | null` 或函数形参 `T | null`：页面「清空」发 `null`，
  后端把 null 当缺省或直接 400；
- 契约数组 `items` 是 `string`，前端写成 `number[]` 或单对象：M152 只看数组形态不看元素类型。

校验链条（方向是**前端可提交的类型集合 ⊆ 契约接受**，不是结构盲比）：

  R1 写操作与字段解析：重新解析 `console.ts` 每个导出异步函数里的 `http.post/put/patch/delete`
     调用，取第二个实参（`null` / `undefined` / 缺省 = 无体，跳过；`triggerReconciliation` 的
     `http.post(..., null, config)` 因此不在范围内）；对象字面量逐键回溯到所属函数形参类型或
     字面量；标识符形参解析到内联对象类型（`payload: { code: string; name: string }`）或
     `types.ts` 的命名 interface；`X[]` 取元素类型并标记数组；解析不了（展开运算符、模板表达式、
     未知语法）exit 2，不静默跳过；
  R2 契约 requestBody 解析：每个写操作按「方法 + 归一化路径」定位到唯一契约操作，取
     `requestBody.content.application/json.schema`（`$ref` 或 `type: array` + `items.$ref`），
     读出 properties / required / nullable / enum，复用 `check_console_type_shapes` 的
     `contract_shape`（字段类型）与 `ts_shape`（TS 字段类型，含命名类型别名展开）；操作 /
     query / 形态对不上报红；
  R3 字段级核对（逐端点的每个公共字段）：
     - 前端缺契约必填字段之外，契约 `required` 的字段在前端必须是必填（`?` 省略视为漏传）；
       契约可选而前端必填是更严格，不报红（前端总是发出来是合法子集）；
     - 前端类型允许 `null` 而契约 `nullable` 不为 true → 报红（前端可能发出契约不收的 null）；
       契约可空而前端不写成 null 是更严格，不报红；
     - 标量族必须同族（string ↔ string、number ↔ integer/number、boolean ↔ boolean）；
     - 契约字段带 `enum`：前端字面量联合必须是 enum 的**子集**（多一个非法值报红），前端写更宽
       的 `string` 也报红（TS 无法拦住任意字符串）；契约普通 string 时前端写更窄字面量合法；
     - 数组递归核对元素类型（元素同规则，含 items enum / 标量族 / 元素可空性）；前端必填 / 元素
       类型不一致逐条列出；前端多出契约没有的字段直接报红（与 M152 双保险）；
  R4 自证下限（ADR 0165）：写操作带体调用 ≥ 24（25）、字段 ≥ 55（64）、标量字段 ≥ 40、数组字段
     ≥ 1（2）、契约 enum 检查 ≥ 4（5）、types.ts interface ≥ 120（125）、类型别名 ≥ 2；低于下限 /
     TS / YAML / console.ts 解析失败 / 请求体形态解析不了 exit 2，字段类型或必填 / 可空不一致
     exit 1。

只读脚本，不修改任何文件。第 87 个脚本 `check_console_request_types.py`，CI 的 console job 里运行。
退出码：0 = 一致，1 = 有不一致，2 = 解析器退化 / 无法解析的写法。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

import yaml

ROOT = Path(__file__).resolve().parent.parent
SPEC = ROOT / "docs" / "openapi.yaml"
TYPES = ROOT / "yichen-pay-console/src/api/types.ts"
CONSOLE = ROOT / "yichen-pay-console/src/api/console.ts"
HTTP_TS = ROOT / "yichen-pay-console/src/api/http.ts"

sys.path.insert(0, str(ROOT / "scripts"))
import check_console_type_shapes as shapes  # noqa: E402  ADR 0259 复用 TS / 契约形状解析

METHODS = ("get", "post", "put", "patch", "delete")
WRITE_METHODS = ("post", "put", "patch", "delete")
FUNC = re.compile(r"^export async function\s+(\w+)\s*\(", re.M)
CALL = re.compile(r"http\.(post|put|patch|delete)\b[^(]*?\(", re.S)
BASE_URL = re.compile(r"baseURL:\s*['\"]([^'\"]+)['\"]")
TEMPLATE = re.compile(r"\$\{[^}]*\}")
IFACE = re.compile(r"^export interface (\w+)", re.M)
TS_FIELD = re.compile(r"^  ([A-Za-z_][A-Za-z0-9_]*)(\??):\s*(.+)$")
IDENT = re.compile(r"^[A-Za-z_][A-Za-z0-9_]*$")
REF_PREFIX = "#/components/schemas/"

MIN_WRITE_BODIES = 24
MIN_FIELDS = 55
MIN_SCALAR_FIELDS = 40
MIN_ARRAY_FIELDS = 1
MIN_ENUM_CHECKS = 4
MIN_INTERFACES = 120
MIN_TYPE_ALIASES = 2


def normalize(path: str) -> str:
    value = TEMPLATE.sub("{}", path)
    value = re.sub(r"\{[^}]*\}", "{}", value)
    value = re.sub(r"/+", "/", value)
    if len(value) > 1 and value.endswith("/"):
        value = value[:-1]
    return value


def split_top(text: str) -> list[str]:
    """按顶层逗号 / 分号 / 换行切分，忽略字符串与嵌套括号内的分隔符。"""
    parts: list[str] = []
    depth = 0
    cur = ""
    quote: str | None = None
    escaped = False
    for ch in text:
        if quote:
            cur += ch
            if escaped:
                escaped = False
            elif ch == "\\":
                escaped = True
            elif ch == quote:
                quote = None
            continue
        if ch in "'\"`":
            quote = ch
            cur += ch
            continue
        if ch in "([{<":
            depth += 1
        elif ch in ")]}>":
            depth -= 1
        if ch in ",;\n" and depth == 0:
            if cur.strip():
                parts.append(cur.strip())
            cur = ""
        else:
            cur += ch
    if cur.strip():
        parts.append(cur.strip())
    return parts


def find_close(text: str, open_index: int, opener: str, closer: str) -> int:
    depth = 0
    quote: str | None = None
    escaped = False
    i = open_index
    while i < len(text):
        ch = text[i]
        if quote:
            if escaped:
                escaped = False
            elif ch == "\\":
                escaped = True
            elif ch == quote:
                quote = None
        else:
            if ch in "'\"`":
                quote = ch
            elif ch == opener:
                depth += 1
            elif ch == closer:
                depth -= 1
                if depth == 0:
                    return i
        i += 1
    raise ValueError(f"括号未闭合（位置 {open_index}）")


def parse_interfaces(lines: list[str]) -> dict[str, dict[str, tuple[bool, str]]]:
    """interface 名 -> {字段名: (是否可选, TS 类型原文)}。"""
    table: dict[str, dict[str, tuple[bool, str]]] = {}
    current: str | None = None
    for line in lines:
        match = IFACE.match(line)
        if match:
            current = match.group(1)
            table.setdefault(current, {})
            continue
        if current and line.startswith("}"):
            current = None
            continue
        if not current:
            continue
        field = TS_FIELD.match(line)
        if not field:
            continue
        raw = field.group(3).split("/**")[0].strip().rstrip(";").strip()
        table[current][field.group(1)] = (field.group(2) == "?", raw)
    return table


def parse_obj_type(text: str) -> dict[str, tuple[bool, str]] | None:
    """内联对象类型 `{ code: string; name?: string }` → {字段: (是否可选, 类型原文)}。"""
    text = text.strip()
    if not (text.startswith("{") and text.endswith("}")):
        return None
    fields: dict[str, tuple[bool, str]] = {}
    for part in split_top(text[1:-1]):
        match = re.match(r"^(\w+)(\??)\s*:\s*(.+)$", part, re.S)
        if not match:
            return None
        fields[match.group(1)] = (match.group(2) == "?", match.group(3).strip())
    return fields


def parse_params(pos: int, text: str) -> dict[str, tuple[bool, str | None]]:
    match = FUNC.match(text, pos)
    assert match is not None
    open_index = match.end() - 1
    close_index = find_close(text, open_index, "(", ")")
    params: dict[str, tuple[bool, str | None]] = {}
    for part in split_top(text[open_index + 1 : close_index]):
        typed = re.match(r"^(\w+)(\??)\s*:\s*(.+)$", part, re.S)
        if typed:
            params[typed.group(1)] = (typed.group(2) == "?", typed.group(3).strip())
            continue
        defaulted = re.match(r"^(\w+)\s*=\s*(.+)$", part, re.S)
        if defaulted:
            params[defaulted.group(1)] = (True, None)
    return params


def resolve_shape(
    type_text: str,
    interfaces: dict[str, dict[str, tuple[bool, str]]],
) -> tuple[dict[str, tuple[bool, str]] | None, bool]:
    """类型文本 → (对象字段表, 是否数组)。支持内联对象、命名 interface、`T[]`。"""
    text = type_text.strip()
    is_array = text.endswith("[]")
    if is_array:
        text = text[:-2].strip()
    literal = parse_obj_type(text)
    if literal is not None:
        return literal, is_array
    if IDENT.match(text) and text in interfaces:
        return interfaces[text], is_array
    return None, is_array


def literal_fields(
    text: str,
    params: dict[str, tuple[bool, str | None]],
) -> dict[str, tuple[bool, str]] | None:
    """调用点的对象字面量 `{ username, password }` → 字段类型（回溯到函数形参 / 字面量）。"""
    text = text.strip()
    if not (text.startswith("{") and text.endswith("}")):
        return None
    fields: dict[str, tuple[bool, str]] = {}
    for part in split_top(text[1:-1]):
        if part.startswith("..."):
            return None
        explicit = re.match(r"^(\w+)(\??)\s*:\s*(.+)$", part, re.S)
        if explicit:
            key = explicit.group(1)
            prop_optional = explicit.group(2) == "?"
            expr = explicit.group(3).strip()
        else:
            shorthand = re.match(r"^(\w+)$", part)
            if not shorthand:
                return None
            key = shorthand.group(1)
            prop_optional = False
            expr = key
        if IDENT.match(expr):
            if expr not in params:
                return None
            param_optional, param_type = params[expr]
            if param_type is None:
                return None
            fields[key] = (prop_optional or param_optional, param_type)
            continue
        if re.fullmatch(r"'(?:[^'\\]|\\.)*'", expr):
            fields[key] = (prop_optional, expr)
            continue
        if expr in ("true", "false"):
            fields[key] = (prop_optional, "boolean")
            continue
        if re.fullmatch(r"-?\d+(?:\.\d+)?", expr):
            fields[key] = (prop_optional, "number")
            continue
        return None
    return fields


def contract_request_schema(operation: dict[str, object]) -> tuple[str, bool] | str:
    """返回 (元素 schema 名, 是否数组) 或错误说明。"""
    request_body = operation.get("requestBody")
    if not isinstance(request_body, dict):
        return "契约操作缺少 requestBody"
    content = request_body.get("content")
    if not isinstance(content, dict) or sorted(content) != ["application/json"]:
        return f"requestBody 不是单一 application/json：{sorted(content) if isinstance(content, dict) else content!r}"
    media = content["application/json"]
    schema = media.get("schema") if isinstance(media, dict) else None
    if not isinstance(schema, dict):
        return "requestBody 缺少 schema"
    if "$ref" in schema:
        ref = schema["$ref"]
        if not isinstance(ref, str) or not ref.startswith(REF_PREFIX):
            return f"requestBody $ref 形态不支持：{ref!r}"
        return ref[len(REF_PREFIX) :], False
    if schema.get("type") == "array":
        items = schema.get("items")
        if not isinstance(items, dict) or not isinstance(items.get("$ref"), str):
            return "requestBody 数组缺少 items.$ref"
        ref = items["$ref"]
        if not ref.startswith(REF_PREFIX):
            return f"requestBody items.$ref 形态不支持：{ref!r}"
        return ref[len(REF_PREFIX) :], True
    return f"requestBody schema 形态不支持：{schema!r}"


def compare_request_shape(
    ts: dict[str, object],
    cs: dict[str, object],
    label: str,
    counts: dict[str, int],
) -> list[str]:
    """前端可提交类型集合必须被契约接受；返回差异列表。"""
    where = f"{label}（TS={ts.get('raw', '?')}，契约={shapes.contract_desc(cs)}）"
    if ts["kind"] == "unknown":
        return [f"无法解析前端类型写法：{where}"]
    if ts["nullable"] and not cs["nullable"]:
        return [f"前端允许 null，契约不可空：{where}"]

    kind = ts["kind"]
    if kind == "string":
        if cs["kind"] != "string":
            return [f"标量类型不一致：前端 string，契约 {shapes.contract_desc(cs)}（{where}）"]
        if cs.get("enum") is not None:
            return [
                f"前端写成更宽的 string，契约只接受 enum {sorted(cs['enum'])}（{where}）"
            ]
        return []
    if kind == "literal":
        if cs["kind"] != "string":
            return [f"标量类型不一致：前端字面量联合，契约 {shapes.contract_desc(cs)}（{where}）"]
        counts["literal"] = counts.get("literal", 0) + 1
        if cs.get("enum") is None:
            return []
        only_ts = sorted(ts["values"] - cs["enum"])
        if only_ts:
            return [f"前端字面量含契约 enum 不接受的值 {only_ts}（{where}）"]
        return []
    if kind == "number":
        if cs["kind"] != "number":
            return [f"标量类型不一致：前端 number，契约 {shapes.contract_desc(cs)}（{where}）"]
        return []
    if kind == "boolean":
        if cs["kind"] != "boolean":
            return [f"标量类型不一致：前端 boolean，契约 {shapes.contract_desc(cs)}（{where}）"]
        return []
    if kind == "array":
        if cs["kind"] != "array":
            return [f"数组形态不一致：前端是数组，契约 {shapes.contract_desc(cs)}（{where}）"]
        return compare_request_shape(ts["item"], cs["item"], label + "[]", counts)
    if kind == "ref":
        return [f"请求体字段引用命名类型暂不支持，需扩展解析器：{where}"]
    return [f"不支持的前端类型节点（{where}）"]


def main() -> int:
    if not SPEC.exists() or not TYPES.exists() or not CONSOLE.exists() or not HTTP_TS.exists():
        print("[FAIL] 找不到契约 / types.ts / console.ts / http.ts")
        return 2
    try:
        spec = yaml.safe_load(SPEC.read_text(encoding="utf-8"))
    except yaml.YAMLError as exc:
        print(f"[FAIL] {SPEC.relative_to(ROOT)} YAML 解析失败：{exc}")
        return 2
    paths = (spec or {}).get("paths") or {}
    schemas = ((spec or {}).get("components") or {}).get("schemas") or {}
    if not isinstance(paths, dict) or not isinstance(schemas, dict):
        print("[FAIL] 契约 paths 或 components.schemas 不是映射，解析器口径失效")
        return 2
    if len(schemas) < 150:
        print(f"[FAIL] 契约只解析出 {len(schemas)} 个 schema（预期 ≥ 150），解析器退化")
        return 2

    operations: dict[tuple[str, str], dict[str, object]] = {}
    for raw_path, item in paths.items():
        if not isinstance(item, dict):
            continue
        for method, op in item.items():
            if method not in METHODS or not isinstance(op, dict):
                continue
            operations[(method.upper(), normalize(raw_path))] = op

    base_match = BASE_URL.search(HTTP_TS.read_text(encoding="utf-8"))
    if not base_match:
        print(f"[FAIL] {HTTP_TS.relative_to(ROOT)} 里找不到 baseURL")
        return 2
    base = base_match.group(1).rstrip("/")

    types_lines = TYPES.read_text(encoding="utf-8").split("\n")
    interfaces = parse_interfaces(types_lines)
    if len(interfaces) < MIN_INTERFACES:
        print(f"[FAIL] types.ts 只解析出 {len(interfaces)} 个 interface（预期 ≥ {MIN_INTERFACES}），解析器退化")
        return 2
    type_aliases = shapes.parse_ts_type_aliases(types_lines)
    literal_aliases = sum(1 for value in type_aliases.values() if value)
    if literal_aliases < MIN_TYPE_ALIASES:
        print(f"[FAIL] types.ts 只解析出 {literal_aliases} 个命名类型别名（预期 ≥ {MIN_TYPE_ALIASES}），解析器退化")
        return 2

    text = CONSOLE.read_text(encoding="utf-8")
    headers = list(FUNC.finditer(text))
    if len(headers) < 95:
        print(f"[FAIL] console.ts 只解析出 {len(headers)} 个导出异步函数（预期 ≥ 95），解析器退化")
        return 2

    problems: list[str] = []
    parse_failures: list[str] = []
    counts: dict[str, int] = {}
    write_bodies = 0
    field_count = 0
    scalar_fields = 0
    array_fields = 0
    enum_checks = 0
    for index, header in enumerate(headers):
        end = headers[index + 1].start() if index + 1 < len(headers) else len(text)
        block = text[header.start() : end]
        func_name = header.group(1)
        params = parse_params(header.start(), text)
        calls = list(CALL.finditer(block))
        for call in calls:
            verb = call.group(1).upper()
            open_index = header.start() + call.end() - 1
            try:
                close_index = find_close(text, open_index, "(", ")")
            except ValueError as exc:
                parse_failures.append(f"{func_name}：{exc}")
                continue
            args = split_top(text[open_index + 1 : close_index])
            if len(args) < 2:
                continue
            second = args[1].strip()
            if second in ("", "null", "undefined"):
                continue
            raw_path = args[0].strip().strip("'\"`")
            full_path = normalize(base + raw_path)
            lineno = text.count("\n", 0, header.start() + call.start()) + 1
            where = f"console.ts:{lineno} {func_name}（{verb} {full_path}）"
            operation = operations.get((verb, full_path))
            if operation is None:
                problems.append(f"{where}：契约里找不到对应操作")
                continue
            resolved_spec = contract_request_schema(operation)
            if isinstance(resolved_spec, str):
                problems.append(f"{where}：{resolved_spec}")
                continue
            schema_name, spec_array = resolved_spec
            schema = schemas.get(schema_name)
            if not isinstance(schema, dict):
                problems.append(f"{where}：契约 requestBody schema {schema_name} 不存在")
                continue
            props = schema.get("properties")
            required = set(schema.get("required") or [])
            if not isinstance(props, dict):
                problems.append(f"{where}：契约 schema {schema_name} 没有 properties")
                continue

            frontend_fields: dict[str, tuple[bool, str]] | None = None
            frontend_array = False
            body_param_optional = False
            if second.startswith("{"):
                frontend_fields = literal_fields(second, params)
                if frontend_fields is None:
                    parse_failures.append(f"{where}：请求体对象字面量无法解析（{second[:60]}）")
                    continue
            elif IDENT.match(second) and second in params:
                body_param_optional, param_type = params[second]
                if param_type is None:
                    parse_failures.append(f"{where}：形参 {second} 没有类型标注")
                    continue
                frontend_fields, frontend_array = resolve_shape(param_type, interfaces)
                if frontend_fields is None:
                    parse_failures.append(f"{where}：形参 {second} 的类型 {param_type[:60]} 无法解析为对象字段")
                    continue
            else:
                parse_failures.append(f"{where}：第二实参不是标识符或对象字面量（{second[:60]}）")
                continue

            write_bodies += 1
            body_required = operation["requestBody"].get("required", True) is not False
            if body_param_optional and body_required:
                problems.append(
                    f"{where}：契约 requestBody 必填，前端整包形参 `{second}` 却标成了可选"
                )
            if frontend_array != spec_array:
                problems.append(
                    f"{where}：请求体数组形态不一致（前端数组={frontend_array}，契约数组={spec_array}）"
                )
            for field in sorted(required):
                if field not in frontend_fields:
                    problems.append(
                        f"{where}：契约必填字段 `{field}` 在前端请求体类型里缺失（前端可提交的键集合缺项）"
                    )
            for field, (optional, raw_type) in frontend_fields.items():
                if field not in props:
                    problems.append(f"{where}：前端请求体多出契约没有的字段 `{field}`")
                    continue
                field_count += 1
                ts = shapes.ts_shape(raw_type, set(), type_aliases)
                try:
                    cs = shapes.contract_shape(props[field], schemas)
                except shapes.ShapeError as exc:
                    problems.append(f"{where}.{field}：{exc}")
                    continue
                if field in required and optional:
                    problems.append(
                        f"{where}.{field}：契约要求必填，前端类型 / 形参写成了可选（`{raw_type}` 可缺省）"
                    )
                if cs.get("enum") is not None:
                    enum_checks += 1
                if ts["kind"] in ("string", "number", "boolean"):
                    scalar_fields += 1
                elif ts["kind"] in ("literal", "array"):
                    if ts["kind"] == "literal":
                        scalar_fields += 1
                    if ts["kind"] == "array":
                        array_fields += 1
                for reason in compare_request_shape(ts, cs, f"{where}.{field}", counts):
                    problems.append(reason)

    if parse_failures:
        print(f"[FAIL] 请求体类型解析失败 {len(parse_failures)} 处（需扩展解析器）：")
        for item in parse_failures:
            print(f"  - {item}")
        return 2
    if write_bodies < MIN_WRITE_BODIES:
        print(f"[FAIL] 只解析出 {write_bodies} 个前端带请求体的写操作（预期 ≥ {MIN_WRITE_BODIES}），解析退化")
        return 2
    if field_count < MIN_FIELDS:
        print(f"[FAIL] 只核对了 {field_count} 个请求体字段类型（预期 ≥ {MIN_FIELDS}），解析退化")
        return 2
    if scalar_fields < MIN_SCALAR_FIELDS:
        print(f"[FAIL] 请求体标量字段只核对到 {scalar_fields} 个（预期 ≥ {MIN_SCALAR_FIELDS}），解析退化")
        return 2
    if array_fields < MIN_ARRAY_FIELDS:
        print(f"[FAIL] 请求体数组字段只核对到 {array_fields} 个（预期 ≥ {MIN_ARRAY_FIELDS}），解析退化")
        return 2
    if enum_checks < MIN_ENUM_CHECKS:
        print(f"[FAIL] 请求体契约 enum 字段只核对到 {enum_checks} 个（预期 ≥ {MIN_ENUM_CHECKS}），解析退化")
        return 2

    if problems:
        print(f"[FAIL] 控制台写操作前端请求体类型与契约有 {len(problems)} 处不一致：")
        for item in problems:
            print(f"  - {item}")
        return 1

    print("[OK] 控制台写操作前端请求体字段类型与必填性被契约接受：")
    print(
        f"  带请求体写操作 {write_bodies} 个 / 字段 {field_count} 个："
        f"标量 {scalar_fields} / 数组 {array_fields} / 契约 enum 字段 {enum_checks} / "
        f"字面量联合 {counts.get('literal', 0)}"
    )
    print(
        "  方向：前端可提交类型 ⊆ 契约接受（必需字段不得缺、不可空不得放 null、枚举不得更宽 / 含非法值）；"
        "前端更严格不报红"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
