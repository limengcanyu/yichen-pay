#!/usr/bin/env python3
"""每个 OpenAPI 操作的成功响应 schema 必须与控制器返回类型接线（ADR 0253）。

M204 已把控制器返回 record 的字段和某个契约 schema 比对干净了，但没人检查「这个端点」的成功
响应到底指向哪个 schema。`OpenApiContractTest` 只反射路径与 HTTP 方法，M203 / M204 只比对
被返回类型引用到的 record ↔ schema；把某个 GET 的 200 `$ref` 改成另一个已有 schema（例如
`PaymentDetail` 改成 `RefundDetail`）、把数组元素换成另一个 record、把分页容器换成另一张页、
或者把下载响应声明成 JSON，所有测试与静态守卫仍然全绿，而前端与 SDK 按契约拿到的形状全错。

锚点仍是「方法 + 归一化路径」：

  R1 操作集合双向相等：`*Controller.java` 的映射注解与 `docs/openapi.yaml` 的 paths 一一对应，
     多一个、少一个都报红；每个操作恰好一个 2xx 成功响应。
  R2 返回类型分类与契约接线：显式识别五类返回形态，契约成功响应必须与它逐类相等——
       - `void`：成功响应不得声明响应体内容；
       - `ResponseEntity<byte[]>`：恰好一种非 JSON 媒体类型，schema 为 `{type: string, format: binary}`；
       - `List<T>`：`application/json` schema 为 `{type: array, items: {$ref: <T 对应 schema>}}`；
       - `ConsoleViews.PageResponse<T>`：`$ref` 到分页 schema，且其 `properties.items.items.$ref`
         等于 `<T 对应 schema>`；
       - 直接返回 record：`$ref` 指向该 record 对应的 schema。
     别名复用 M203 的 `check_console_view_shapes.ALIASES` 与 M204 的
     `check_controller_response_shapes.ALIASES`（单一来源）；不在五类白名单里的返回类型直接报红，
     不允许新形态被静默跳过。
  R3 自证下限（ADR 0165）：控制器 ≥ 20（24）、操作 ≥ 120（136）、直接 record ≥ 85（96）、
     数组 ≥ 12（15）、分页 ≥ 10（12）、下载 ≥ 4（5）、无响应体 ≥ 6（8）；低于下限或解析失败
     exit 2，接线不一致 exit 1。

只读脚本，不修改任何文件。CI 在 console job 里运行（与 M203 / M204 同组）。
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
import check_console_view_shapes as view_shapes  # noqa: E402  ADR 0251 控制台 record 别名单一来源
import check_controller_response_shapes as response_shapes  # noqa: E402  ADR 0252 service record 别名单一来源

MIN_CONTROLLERS = 20
MIN_OPERATIONS = 120
MIN_RECORD_RESPONSES = 85
MIN_LIST_RESPONSES = 12
MIN_PAGE_RESPONSES = 10
MIN_BINARY_RESPONSES = 4
MIN_VOID_RESPONSES = 6

MAPPING = re.compile(r"@(Get|Post|Put|Delete|Patch)Mapping\b")
CLASS_MAPPING = re.compile(r'@RequestMapping\(\s*(?:(?:value|path)\s*=\s*)?"([^"]*)"')
CLASS_DECL = re.compile(r"\bclass\s+[A-Z][A-Za-z0-9_]*")
PUBLIC_METHOD = re.compile(
    r"\bpublic\s+"
    r"((?:[A-Za-z_][A-Za-z0-9_$]*\.)*[A-Za-z_][A-Za-z0-9_$]*"
    r"(?:\s*<[^{;()]*?>)?(?:\s*\[\])?)"
    r"\s+([A-Za-z_][A-Za-z0-9_]*)\s*\("
)
JAVA_TYPE = re.compile(r"(?:[A-Za-z_][A-Za-z0-9_]*\.)*[A-Za-z_][A-Za-z0-9_]*")
HTTP_METHODS = ("get", "post", "put", "patch", "delete")
SUCCESS_STATUS = re.compile(r"^2\d\d$")
UNSUPPORTED_SIMPLE_TYPES = {
    "String",
    "Object",
    "Map",
    "Optional",
    "ResponseEntity",
    "Void",
    "byte",
}
JSON_REF_PREFIX = "#/components/schemas/"


def normalize_path(path: str) -> str:
    """把路径变量抹平成 {}，合并重复斜杠并去掉末尾斜杠。"""
    value = re.sub(r"\{[^}]*\}", "{}", path.strip())
    value = re.sub(r"/+", "/", value)
    if len(value) > 1 and value.endswith("/"):
        value = value[:-1]
    if not value:
        return "/"
    return value if value.startswith("/") else "/" + value


def join_path(prefix: str, sub: str) -> str:
    if not prefix:
        return normalize_path(sub)
    if not sub:
        return normalize_path(prefix)
    return normalize_path(prefix.rstrip("/") + "/" + sub.lstrip("/"))


def annotation_path(text: str, start: int) -> tuple[str, int]:
    """解析映射注解的路径实参与注解结束位置；只接受字符串字面量路径。"""
    index = start
    while index < len(text) and text[index].isspace():
        index += 1
    if index >= len(text) or text[index] != "(":
        return "", index
    depth = 0
    end = index
    for cursor in range(index, len(text)):
        if text[cursor] == "(":
            depth += 1
        elif text[cursor] == ")":
            depth -= 1
            if depth == 0:
                end = cursor
                break
    else:
        raise ValueError("映射注解括号不闭合")
    args = text[index + 1 : end]
    literal = re.search(r'"([^"]*)"', args)
    return (literal.group(1) if literal else ""), end + 1


def parse_controllers() -> tuple[int, dict[tuple[str, str], dict[str, str]], list[str]]:
    controllers = 0
    endpoints: dict[tuple[str, str], dict[str, str]] = {}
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
                sub_path, annotation_end = annotation_path(text, match.end())
            except ValueError as error:
                problems.append(f"{relative}:{match.group(0)} {error}（ADR 0253）")
                continue
            signature = PUBLIC_METHOD.search(text, annotation_end, boundary)
            if signature is None:
                problems.append(
                    f"{relative}: `{match.group(0)}` 后面找不到 public 映射方法签名（ADR 0253）")
                continue
            return_type = " ".join(signature.group(1).split())
            method_name = signature.group(2)
            full_path = join_path(prefix, sub_path)
            key = (match.group(1).upper(), full_path)
            if key in endpoints:
                previous = endpoints[key]
                problems.append(
                    f"{key[0]} {key[1]} 被重复映射：{previous['file']} 与 {relative}（ADR 0253）")
                continue
            endpoints[key] = {
                "return_type": return_type,
                "method": method_name,
                "file": relative,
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
            key = (method.upper(), normalize_path(raw_path))
            if key in operations:
                problems.append(f"契约重复声明操作 {key[0]} {key[1]}（ADR 0253）")
                continue
            responses = operation.get("responses") or {}
            success = [
                (str(code), response)
                for code, response in responses.items()
                if SUCCESS_STATUS.match(str(code))
            ]
            if len(success) != 1:
                problems.append(
                    f"契约 {key[0]} {key[1]} 有 {len(success)} 个 2xx 成功响应"
                    "（必须恰好 1 个，否则接线对象不唯一，ADR 0253）")
                continue
            status, response = success[0]
            if not isinstance(response, dict):
                problems.append(f"契约 {key[0]} {key[1]} 的 {status} 响应不是对象（ADR 0253）")
                continue
            operations[key] = {"status": status, "response": response, "rawPath": raw_path}
    return operations, schemas, problems


def ref_name(schema: object) -> str | None:
    if not isinstance(schema, dict):
        return None
    reference = schema.get("$ref")
    if isinstance(reference, str) and reference.startswith(JSON_REF_PREFIX):
        return reference[len(JSON_REF_PREFIX) :]
    return None


def build_aliases() -> dict[str, str]:
    aliases = dict(view_shapes.ALIASES)
    for record, schema in response_shapes.ALIASES.items():
        if record in aliases and aliases[record] != schema:
            raise ValueError(
                f"别名冲突：{record} 在 M203 指向 {aliases[record]}，在 M204 指向 {schema}")
        aliases[record] = schema
    return aliases


def json_schema(response: dict[str, object]) -> tuple[object, str | None]:
    content = response.get("content")
    if not isinstance(content, dict) or not content:
        return None, "成功响应缺少 content（控制器会返回响应体）"
    media_types = sorted(content)
    if media_types != ["application/json"]:
        return None, f"成功响应的媒体类型应恰好是 application/json，实际是 {media_types}"
    media = content.get("application/json")
    schema = (media or {}).get("schema") if isinstance(media, dict) else None
    if not isinstance(schema, dict):
        return None, "application/json 的 schema 缺失或不是对象"
    return schema, None


def check_operation(
    key: tuple[str, str],
    info: dict[str, str],
    operation: dict[str, object],
    schemas: dict[str, object],
    aliases: dict[str, str],
) -> tuple[str, list[str]]:
    method, path = key
    label = f"{info['file']}:{info['method']}（{method} {path}，返回 {info['return_type']}）"
    return_type = info["return_type"]
    response = operation["response"]
    problems: list[str] = []

    if return_type == "void":
        if response.get("content"):
            problems.append(f"{label}：控制器返回 void，契约成功响应却声明了响应体（ADR 0253）")
        if "$ref" in response:
            problems.append(f"{label}：控制器返回 void，契约成功响应却 $ref 到共享响应（ADR 0253）")
        return "void", problems

    if return_type == "ResponseEntity<byte[]>":
        content = response.get("content")
        if not isinstance(content, dict) or len(content) != 1:
            problems.append(
                f"{label}：byte[] 下载响应应恰好声明一种非 JSON 媒体类型，"
                f"实际 content={sorted(content) if isinstance(content, dict) else content}（ADR 0253）")
            return "binary", problems
        media_type, media = next(iter(content.items()))
        schema = (media or {}).get("schema") if isinstance(media, dict) else None
        if media_type == "application/json":
            problems.append(f"{label}：byte[] 下载响应被声明成 application/json（ADR 0253）")
        elif not (
            isinstance(schema, dict)
            and schema.get("type") == "string"
            and schema.get("format") == "binary"
        ):
            problems.append(
                f"{label}：下载响应 `{media_type}` 的 schema 应为 "
                f"{{type: string, format: binary}}，实际 {schema}（ADR 0253）")
        return "binary", problems

    if return_type.startswith("List<") and return_type.endswith(">"):
        inner = return_type[len("List<") : -1].strip()
        if not JAVA_TYPE.fullmatch(inner):
            problems.append(f"{label}：List 元素类型 `{inner}` 不支持解析（ADR 0253）")
            return "list", problems
        record = inner.rsplit(".", 1)[-1]
        expected = aliases.get(record, record)
        if expected not in schemas:
            problems.append(
                f"{label}：元素 record {record} 映射到的契约 schema {expected} 不存在（ADR 0253）")
        schema, error = json_schema(response)
        if error:
            problems.append(f"{label}：{error}（ADR 0253）")
            return "list", problems
        if schema.get("type") != "array":
            problems.append(
                f"{label}：返回 List<{record}>，契约成功响应应是 type: array，"
                f"实际 {schema.get('type') or list(schema)[:3]}（ADR 0253）")
            return "list", problems
        got = ref_name(schema.get("items"))
        if got != expected:
            problems.append(
                f"{label}：数组元素接线错了——返回 {record} 对应 schema {expected}，"
                f"契约 items 却指向 {got or schema.get('items')}（ADR 0253）")
        return "list", problems

    if return_type.startswith("ConsoleViews.PageResponse<") and return_type.endswith(">"):
        inner = return_type[len("ConsoleViews.PageResponse<") : -1].strip()
        if not JAVA_TYPE.fullmatch(inner):
            problems.append(f"{label}：分页元素类型 `{inner}` 不支持解析（ADR 0253）")
            return "page", problems
        record = inner.rsplit(".", 1)[-1]
        expected = aliases.get(record, record)
        if expected not in schemas:
            problems.append(
                f"{label}：分页元素 record {record} 映射到的契约 schema {expected} 不存在（ADR 0253）")
        schema, error = json_schema(response)
        if error:
            problems.append(f"{label}：{error}（ADR 0253）")
            return "page", problems
        page_name = ref_name(schema)
        if page_name is None:
            problems.append(
                f"{label}：返回 PageResponse 应 $ref 到分页 schema，实际 {schema}（ADR 0253）")
            return "page", problems
        page_schema = schemas.get(page_name)
        if not isinstance(page_schema, dict):
            problems.append(f"{label}：契约分页 schema {page_name} 不存在（ADR 0253）")
            return "page", problems
        items = ((page_schema.get("properties") or {}).get("items")) or {}
        got = ref_name((items.get("items") if isinstance(items, dict) else None))
        if got != expected:
            problems.append(
                f"{label}：分页元素接线错了——返回 {record} 对应 schema {expected}，"
                f"契约 {page_name}.items 却指向 {got or items}（ADR 0253）")
        return "page", problems

    if return_type in UNSUPPORTED_SIMPLE_TYPES or not JAVA_TYPE.fullmatch(return_type):
        problems.append(
            f"{label}：返回类型不在守卫支持的五类形态里（void / byte[] 下载 / List / "
            "PageResponse / record），请显式裁决（ADR 0253）")
        return "unsupported", problems

    record = return_type.rsplit(".", 1)[-1]
    expected = aliases.get(record, record)
    if expected not in schemas:
        problems.append(
            f"{label}：返回 record {record} 映射到的契约 schema {expected} 不存在（ADR 0253）")
    schema, error = json_schema(response)
    if error:
        problems.append(f"{label}：{error}（ADR 0253）")
        return "record", problems
    got = ref_name(schema)
    if got != expected:
        problems.append(
            f"{label}：响应 schema 接线错了——返回 {record} 对应 schema {expected}，"
            f"契约 {operation['status']} 却指向 {got or schema}（ADR 0253）")
    return "record", problems


def main() -> int:
    try:
        aliases = build_aliases()
        controllers, backend, backend_problems = parse_controllers()
        contract, schemas, contract_problems = parse_contract()
    except (OSError, ValueError, yaml.YAMLError) as error:
        print(f"[FAIL] 操作响应接线解析失败：{error}（ADR 0253）")
        return 2

    if controllers < MIN_CONTROLLERS:
        print(
            f"[FAIL] 只解析到 {controllers} 个控制器（下限 {MIN_CONTROLLERS}）："
            "解析可能没咬住（ADR 0253）")
        return 2
    if len(backend) < MIN_OPERATIONS or len(contract) < MIN_OPERATIONS:
        print(
            f"[FAIL] 只解析到后端 {len(backend)} 个 / 契约 {len(contract)} 个操作"
            f"（下限 {MIN_OPERATIONS}）：解析可能没咬住（ADR 0253）")
        return 2

    problems: list[str] = [*backend_problems, *contract_problems]
    for key in sorted(set(backend) - set(contract)):
        info = backend[key]
        problems.append(
            f"{info['file']}:{info['method']} 映射的 {key[0]} {key[1]} 在契约里不存在（ADR 0253）")
    for key in sorted(set(contract) - set(backend)):
        problems.append(f"契约声明了 {key[0]} {key[1]}，但没有任何控制器映射方法对应它（ADR 0253）")

    counts = {"record": 0, "list": 0, "page": 0, "binary": 0, "void": 0, "unsupported": 0}
    for key in sorted(set(backend) & set(contract)):
        kind, issues = check_operation(key, backend[key], contract[key], schemas, aliases)
        counts[kind] += 1
        problems.extend(issues)

    minima = [
        (counts["record"], MIN_RECORD_RESPONSES, "直接 record"),
        (counts["list"], MIN_LIST_RESPONSES, "数组"),
        (counts["page"], MIN_PAGE_RESPONSES, "分页"),
        (counts["binary"], MIN_BINARY_RESPONSES, "下载"),
        (counts["void"], MIN_VOID_RESPONSES, "无响应体"),
    ]
    degenerate = [
        f"{label}响应只解析出 {actual} 个，少于下限 {minimum}：解析可能没咬住（ADR 0253）"
        for actual, minimum, label in minima
        if actual < minimum
    ]
    if degenerate:
        print(f"[FAIL] 操作响应接线守卫解析退化：{len(degenerate)} 处（ADR 0253）")
        for item in degenerate:
            print(f"  - {item}")
        return 2
    if problems:
        print(f"[FAIL] 操作成功响应与控制器返回类型接线不一致：{len(problems)} 处（ADR 0253）")
        for problem in problems[:16]:
            print(f"  - {problem}")
        return 1

    print(
        f"[OK] 操作成功响应与控制器返回类型全部接线：{len(backend)} 个操作 / {controllers} 个控制器"
        f"（{counts['record']} 个 record、{counts['list']} 个数组、{counts['page']} 个分页、"
        f"{counts['binary']} 个下载、{counts['void']} 个无响应体）；集合双向相等、每操作唯一 2xx、"
        "成功响应 schema 逐端点命中返回类型（ADR 0253）")
    return 0


if __name__ == "__main__":
    sys.exit(main())
