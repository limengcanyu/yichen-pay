#!/usr/bin/env python3
"""控制台 API 客户端调用声明的响应类型必须与契约成功响应逐调用接线（ADR 0258）。

M140 / ADR 0188 只守了分页 GET 的 `PageResult<X>` 元素类型；M94 / ADR 0142 / 0147 只守
「方法 + 路径」命中契约；M103 / ADR 0151（M209 / ADR 0257 扩到字段形状）守的是
`types.ts` 里**类型定义**与契约 schema 的字段名 / 必填 / 类型形状。但 `console.ts` 里每个
`http.<method><T>` 的 `T` 还是手抄的第三处事实：

- 契约把 `POST /payments/{id}/close` 的 200 改成另一个已有 schema，前端 `http.post<T>` 仍写
  旧类型：TS 编译、mock 单测、lint、build、`OpenApiContractTest`、M94 / M103 / M140 / M205 /
  M209 全部绿，页面却拿到缺字段的对象；
- 前端把 `http.get<ConsolePayment[]>` 写成 `http.get<ReconciliationBatch[]>` 或省略泛型：
  省略后 axios 返回 `any`，整条响应类型链在运行时蒸发，`tsc` 不报错；
- 契约 2xx 是无响应体（204）或文件下载（CSV/ZIP），前端却声明对象泛型或反过来把有响应体的
  接口声明成无泛型；
- 契约响应 `$ref` 指向一个 M103 没配对、也没登记豁免的前端类型盲区（M209 首跑后 GAP：
  `OpenPaymentDetail` 在 `UNPAIRED_SCHEMAS` 里被标成「控制台前端不消费」，实际关单接口返回它，
  而 `closePayment` 却声明成 `ConsolePayment`）。

校验链条：

  R1 响应类型镜像（M103 单一来源）：从 `check_console_types_contract` 的配对表构建
     schema → TS 类型名反查表（同名 82 + 显式别名 28 组 39 对，一对多只有 `PageResult` ↔
     12 个 Page schema）；别名表逐项反证，失效或低于下限 exit 2；
  R2 每个导出函数的 http 调用恰好一处：`console.ts` 的 `export async function` 按块解析，
     块内 0 处允许（无请求工具），超过 1 处报红（响应类型无法归属到单一调用）；
  R3 契约成功响应分类：
     - 无 `content`（204）↔ 前端不得写泛型；
     - 单一非 JSON 媒体类型且 `{type: string, format: binary}`（CSV / ZIP 下载）↔ 泛型必须 `Blob`；
     - `application/json` + `$ref` 到普通对象 schema ↔ 泛型必须是该 schema 配对到的 TS 类型
       （按 M103 反查，别名如 `RefundDetail → RefundOverview`、`PlanDetail → Plan` 自动认出）；
     - `application/json` + `type: array` + `items.$ref` ↔ 泛型必须是 `X[]` / `Array<X>`，
       `X` 与元素 schema 配对；
     - `application/json` + `$ref` 到 `*Page` schema（M103 `PageResult` 别名列表）↔ 泛型必须是
       `PageResult<X>`，`X` 与 Page schema 的 `items.items.$ref` 元素配对（与 M140 互补：
       M210 从响应侧核，M140 从端点 / 元素侧核）；
     其他形态（inline object、组合结构、混合媒体类型、多个 2xx）显式报红，不静默跳过；
  R4 自证下限（ADR 0165）：schema ≥ 150、interface ≥ 120、配对 ≥ 110（121）、显式别名 ≥ 30
     （39）、导出函数 ≥ 95（102）、http 调用 ≥ 95（102）、对象响应 ≥ 65、数组响应 ≥ 8、
     分页响应 ≥ 10、下载响应 ≥ 4、无响应体 ≥ 2（3）；低于下限 / YAML 或 TS 解析失败 /
     配对表失效 exit 2，响应类型不一致 exit 1。

只读脚本，不修改任何文件。第 86 个脚本 `check_console_response_types.py`，CI 的 console job 里运行。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

import yaml

ROOT = Path(__file__).resolve().parent.parent
SPEC = ROOT / "docs" / "openapi.yaml"
TYPES = ROOT / "yichen-pay-console/src/api/types.ts"
CONSOLE_TS = ROOT / "yichen-pay-console/src/api/console.ts"
HTTP_TS = ROOT / "yichen-pay-console/src/api/http.ts"

sys.path.insert(0, str(ROOT / "scripts"))
import check_console_types_contract as types_contract  # noqa: E402  ADR 0258 配对别名单一来源

METHODS = ("get", "post", "put", "patch", "delete")
INTERFACE = re.compile(r"(?:^|\*/)\s*export interface\s+(\w+)", re.M)
FUNC_HEAD = re.compile(r"^export async function\s+(\w+)", re.M)
HTTP_CALL = re.compile(
    r"http\.(get|post|put|patch|delete)\b\s*(?:<([^;]*?)>)?\s*\(\s*([`'\"])(.*?)\3",
    re.DOTALL,
)
BASE_URL = re.compile(r"baseURL:\s*['\"]([^'\"]+)['\"]")
TEMPLATE = re.compile(r"\$\{[^}]*\}")
REF_PREFIX = "#/components/schemas/"

MIN_SCHEMAS = 150
MIN_INTERFACES = 120
MIN_PAIRS = 110
MIN_ALIAS_PAIRS = 30
MIN_FUNCTIONS = 95
MIN_CALLS = 95
MIN_OBJECT_CALLS = 65
MIN_ARRAY_CALLS = 8
MIN_PAGE_CALLS = 10
MIN_BINARY_CALLS = 4
MIN_VOID_CALLS = 2


def normalize_path(path: str) -> str:
    value = TEMPLATE.sub("{}", path)
    value = re.sub(r"\{[^}]*\}", "{}", value)
    value = re.sub(r"/+", "/", value)
    if len(value) > 1 and value.endswith("/"):
        value = value[:-1]
    return value


def compact(value: str) -> str:
    return re.sub(r"\s+", "", value)


def ref_target(node: object) -> str | None:
    if not isinstance(node, dict):
        return None
    ref = node.get("$ref")
    if not isinstance(ref, str) or not ref.startswith(REF_PREFIX):
        return None
    return ref[len(REF_PREFIX) :]


def build_pairing(
    schemas: dict[str, object], interfaces: set[str]
) -> tuple[dict[str, set[str]], list[str], int, int]:
    """构建 schema → TS 类型名反查表；返回 (反查表, 问题, 配对数, 别名配对数)。"""
    broken: list[str] = []
    pairs: list[tuple[str, str]] = []
    common = sorted(set(schemas) & interfaces)
    for name in common:
        pairs.append((name, name))
    alias_pairs = 0
    seen = set(pairs)
    for ts_name, targets in types_contract.ALIASES.items():
        names = (targets,) if isinstance(targets, str) else tuple(targets)
        if not names:
            broken.append(f"别名 {ts_name} 没有指向任何 schema")
            continue
        if len(set(names)) != len(names):
            broken.append(f"别名 {ts_name} 重复登记了同一个 schema：{names}")
            continue
        if ts_name not in interfaces:
            broken.append(f"别名 {ts_name} 在 types.ts 里没有这个 interface")
            continue
        if ts_name in common:
            broken.append(f"{ts_name} 在契约里有同名 schema，别名与同名配对撞车")
            continue
        for schema_name in names:
            if schema_name not in schemas:
                broken.append(f"别名 {ts_name} 指向的契约 schema {schema_name} 不存在")
                continue
            pair = (ts_name, schema_name)
            if pair in seen:
                broken.append(f"配对 {ts_name} ↔ {schema_name} 被登记了两次")
                continue
            pairs.append(pair)
            seen.add(pair)
            alias_pairs += 1
    reverse: dict[str, set[str]] = {}
    for ts_name, schema_name in pairs:
        reverse.setdefault(schema_name, set()).add(ts_name)
    for schema_name, names in sorted(reverse.items()):
        if len(names) > 1:
            broken.append(f"契约 schema {schema_name} 同时配对了多个前端类型：{sorted(names)}")
    return reverse, broken, len(pairs), alias_pairs


def page_elements(
    schemas: dict[str, object], schema_to_ts: dict[str, set[str]]
) -> tuple[dict[str, str], list[str]]:
    """M103 的 PageResult 一对多列表 → {Page schema: 元素 schema}。"""
    problems: list[str] = []
    raw = types_contract.ALIASES.get("PageResult")
    page_names = (raw,) if isinstance(raw, str) else tuple(raw or ())
    if not page_names:
        return {}, ["M103 ALIASES 里找不到 PageResult 的一对多登记"]
    elements: dict[str, str] = {}
    for page in page_names:
        schema = schemas.get(page)
        if not isinstance(schema, dict):
            problems.append(f"PageResult 登记的契约 Page schema {page} 不存在")
            continue
        props = schema.get("properties")
        items_field = props.get("items") if isinstance(props, dict) else None
        if not isinstance(items_field, dict) or items_field.get("type") != "array":
            problems.append(f"契约 {page}.items 不是数组 schema")
            continue
        element = ref_target(items_field.get("items"))
        if not element:
            problems.append(f"契约 {page}.items.items 缺少 $ref")
            continue
        if element not in schemas:
            problems.append(f"契约 {page}.items.items 指向不存在的 schema {element}")
            continue
        if element not in schema_to_ts:
            problems.append(f"契约 {page} 的元素 {element} 没有配对前端类型（M103 漏配对）")
            continue
        elements[page] = element
    return elements, problems


def parse_operation(
    operation: dict[str, object], page_map: dict[str, str]
) -> tuple[str, str | None]:
    """返回 (响应类别, 目标)。目标：object/array/page 为 schema 名，binary 为媒体类型。"""
    responses = operation.get("responses")
    if not isinstance(responses, dict):
        return "invalid", "契约操作缺少 responses"
    success = [(code, value) for code, value in responses.items() if str(code).startswith("2")]
    if len(success) != 1:
        return "invalid", f"契约成功响应不是唯一的 2xx：{[str(code) for code, _ in success]}"
    code, response = success[0]
    if not isinstance(response, dict):
        return "invalid", f"契约 {code} 响应不是对象"
    content = response.get("content")
    if not content:
        return "void", None
    if not isinstance(content, dict):
        return "invalid", f"契约 {code} 响应的 content 不是对象"
    media_types = sorted(content)
    if media_types == ["application/json"]:
        media = content["application/json"]
        schema = media.get("schema") if isinstance(media, dict) else None
        if not isinstance(schema, dict):
            return "invalid", f"契约 {code} 的 application/json schema 缺失或不是对象"
        ref = ref_target(schema)
        if ref:
            if ref in page_map:
                return "page", ref
            if ref not in page_map and ref.endswith("Page"):
                return "invalid", f"契约 {code} 指向 {ref}，但它不在 M103 PageResult 的 Page 列表里"
            return "object", ref
        if schema.get("type") == "array":
            element = ref_target(schema.get("items"))
            if not element:
                return "invalid", f"契约 {code} 的数组 items 缺少 $ref"
            return "array", element
        return "invalid", f"契约 {code} 的 JSON schema 不是 $ref / 数组（需显式扩展解析器）"
    if len(media_types) == 1 and "application/json" not in media_types:
        media_type = media_types[0]
        media = content[media_type]
        schema = media.get("schema") if isinstance(media, dict) else None
        if (
            not isinstance(schema, dict)
            or schema.get("type") != "string"
            or schema.get("format") != "binary"
        ):
            return "invalid", f"契约 {code} 的 {media_type} 响应不是 {{type: string, format: binary}}"
        return "binary", media_type
    return "invalid", f"契约 {code} 的媒体类型组合不受支持：{media_types}"


def main() -> int:
    if not SPEC.exists() or not TYPES.exists() or not CONSOLE_TS.exists() or not HTTP_TS.exists():
        print("[FAIL] 找不到契约 / types.ts / console.ts / http.ts")
        return 2
    try:
        spec = yaml.safe_load(SPEC.read_text(encoding="utf-8"))
    except yaml.YAMLError as exc:
        print(f"[FAIL] {SPEC.relative_to(ROOT)} YAML 解析失败：{exc}")
        return 2
    schemas = ((spec or {}).get("components") or {}).get("schemas") or {}
    paths = (spec or {}).get("paths") or {}
    if not isinstance(schemas, dict) or not isinstance(paths, dict):
        print("[FAIL] 契约 components.schemas 或 paths 不是映射，解析器口径失效")
        return 2
    if len(schemas) < MIN_SCHEMAS:
        print(f"[FAIL] 契约只解析出 {len(schemas)} 个 schema（预期 ≥ {MIN_SCHEMAS}），解析器退化")
        return 2

    interfaces = set(INTERFACE.findall(TYPES.read_text(encoding="utf-8")))
    if len(interfaces) < MIN_INTERFACES:
        print(f"[FAIL] types.ts 只解析出 {len(interfaces)} 个 interface（预期 ≥ {MIN_INTERFACES}），解析器退化")
        return 2
    schema_to_ts, broken, pair_count, alias_pair_count = build_pairing(schemas, interfaces)
    if broken:
        print("[FAIL] 配对表失效：")
        for item in broken:
            print(f"  - {item}")
        return 2
    if pair_count < MIN_PAIRS:
        print(f"[FAIL] 只配对了 {pair_count} 对结构与 schema（预期 ≥ {MIN_PAIRS}），配对口径退化")
        return 2
    if alias_pair_count < MIN_ALIAS_PAIRS:
        print(f"[FAIL] 显式别名只配对了 {alias_pair_count} 对（预期 ≥ {MIN_ALIAS_PAIRS}），别名表退化")
        return 2

    pages, page_problems = page_elements(schemas, schema_to_ts)
    if page_problems:
        print("[FAIL] 分页 schema 结构失效：")
        for item in page_problems:
            print(f"  - {item}")
        return 2

    base_match = BASE_URL.search(HTTP_TS.read_text(encoding="utf-8"))
    if not base_match:
        print(f"[FAIL] {HTTP_TS.relative_to(ROOT)} 里找不到 baseURL")
        return 2
    base = base_match.group(1).rstrip("/")

    operations: dict[tuple[str, str], tuple[str, str | None]] = {}
    for raw_path, item in paths.items():
        if not isinstance(item, dict):
            continue
        for method, op in item.items():
            if method not in METHODS or not isinstance(op, dict):
                continue
            operations[(method.upper(), normalize_path(raw_path))] = parse_operation(op, pages)

    text = CONSOLE_TS.read_text(encoding="utf-8")
    headers = list(FUNC_HEAD.finditer(text))
    if len(headers) < MIN_FUNCTIONS:
        print(f"[FAIL] console.ts 只解析出 {len(headers)} 个导出异步函数（预期 ≥ {MIN_FUNCTIONS}），解析器退化")
        return 2

    problems: list[str] = []
    call_count = 0
    object_calls = 0
    array_calls = 0
    page_calls = 0
    binary_calls = 0
    void_calls = 0
    for index, header in enumerate(headers):
        end = headers[index + 1].start() if index + 1 < len(headers) else len(text)
        block = text[header.start() : end]
        func_name = header.group(1)
        calls = list(HTTP_CALL.finditer(block))
        if len(calls) > 1:
            problems.append(
                f"函数 {func_name} 内解析到 {len(calls)} 个 http 调用，预期恰好 1 个——"
                "响应类型无法归属到单一调用"
            )
            continue
        for call in calls:
            call_count += 1
            method = call.group(1).upper()
            generic_raw = call.group(2)
            generic = compact(generic_raw) if generic_raw is not None else None
            raw_path = call.group(4).strip()
            full_path = normalize_path(base + raw_path)
            lineno = text.count("\n", 0, header.start() + call.start()) + 1
            label = f"console.ts:{lineno} {func_name}（{method} {full_path}）"
            descriptor = operations.get((method, full_path))
            if descriptor is None:
                problems.append(f"{label}：契约里找不到对应操作")
                continue
            kind, target = descriptor
            if kind == "invalid":
                problems.append(f"{label}：{target}")
                continue
            if kind == "void":
                void_calls += 1
                if generic is not None:
                    problems.append(f"{label}：契约成功响应没有响应体，前端却声明了泛型 <{generic_raw.strip()}>")
                continue
            if kind == "binary":
                binary_calls += 1
                if generic != "Blob":
                    problems.append(
                        f"{label}：契约 {target} 是文件下载，前端泛型应为 Blob，实际 {generic_raw or '无泛型'}"
                    )
                continue
            if kind == "object":
                object_calls += 1
                allowed = schema_to_ts.get(target or "")
                if not allowed:
                    problems.append(
                        f"{label}：契约响应 schema {target} 没有配对前端类型（M103 未配对或未登记别名）"
                    )
                    continue
                if generic is None:
                    problems.append(
                        f"{label}：契约响应是 {target}（前端 {sorted(allowed)}），但 http 调用省略了泛型——"
                        "axios 返回 any，响应类型链蒸发"
                    )
                    continue
                if generic not in allowed:
                    problems.append(
                        f"{label}：契约响应 schema {target} 对应的前端类型是 {sorted(allowed)}，"
                        f"实际写了 <{generic_raw.strip()}>"
                    )
                continue
            if kind == "array":
                array_calls += 1
                allowed = schema_to_ts.get(target or "")
                if not allowed:
                    problems.append(
                        f"{label}：契约数组元素 schema {target} 没有配对前端类型（M103 未配对或未登记别名）"
                    )
                    continue
                if generic is None:
                    problems.append(f"{label}：契约返回 {target}[]，但 http 调用省略了泛型")
                    continue
                if generic.endswith("[]"):
                    item = generic[:-2]
                elif generic.startswith("Array<") and generic.endswith(">"):
                    item = generic[6:-1]
                else:
                    problems.append(
                        f"{label}：契约返回 {target}[]，前端泛型应为 X[] 或 Array<X>，"
                        f"实际 <{generic_raw.strip()}>"
                    )
                    continue
                if item not in allowed:
                    problems.append(
                        f"{label}：契约数组元素 schema {target} 对应的前端类型是 {sorted(allowed)}，"
                        f"实际元素写成了 {item}"
                    )
                continue
            if kind == "page":
                page_calls += 1
                element_schema = pages[target or ""]
                allowed = schema_to_ts.get(element_schema)
                if not allowed:
                    problems.append(
                        f"{label}：契约 Page {target} 的元素 {element_schema} 没有配对前端类型"
                    )
                    continue
                match = re.fullmatch(r"PageResult<(.+)>", generic or "")
                if not match:
                    problems.append(
                        f"{label}：契约返回分页 {target}，前端泛型应为 PageResult<X>，"
                        f"实际 <{generic_raw.strip() if generic_raw else '无泛型'}>"
                    )
                    continue
                inner = match.group(1)
                if inner not in allowed:
                    problems.append(
                        f"{label}：契约 {target} 的 items 元素是 {element_schema}，"
                        f"前端对应类型是 {sorted(allowed)}，实际装的是 {inner}"
                    )
                continue

    if call_count < MIN_CALLS:
        print(f"[FAIL] 只解析出 {call_count} 个 http 调用（预期 ≥ {MIN_CALLS}），解析口径退化")
        return 2
    for name, actual, minimum in [
        ("对象响应", object_calls, MIN_OBJECT_CALLS),
        ("数组响应", array_calls, MIN_ARRAY_CALLS),
        ("分页响应", page_calls, MIN_PAGE_CALLS),
        ("下载响应", binary_calls, MIN_BINARY_CALLS),
        ("无响应体", void_calls, MIN_VOID_CALLS),
    ]:
        if actual < minimum:
            print(f"[FAIL] {name}只解析到 {actual} 处（预期 ≥ {minimum}），解析口径退化")
            return 2

    if problems:
        print(f"[FAIL] 控制台 API 客户端响应类型与契约有 {len(problems)} 处不一致：")
        for item in problems:
            print(f"  - {item}")
        return 1

    print("[OK] 控制台 API 客户端响应类型与契约成功响应逐调用一致：")
    print(
        f"  {len(headers)} 个导出异步函数 / {call_count} 个 http 调用："
        f"对象 {object_calls} / 数组 {array_calls} / 分页 {page_calls} / 下载 {binary_calls} / 无响应体 {void_calls}"
    )
    print(
        f"  响应类型按 M103 配对表反查（{pair_count} 对：同名 {pair_count - alias_pair_count} + "
        f"显式别名 {alias_pair_count} 对），分页元素按 Page schema items.$ref 反查"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
