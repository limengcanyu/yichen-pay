#!/usr/bin/env python3
"""每个 OpenAPI 操作的请求体 record 必须与契约 requestBody schema 接线一致（ADR 0254）。

M203 / M204 / M205 已经把响应侧守住了：控制台视图、控制器响应 record、每个操作的成功响应
schema 都有守卫。请求侧只有 M152 的 `check_console_request_fields.py`，它只覆盖 `/api/console`
前缀、只比字段名与数组/对象形态，不比标量类型、基本类型 required 与 `requestBody.required`；
开放 API（支付、退款、订阅、套餐、对账流水）的请求体没有任何守卫。

于是把某个 `@RequestBody` 的 `$ref` 改成另一个已有 schema、改坏 record 字段类型、给基本类型
字段漏写 required，或者契约写 `required: true` 而控制器收 `@RequestBody(required = false)`，
所有测试与静态守卫仍然全绿，按契约写客户端的调用方会静默丢字段或被拒。

锚点仍是「方法 + 归一化路径」：

  R1 请求体端点双向相等：契约里带 `requestBody` 的操作与控制器签名带 `@RequestBody` 的映射
     方法一一对应，多一个、少一个都报红；同一端点只允许一个 `@RequestBody`。
  R2 请求体接线与形状：
       - `String` 原始报文（渠道通知）只允许显式白名单端点与媒体类型，每个媒体 schema 必须
         `{type: string}`；
       - 结构化请求体必须是 `application/json`，后端 record（或 `List<record>`）对应契约 `$ref`
         或数组 `items.$ref`；record 名与 schema 名不同必须走别名单一来源（M203 的
         `ALIASES` + 本脚本新增的请求体别名），`$ref` 必须指向该记录对应的 schema；
       - 字段名双向相等；标量字段复用 M203 的映射口径逐字段比类型；基本类型（long / int /
         boolean）必须在 schema required 里；`requestBody.required` 与
         `@RequestBody(required = false)` 一致；
       - 解析不出 record 定义、record 同名歧义、契约组合 schema 等无法可靠核对的情况直接报红。
  R3 自证下限（ADR 0165）：控制器 ≥ 20（24）、请求体操作 ≥ 35（38）、结构化请求体 ≥ 34（37）、
     数组请求体 ≥ 2（2）、原始报文 ≥ 1（1）、字段 ≥ 100、标量字段 ≥ 95；低于下限或解析失败
     exit 2，接线 / 形状不一致 exit 1。

只读脚本，不修改任何文件。CI 在 console job 里运行（与 M203 / M204 / M205 同组）。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

import yaml

ROOT = Path(__file__).resolve().parent.parent
APP_DIR = ROOT / "yichen-pay-app/src/main/java/io/github/rock/yichen/pay/app"
SPEC = ROOT / "docs/openapi.yaml"

sys.path.insert(0, str(ROOT / "scripts"))
import check_console_view_shapes as view_shapes  # noqa: E402  ADR 0251 类型族与 record 解析单一来源
import check_operation_response_schemas as response_schemas  # noqa: E402  ADR 0253 路径归一化单一来源

MIN_CONTROLLERS = 20
MIN_REQUEST_BODIES = 35
MIN_STRUCTURED_BODIES = 34
MIN_ARRAY_BODIES = 2
MIN_RAW_BODIES = 1
MIN_FIELDS = 100
MIN_SCALAR_FIELDS = 95

HTTP_METHODS = response_schemas.HTTP_METHODS
MAPPING = response_schemas.MAPPING
CLASS_MAPPING = response_schemas.CLASS_MAPPING
CLASS_DECL = response_schemas.CLASS_DECL
PUBLIC_METHOD = response_schemas.PUBLIC_METHOD
JSON_REF_PREFIX = response_schemas.JSON_REF_PREFIX

# record 名与契约 schema 名不同的请求体：record 名 -> 契约 schema 名（ADR 0254）。
# 复用 M203 的 ALIASES（ConsoleViews 里的登录 / 工单 / 控制台加价等请求 record 已登记）；
# 这里只补 M203 看不到的非 ConsoleViews 请求 record，逐条注明理由。
REQUEST_ALIASES: dict[str, str] = {
    "AddPriceRequest": "AddPlanPriceRequest",  # 开放 API 套餐加价 record 在 PlanController 内嵌，契约统一 PlanPrice 命名
    "StatementInput": "ChannelStatementInput",  # 渠道流水导入 record 在导入服务内，契约加 Channel 前缀
}

# 原始字符串报文端点白名单：端点 -> 允许的 media type 集合。新增原始报文端点必须显式登记，
# 不允许因为后端类型写成 String 就静默放过（ADR 0254）。
RAW_BODY_ENDPOINTS: dict[tuple[str, str], frozenset[str]] = {
    ("POST", "/api/notifications/{}"): frozenset(
        {"application/json", "application/x-www-form-urlencoded"}
    ),
}

BODY_PARAM = re.compile(
    r"@RequestBody\b(?:\s*\(([^)]*)\))?\s+(?:final\s+)?"
    r"((?:[A-Za-z_$][A-Za-z0-9_$]*\.)*[A-Za-z_$][A-Za-z0-9_$]*"
    r"(?:\s*<[^<>]*>)?(?:\s*\[\])?)"
    r"\s+[A-Za-z_$][A-Za-z0-9_$]*"
)
LIST_TYPE = re.compile(r"^(?:[A-Za-z_$][A-Za-z0-9_$]*\.)*List\s*<(.+)>$")


def balanced_params(text: str, start: int) -> tuple[str, int]:
    """start 指向左括号，返回括号内文本与右括号之后的位置。"""
    depth = 0
    for index in range(start, len(text)):
        if text[index] == "(":
            depth += 1
        elif text[index] == ")":
            depth -= 1
            if depth == 0:
                return text[start + 1 : index], index + 1
    raise ValueError("方法参数列表括号不闭合")


def parse_request_body_parameter(params: str) -> tuple[str, bool] | None:
    """从方法参数列表里取 @RequestBody 的（类型文本, 是否 required）。"""
    matches = list(BODY_PARAM.finditer(params))
    if not matches:
        return None
    if len(matches) > 1:
        raise ValueError("同一个映射方法出现多个 @RequestBody")
    match = matches[0]
    annotation_args = match.group(1) or ""
    required = not re.search(r"\brequired\s*=\s*false\b", annotation_args)
    return " ".join(match.group(2).split()), required


def parse_controllers() -> tuple[int, dict[tuple[str, str], dict[str, object]], list[str]]:
    controllers = 0
    endpoints: dict[tuple[str, str], dict[str, object]] = {}
    problems: list[str] = []
    for path in sorted(APP_DIR.glob("**/*Controller.java")):
        text = path.read_text(encoding="utf-8")
        matches = list(MAPPING.finditer(text))
        if not matches:
            continue
        controllers += 1
        class_decl = CLASS_DECL.search(text)
        head = text[: class_decl.start()] if class_decl else text
        class_match = CLASS_MAPPING.search(head)
        prefix = class_match.group(1) if class_match else ""
        relative = str(path.relative_to(APP_DIR))
        for index, match in enumerate(matches):
            boundary = matches[index + 1].start() if index + 1 < len(matches) else len(text)
            try:
                sub_path, annotation_end = response_schemas.annotation_path(text, match.end())
            except ValueError as error:
                problems.append(f"{relative}:{match.group(0)} {error}（ADR 0254）")
                continue
            signature = PUBLIC_METHOD.search(text, annotation_end, boundary)
            if signature is None:
                problems.append(
                    f"{relative}: `{match.group(0)}` 后面找不到 public 映射方法签名（ADR 0254）"
                )
                continue
            method_name = signature.group(2)
            open_paren = signature.end() - 1
            try:
                params, _ = balanced_params(text, open_paren)
                body = parse_request_body_parameter(params)
            except ValueError as error:
                problems.append(f"{relative}:{method_name} {error}（ADR 0254）")
                continue
            full_path = response_schemas.join_path(prefix, sub_path)
            key = (match.group(1).upper(), full_path)
            if key in endpoints:
                previous = endpoints[key]
                problems.append(
                    f"{key[0]} {key[1]} 被重复映射：{previous['file']} 与 {relative}（ADR 0254）"
                )
                continue
            endpoints[key] = {
                "method": method_name,
                "file": relative,
                "body": body,
            }
    return controllers, endpoints, problems


def parse_contract() -> tuple[
    dict[tuple[str, str], dict[str, object]], dict[str, object], list[str]
]:
    spec = yaml.safe_load(SPEC.read_text(encoding="utf-8"))
    schemas = ((spec or {}).get("components") or {}).get("schemas") or {}
    operations: dict[tuple[str, str], dict[str, object]] = {}
    problems: list[str] = []
    for raw_path, item in ((spec or {}).get("paths") or {}).items():
        if not isinstance(item, dict):
            continue
        for method in HTTP_METHODS:
            operation = item.get(method)
            if not isinstance(operation, dict):
                continue
            key = (method.upper(), response_schemas.normalize_path(raw_path))
            if key in operations:
                problems.append(f"契约重复声明操作 {key[0]} {key[1]}（ADR 0254）")
                continue
            request_body = operation.get("requestBody")
            if request_body is None:
                continue
            if not isinstance(request_body, dict):
                problems.append(f"契约 {key[0]} {key[1]} 的 requestBody 不是对象（ADR 0254）")
                continue
            operations[key] = {
                "required": bool(request_body.get("required", True)),
                "content": request_body.get("content") or {},
                "rawPath": raw_path,
            }
    return operations, schemas, problems


def ref_name(schema: object) -> str | None:
    if not isinstance(schema, dict):
        return None
    reference = schema.get("$ref")
    if isinstance(reference, str) and reference.startswith(JSON_REF_PREFIX):
        return reference[len(JSON_REF_PREFIX) :]
    return None


def contract_schema_shape(schema: object, schemas: dict[str, object]) -> tuple[bool, str | None, str | None]:
    """解析 requestBody 的 JSON schema：返回 (是否数组, 元素/对象 schema 名, 错误说明)。"""
    if not isinstance(schema, dict):
        return False, None, "schema 缺失或不是对象"
    if "$ref" in schema:
        name = ref_name(schema)
        if name is None:
            return False, None, "$ref 不指向 components.schemas"
        target = schemas.get(name)
        if not isinstance(target, dict):
            return False, None, f"schema {name} 在契约里不存在"
        if target.get("type") == "array":
            items = target.get("items")
            items_ref = ref_name(items if isinstance(items, dict) else None)
            if items_ref is None:
                return True, None, f"数组 schema {name} 的 items 缺少 $ref"
            return True, items_ref, None
        return False, name, None
    if schema.get("type") == "array":
        items = schema.get("items")
        item_ref = ref_name(items)
        if item_ref is None:
            return True, None, "数组请求体 items 缺少 $ref（不支持内联对象数组）"
        return True, item_ref, None
    if schema.get("type") == "string":
        return False, None, "字符串 schema 只能用于白名单原始报文端点"
    return False, None, f"schema 既不是 $ref 也不是具名数组：{schema}"


def load_record_definitions() -> tuple[
    dict[Path, dict[str, list[tuple[str, str]]]], dict[str, list[tuple[Path, list[tuple[str, str]]]]]
]:
    by_file: dict[Path, dict[str, list[tuple[str, str]]]] = {}
    by_name: dict[str, list[tuple[Path, list[tuple[str, str]]]]] = {}
    for path in sorted(APP_DIR.rglob("*.java")):
        try:
            records = view_shapes.java_records(path)
        except SystemExit as error:
            raise ValueError(f"{path.relative_to(APP_DIR)} 的 record 解析失败：{error}") from error
        by_file[path] = records
    for path, records in by_file.items():
        for name, fields in records.items():
            by_name.setdefault(name, []).append((path, fields))
    return by_file, by_name


def resolve_record(
    type_text: str,
    current_controller: Path,
    by_file: dict[Path, dict[str, list[tuple[str, str]]]],
    by_name: dict[str, list[tuple[Path, list[tuple[str, str]]]]],
) -> tuple[Path, str, list[tuple[str, str]]] | str:
    """把 Java 请求体类型解析成（定义文件, record 名, 字段列表）；失败返回错误说明。"""
    clean = type_text.strip()
    if clean.startswith("List<") or re.search(r"\bList\s*<", clean):
        match = LIST_TYPE.match(clean)
        if not match:
            return f"不支持的集合请求体类型 `{type_text}`（只支持 List<record>）"
        clean = match.group(1).strip()
    if clean.endswith("[]"):
        return f"不支持的数组请求体类型 `{type_text}`"
    if not re.fullmatch(r"(?:[A-Za-z_$][A-Za-z0-9_$]*\.)*[A-Za-z_$][A-Za-z0-9_$]*", clean):
        return f"不支持的请求体类型 `{type_text}`"
    parts = clean.split(".")
    simple = parts[-1]
    qualifier = parts[-2] if len(parts) >= 2 else None

    if qualifier:
        candidates = [
            (path, fields)
            for path, fields in by_name.get(simple, [])
            if path.stem == qualifier or path.stem == parts[0]
        ]
        if len(candidates) == 1:
            path, fields = candidates[0]
            return path, simple, fields
        if len(candidates) > 1:
            return f"限定名 `{clean}` 在多个文件找到同名 record，无法唯一解析"
        return f"限定名 `{clean}` 在 `app` 包找不到 record 定义"

    local = by_file.get(current_controller, {}).get(simple)
    if local is not None:
        return current_controller, simple, local
    candidates = by_name.get(simple, [])
    unique_by_fields: dict[tuple[tuple[str, str], ...], list[tuple[Path, list[tuple[str, str]]]]] = {}
    for path, fields in candidates:
        unique_by_fields.setdefault(tuple(fields), []).append((path, fields))
    if not candidates:
        return f"类型 `{type_text}` 在 `app` 包找不到 record 定义"
    if len(unique_by_fields) > 1:
        where = "；".join(str(items[0][0].relative_to(APP_DIR)) for items in unique_by_fields.values())
        return f"裸类型 `{type_text}` 在多个文件有不同定义（{where}），无法唯一解析"
    if len(candidates) > 1:
        where = "、".join(str(path.relative_to(APP_DIR)) for path, _ in candidates)
        return f"裸类型 `{type_text}` 在多个文件都有定义（{where}），请用限定名消歧"
    path, fields = candidates[0]
    return path, simple, fields


def build_aliases() -> dict[str, str]:
    aliases = dict(view_shapes.ALIASES)
    for record, schema in REQUEST_ALIASES.items():
        if record in aliases and aliases[record] != schema:
            raise ValueError(
                f"别名冲突：{record} 在 M203 指向 {aliases[record]}，在 M206 指向 {schema}"
            )
        aliases[record] = schema
    return aliases


def main() -> int:
    try:
        controllers, endpoints, controller_problems = parse_controllers()
        contract_bodies, schemas, contract_problems = parse_contract()
        by_file, by_name = load_record_definitions()
        aliases = build_aliases()
    except (OSError, ValueError, yaml.YAMLError) as error:
        print(f"[FAIL] 请求体解析失败：{error}（ADR 0254）")
        return 2

    problems = controller_problems + contract_problems
    if controllers < MIN_CONTROLLERS:
        problems.append(
            f"只解析到 {controllers} 个控制器（下限 {MIN_CONTROLLERS}）：解析可能没咬住（ADR 0254）"
        )

    backend_bodies = {key: info for key, info in endpoints.items() if info["body"] is not None}
    contract_keys = set(contract_bodies)
    backend_keys = set(backend_bodies)
    for key in sorted(contract_keys - backend_keys):
        problems.append(
            f"契约 {key[0]} {key[1]} 声明了 requestBody，但控制器映射没有 @RequestBody（ADR 0254）"
        )
    for key in sorted(backend_keys - contract_keys):
        problems.append(
            f"{backend_bodies[key]['file']}:{backend_bodies[key]['method']} 的 "
            f"{key[0]} {key[1]} 带 @RequestBody，但契约没有声明 requestBody（ADR 0254）"
        )

    checked = 0
    structured = 0
    arrays = 0
    raws = 0
    total_fields = 0
    scalar_fields = 0

    for key in sorted(contract_keys & backend_keys):
        info = backend_bodies[key]
        body_type, backend_required = info["body"]
        contract_info = contract_bodies[key]
        contract_required = contract_info["required"]
        content = contract_info["content"]
        label = f"{info['file']}:{info['method']}（{key[0]} {key[1]}，请求体 {body_type}）"
        checked += 1

        if not isinstance(content, dict) or not content:
            problems.append(f"{label}：契约 requestBody 没有 content（ADR 0254）")
            continue
        if backend_required != contract_required:
            problems.append(
                f"{label}：契约 requestBody.required={str(contract_required).lower()}，"
                f"控制器 @RequestBody(required = {str(backend_required).lower()}) 不一致——"
                "客户端按契约省略 / 必传会与后端实际行为相反（ADR 0254）"
            )

        if body_type == "String" or body_type.endswith(".String"):
            raws += 1
            allowed_media = RAW_BODY_ENDPOINTS.get(key)
            if allowed_media is None:
                problems.append(
                    f"{label}：String 原始报文端点未在白名单 RAW_BODY_ENDPOINTS 登记，"
                    "请求体形状没人核对（ADR 0254）"
                )
                continue
            media_types = set(content)
            if media_types != set(allowed_media):
                problems.append(
                    f"{label}：原始报文媒体类型应为 {sorted(allowed_media)}，实际 {sorted(media_types)}"
                    "（ADR 0254）"
                )
            for media_type, media in sorted(content.items()):
                schema = (media or {}).get("schema") if isinstance(media, dict) else None
                if not (
                    isinstance(schema, dict)
                    and schema.get("type") == "string"
                    and "$ref" not in schema
                    and not schema.get("format")
                ):
                    problems.append(
                        f"{label}：原始报文 `{media_type}` 的 schema 必须是 {{type: string}}，"
                        f"实际 {schema}（ADR 0254）"
                    )
            continue

        structured += 1
        media_types = sorted(content)
        if media_types != ["application/json"]:
            problems.append(
                f"{label}：结构化请求体媒体类型应恰好是 application/json，实际 {media_types}"
                "（ADR 0254）"
            )
            continue
        media = content.get("application/json")
        schema_object = (media or {}).get("schema") if isinstance(media, dict) else None
        contract_array, schema_name, shape_error = contract_schema_shape(schema_object, schemas)
        if shape_error is not None:
            problems.append(f"{label}：{shape_error}（ADR 0254）")
            continue
        if contract_array:
            arrays += 1

        resolved = resolve_record(body_type, APP_DIR / str(info["file"]), by_file, by_name)
        if isinstance(resolved, str):
            problems.append(f"{label}：{resolved}（ADR 0254）")
            continue
        _, record_name, fields = resolved
        backend_array = bool(re.search(r"\bList\s*<", body_type))
        if backend_array != contract_array:
            problems.append(
                f"{label}：后端是{'数组' if backend_array else '单对象'} "
                f"`{body_type}`，契约却是{'数组' if contract_array else '单对象'} "
                f"`{schema_name}`（ADR 0254）"
            )
            continue
        expected_schema = aliases.get(record_name, record_name)
        if expected_schema != schema_name:
            problems.append(
                f"{label}：record {record_name} 应配对 schema {expected_schema}，"
                f"契约 requestBody 却指向 {schema_name}——端点接线错了（ADR 0254）"
            )
            continue
        schema = schemas.get(schema_name)
        if not isinstance(schema, dict):
            problems.append(f"{label}：契约里找不到 schema {schema_name}（ADR 0254）")
            continue
        if any(key in schema for key in ("allOf", "oneOf", "anyOf")):
            problems.append(
                f"{label}：schema {schema_name} 用了组合结构，本脚本不支持展开——"
                "请显式写 properties（ADR 0165）（ADR 0254）"
            )
            continue
        properties = schema.get("properties") or {}
        required = set(schema.get("required") or [])
        if not properties:
            problems.append(f"{label}：schema {schema_name} 一个字段都没解析到（结构异常）（ADR 0254）")
            continue
        if not required.issubset(set(properties)):
            missing_props = sorted(required - set(properties))
            problems.append(
                f"{label}：schema {schema_name} 的 required 字段 {missing_props} 不在 properties 里"
                "（ADR 0254）"
            )

        java_names = [field for field, _ in fields]
        total_fields += len(fields)
        for missing in sorted(set(properties) - set(java_names)):
            problems.append(
                f"{label}：契约 schema {schema_name} 有字段 {missing}、record {record_name} 没有——"
                "客户端发这个键会被静默丢弃（ADR 0254）"
            )
        for extra in sorted(set(java_names) - set(properties)):
            problems.append(
                f"{label}：record {record_name} 有字段 {extra}、契约 schema {schema_name} 没有——"
                "后端接收的键文档里查不到（ADR 0254）"
            )

        for field, java_type in fields:
            schema_field = properties.get(field)
            if schema_field is None:
                continue
            if java_type in view_shapes.PRIMITIVES and field not in required:
                problems.append(
                    f"{label}：{record_name}.{field} Java 用基本类型 {java_type}，"
                    "但契约没把它列进 required——要么契约漏了必填，要么这里该用包装类型（ADR 0254）"
                )
            if isinstance(schema_field, dict) and schema_field.get("type") == "array":
                if not re.search(r"\b(?:List|Set|Collection)\s*<|\[\]$", java_type):
                    problems.append(
                        f"{label}：{record_name}.{field} 契约是数组类型，"
                        f"record 字段却是 {java_type}——类型不匹配（ADR 0254）"
                    )
                continue
            if not view_shapes.is_scalar(schema_field, schemas):
                continue
            try:
                allowed = view_shapes.expected_java(schema_field, schemas)
            except view_shapes.Unsupported as error:
                problems.append(f"{label}：{record_name}.{field} {error}（ADR 0254）")
                continue
            scalar_fields += 1
            if java_type not in allowed:
                problems.append(
                    f"{label}：{record_name}.{field} 契约类型映射到 {' / '.join(sorted(allowed))}，"
                    f"record 是 {java_type}——类型不匹配（ADR 0254）"
                )

    degenerate: list[str] = []
    if checked < MIN_REQUEST_BODIES:
        degenerate.append(f"解析到 {checked} 个请求体操作，少于 {MIN_REQUEST_BODIES}（ADR 0254）")
    if structured < MIN_STRUCTURED_BODIES:
        degenerate.append(
            f"解析到 {structured} 个结构化请求体，少于 {MIN_STRUCTURED_BODIES}（ADR 0254）"
        )
    if arrays < MIN_ARRAY_BODIES:
        degenerate.append(f"解析到 {arrays} 个数组请求体，少于 {MIN_ARRAY_BODIES}（ADR 0254）")
    if raws < MIN_RAW_BODIES:
        degenerate.append(f"解析到 {raws} 个原始报文请求体，少于 {MIN_RAW_BODIES}（ADR 0254）")
    if total_fields < MIN_FIELDS:
        degenerate.append(f"请求体只解析出 {total_fields} 个字段，少于 {MIN_FIELDS}（ADR 0254）")
    if scalar_fields < MIN_SCALAR_FIELDS:
        degenerate.append(
            f"请求体标量字段只解析出 {scalar_fields} 个，少于 {MIN_SCALAR_FIELDS}（ADR 0254）"
        )

    if problems:
        print(f"[FAIL] 请求体 record 与契约 requestBody 不一致：{len(problems)} 处（ADR 0254）")
        for problem in problems[:12]:
            print(f"  - {problem}")
        if len(problems) > 12:
            print(f"  - ... 另有 {len(problems) - 12} 处")
        return 1
    if degenerate:
        print(f"[FAIL] 请求体形状守卫解析退化：{len(degenerate)} 处（ADR 0254）")
        for item in degenerate:
            print(f"  - {item}")
        return 2

    print(
        f"[OK] 请求体 record 与契约 requestBody 全部接线：{checked} 个请求体操作 / "
        f"{controllers} 个控制器（{structured} 个结构化含 {arrays} 个数组、{raws} 个原始报文）；"
        f"{total_fields} 个字段（{scalar_fields} 个标量逐字段比类型），"
        "端点集合双向相等、record ↔ schema 配对、requestBody.required 与 @RequestBody 一致"
        "（ADR 0254）"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
