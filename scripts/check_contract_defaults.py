#!/usr/bin/env python3
"""契约 schema 自带的 default 必须满足它自己声明的约束（ADR 0229）。

`docs/openapi.yaml` 里一共 48 处 `default:`：41 处 GET query 参数默认值、7 处请求体字段
默认值。它们与同一个 schema 上的 `type` / `minimum` / `maximum` / `enum` 等约束是紧挨着
写的两份声明，但此前没有任何守卫比对：

  * `default: 0` 同时 `minimum: 1`：契约承诺「不传时为 0」，可调用方真的传 0 会被显式拒
    绝（ADR 0189 / 0192），客户端按文档省略字段拿到 400 或与文档不符的结果；
  * `default: 200` 同时 `maximum: 100`：默认值本身就落在非法区间，SDK 或网关按 default
    预填请求时必然被拒；
  * `default: DAY` 但 `enum: [MONTH]`：文档写着一个枚举之外的默认值；
  * `default: "20"` 而 `type: integer`：类型不符，生成的客户端模型会把默认值解析成错类型。

M178 的 `check_query_param_defaults.py` 只比契约 `schema.default` 与后端
`@RequestParam(defaultValue)`，并在已知限制里明确「不校验默认值落在 minimum/maximum 区间」；
M141 / M144 的区间守卫只看约束有没有被后端显式拒绝，同样不看 default 本身。本脚本把
「默认值 vs 自身约束」这一维补齐。

判定分四段：

  R1 类型合法：每处 `default` 必须符合同一 schema 的 `type`（整数不接受 bool、number 接受
     int/float、string/boolean/array/object 各按 JSON 类型判）；
  R2 区间合法：有 `minimum` / `maximum` 的默认值必须落在闭区间内，`exclusiveMinimum` /
     `exclusiveMaximum` 为 true 时边界值也判红；`minimum > maximum` 的倒置区间同样报错；
  R3 枚举与长度合法：有 `enum` 的默认值必须是枚举成员（按类型严格比较，避免 Python 里
     `True == 1` 的误判）；有 `minLength` / `maxLength` 的字符串默认值、有 `minItems` /
     `maxItems` 的数组默认值、有 `pattern` 的字符串默认值必须满足；
  R4 自证下限（ADR 0165）：default 总数 ≥ 40、带 type ≥ 40、带约束 ≥ 35、带数值区间 ≥ 30、
     带枚举 ≥ 2、query 参数默认值 ≥ 30、components.schemas 默认值 ≥ 5；文件缺失 / YAML 解析
     失败 / 不支持的 type 或约束形状 / 低于下限退出码 2，违反约束退出码 1。

只读脚本，不修改任何文件。第 72 个脚本 `check_contract_defaults.py`，CI 在 console job 里
运行（与 ADR 0226 的 query 参数默认值守卫同 job）。
退出码：0 全部合法；1 存在违反约束的默认值；2 解析退化。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

import yaml

ROOT = Path(__file__).resolve().parent.parent
SPEC = ROOT / "docs" / "openapi.yaml"

MIN_DEFAULTS = 40
MIN_TYPED = 40
MIN_CONSTRAINED = 35
MIN_RANGED = 30
MIN_ENUM = 2
MIN_QUERY = 30
MIN_SCHEMA = 5

CONSTRAINT_KEYS = (
    "minimum",
    "maximum",
    "exclusiveMinimum",
    "exclusiveMaximum",
    "minLength",
    "maxLength",
    "pattern",
    "minItems",
    "maxItems",
    "enum",
)
RANGE_KEYS = ("minimum", "maximum", "exclusiveMinimum", "exclusiveMaximum")
ENUM_KEYS = ("enum",)
SCHEMA_HINTS = ("type", "enum", "minimum", "maximum", "minLength", "maxLength", "pattern", "properties", "items")


def is_integer(value: object) -> bool:
    return isinstance(value, int) and not isinstance(value, bool)


def is_number(value: object) -> bool:
    return isinstance(value, (int, float)) and not isinstance(value, bool)


TYPE_CHECKS = {
    "integer": is_integer,
    "number": is_number,
    "boolean": lambda value: isinstance(value, bool),
    "string": lambda value: isinstance(value, str),
    "array": lambda value: isinstance(value, list),
    "object": lambda value: isinstance(value, dict),
}


def type_name(value: object) -> str:
    if isinstance(value, bool):
        return "boolean"
    if isinstance(value, int):
        return "integer"
    if isinstance(value, float):
        return "number"
    if isinstance(value, str):
        return "string"
    if isinstance(value, list):
        return "array"
    if isinstance(value, dict):
        return "object"
    if value is None:
        return "null"
    return type(value).__name__


def same_value(left: object, right: object) -> bool:
    """类型严格相等：避免 Python 把 True 当作 1、把 1.0 当作 1 与整数枚举误配。"""
    if isinstance(left, bool) or isinstance(right, bool):
        return isinstance(left, bool) and isinstance(right, bool) and left == right
    return type(left) is type(right) and left == right


def looks_like_schema(node: dict, path: str) -> bool:
    if "default" not in node:
        return False
    if any(key in node for key in SCHEMA_HINTS):
        return True
    return path.endswith(".schema") or ".properties." in path or ".schemas." in path


def collect_defaults() -> list[tuple[str, dict]]:
    """返回 [(schema 路径, schema 字典)]，递归整份契约，包括 paths 与 components。"""
    raw = yaml.safe_load(SPEC.read_text(encoding="utf-8"))
    if not isinstance(raw, dict) or not raw:
        raise ValueError("docs/openapi.yaml 解析结果不是非空对象")
    found: list[tuple[str, dict]] = []

    def walk(node: object, path: str) -> None:
        if isinstance(node, dict):
            if looks_like_schema(node, path):
                found.append((path.lstrip("."), node))
            for key, value in node.items():
                if key == "default":
                    continue
                walk(value, f"{path}.{key}")
        elif isinstance(node, list):
            for index, value in enumerate(node):
                walk(value, f"{path}[{index}]")

    walk(raw, "")
    return found


def check_case(path: str, schema: dict) -> tuple[list[str], dict[str, bool]]:
    """校验一个 schema 的 default；返回 (问题列表, 命中的特征)。"""
    problems: list[str] = []
    features = {
        "typed": False,
        "constrained": False,
        "ranged": False,
        "enum": False,
        "query": ".parameters[" in path,
        "schema": path.startswith("components.schemas."),
    }
    value = schema["default"]

    schema_type = schema.get("type")
    if schema_type is not None:
        if not isinstance(schema_type, str) or schema_type not in TYPE_CHECKS:
            raise ValueError(f"{path} 的 schema.type 不支持：{schema_type!r}")
        features["typed"] = True
        if not TYPE_CHECKS[schema_type](value):
            problems.append(
                f"{path}：default={value!r} 类型是 {type_name(value)}，但 schema.type={schema_type}"
            )

    constrained_keys = [key for key in CONSTRAINT_KEYS if key in schema]
    if constrained_keys:
        features["constrained"] = True
    if any(key in schema for key in RANGE_KEYS):
        features["ranged"] = True
    if any(key in schema for key in ENUM_KEYS):
        features["enum"] = True

    # 区间校验
    for key in ("minimum", "maximum"):
        bound = schema.get(key)
        if bound is not None and not is_number(bound):
            raise ValueError(f"{path} 的 {key} 不是数值：{bound!r}")
    for key in ("exclusiveMinimum", "exclusiveMaximum"):
        bound = schema.get(key)
        if bound is not None and not isinstance(bound, bool) and not is_number(bound):
            raise ValueError(f"{path} 的 {key} 既不是布尔也不是数值：{bound!r}")
    minimum = schema.get("minimum")
    maximum = schema.get("maximum")
    if minimum is not None and maximum is not None and minimum > maximum:
        problems.append(f"{path}：minimum={minimum} 大于 maximum={maximum}，区间倒置")
    if minimum is not None or maximum is not None:
        if not is_number(value):
            if schema_type in ("integer", "number"):
                # 类型不符已由 R1 报红，避免把同一处问题再判成解析退化
                pass
            else:
                raise ValueError(f"{path} 声明了数值区间但 default={value!r} 不是数值")
        else:
            if minimum is not None:
                exclusive = schema.get("exclusiveMinimum") is True
                if exclusive and value <= minimum:
                    problems.append(f"{path}：default={value} 必须严格大于 minimum={minimum}")
                elif not exclusive and value < minimum:
                    problems.append(f"{path}：default={value} 小于 minimum={minimum}")
            if maximum is not None:
                exclusive = schema.get("exclusiveMaximum") is True
                if exclusive and value >= maximum:
                    problems.append(f"{path}：default={value} 必须严格小于 maximum={maximum}")
                elif not exclusive and value > maximum:
                    problems.append(f"{path}：default={value} 大于 maximum={maximum}")
    elif "exclusiveMinimum" in schema or "exclusiveMaximum" in schema:
        raise ValueError(f"{path} 的 exclusiveMinimum/exclusiveMaximum 缺少 minimum/maximum 配对")

    # 枚举校验
    if "enum" in schema:
        enum = schema["enum"]
        if not isinstance(enum, list) or not enum:
            raise ValueError(f"{path} 的 enum 不是非空数组：{enum!r}")
        if not any(same_value(value, candidate) for candidate in enum):
            problems.append(f"{path}：default={value!r} 不在 enum={enum!r} 中")

    # 字符串长度与正则
    if isinstance(value, str):
        if "minLength" in schema:
            min_len = schema["minLength"]
            if not is_integer(min_len) or min_len < 0:
                raise ValueError(f"{path} 的 minLength 不是非负整数：{min_len!r}")
            if len(value) < min_len:
                problems.append(f"{path}：default 长度 {len(value)} 小于 minLength={min_len}")
        if "maxLength" in schema:
            max_len = schema["maxLength"]
            if not is_integer(max_len) or max_len < 0:
                raise ValueError(f"{path} 的 maxLength 不是非负整数：{max_len!r}")
            if len(value) > max_len:
                problems.append(f"{path}：default 长度 {len(value)} 大于 maxLength={max_len}")
        if "pattern" in schema:
            pattern = schema["pattern"]
            if not isinstance(pattern, str):
                raise ValueError(f"{path} 的 pattern 不是字符串：{pattern!r}")
            if re.search(pattern, value) is None:
                problems.append(f"{path}：default={value!r} 不匹配 pattern={pattern!r}")

    # 数组长度
    if isinstance(value, list):
        if "minItems" in schema:
            min_items = schema["minItems"]
            if not is_integer(min_items) or min_items < 0:
                raise ValueError(f"{path} 的 minItems 不是非负整数：{min_items!r}")
            if len(value) < min_items:
                problems.append(f"{path}：default 长度 {len(value)} 小于 minItems={min_items}")
        if "maxItems" in schema:
            max_items = schema["maxItems"]
            if not is_integer(max_items) or max_items < 0:
                raise ValueError(f"{path} 的 maxItems 不是非负整数：{max_items!r}")
            if len(value) > max_items:
                problems.append(f"{path}：default 长度 {len(value)} 大于 maxItems={max_items}")

    return problems, features


def main() -> int:
    try:
        cases = collect_defaults()
    except Exception as exc:  # noqa: BLE001 - 解析退化统一报退出码 2
        print(f"[FAIL] 契约默认值解析退化：{exc}")
        return 2

    problems: list[str] = []
    counts = {
        "typed": 0,
        "constrained": 0,
        "ranged": 0,
        "enum": 0,
        "query": 0,
        "schema": 0,
    }
    try:
        for path, schema in cases:
            case_problems, features = check_case(path, schema)
            problems.extend(case_problems)
            for key, hit in features.items():
                if hit:
                    counts[key] += 1
    except Exception as exc:  # noqa: BLE001 - 不支持的 schema 形状统一报退出码 2
        print(f"[FAIL] 契约默认值 schema 形状解析退化：{exc}")
        return 2

    if problems:
        print(f"[FAIL] 契约 schema 的 default 违反自身约束，共 {len(problems)} 处：")
        for problem in problems:
            print(f"  - {problem}")
        return 1

    total = len(cases)
    degraded = (
        total < MIN_DEFAULTS
        or counts["typed"] < MIN_TYPED
        or counts["constrained"] < MIN_CONSTRAINED
        or counts["ranged"] < MIN_RANGED
        or counts["enum"] < MIN_ENUM
        or counts["query"] < MIN_QUERY
        or counts["schema"] < MIN_SCHEMA
    )
    if degraded:
        print(
            "[FAIL] 契约默认值解析退化："
            f"default {total} 处（下限 {MIN_DEFAULTS}）、带 type {counts['typed']} 处（下限 {MIN_TYPED}）、"
            f"带约束 {counts['constrained']} 处（下限 {MIN_CONSTRAINED}）、"
            f"带区间 {counts['ranged']} 处（下限 {MIN_RANGED}）、带枚举 {counts['enum']} 处（下限 {MIN_ENUM}）、"
            f"query {counts['query']} 处（下限 {MIN_QUERY}）、components.schemas {counts['schema']} 处"
            f"（下限 {MIN_SCHEMA}）"
        )
        return 2

    print(
        "[OK] 契约 schema 的默认值全部满足自身约束："
        f"{total} 处 default（{counts['typed']} 带 type / {counts['constrained']} 带约束 / "
        f"{counts['ranged']} 带数值区间 / {counts['enum']} 带枚举 / {counts['query']} query / "
        f"{counts['schema']} components.schemas）"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
