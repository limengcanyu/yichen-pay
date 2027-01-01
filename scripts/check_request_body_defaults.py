#!/usr/bin/env python3
"""契约请求体字段的 default 必须与后端实际兜底行为一致（ADR 0230）。

`docs/openapi.yaml` 里 5 个请求体 schema 共 7 个字段声明了 `default`：`enabled: true`、
`periodUnit: DAY`（开放 API 与控制台两处）、`trialDays: 14`（两处）、批量出单 `limit: 500`、
价目迁移 `limit: 200`。这些默认值只有调用方省略字段时才会生效，真正决定结果的是后端代码里的
兜底分支（`x == null ? DEFAULT : x`、`if (x == null) return DEFAULT;`、`x == null || x`）。

M178 只比对 query 参数的 `schema.default` 与 `@RequestParam(defaultValue)`；M181 只校验
`default` 是否满足同一 schema 自身约束。两者都不看请求体字段的 `default` 与后端兜底表达式：

  * 后端把 `DEFAULT_TRIAL_DAYS` 从 14 改成 7，契约仍写 `default: 14`：省略 `trialDays` 的调用方
    以为会拿到 14 天试用，实际拿到 7 天；
  * 契约把 `limit` 默认值从 200 改成 100，后端 `requireLimit(null)` 仍返回 200；
  * 后端把 `request.enabled() == null || request.enabled()` 改成 `Boolean.TRUE.equals(...)` 或删掉
    默认处理，表达式不再存在，调用方省略 `enabled` 时行为随之改变；
  * 契约新增一个请求体字段默认值而后端没有对应兜底，或后端兜底改了常量名。

判定分四段：

  R1 契约请求体默认值盘点：只收 `paths.*.requestBody.content.application/json.schema` 指向的
     `components.schemas`，取其中 `properties.*.default`；每个 `default` 必须在登记表里有对应
     后端证据，登记表里的每一项也必须在契约里仍然存在（双向，删字段或新增未登记字段都报）；
  R2 后端兜底表达式仍存在且唯一：登记的文件里正则必须恰好命中 1 次，捕获的兜底值可以是字面量
     （`"DAY"` / `true` / 整数字面量）或类内 `static final` 常量；常量解析不到或形状不支持归入
     解析退化（退出码 2），表达式缺失 / 命中多处判不一致（退出码 1）；
  R3 默认值相等：契约 `default` 与后端解析出的兜底值按类型严格比较（`true` 不等同于 `1`）；
     同时校验每个有默认值的 schema 名在 main 代码里恰好有一个同名 `record`，且默认值字段是该
     record 的组件之一；
  R4 自证下限（ADR 0165）：请求体引用操作 ≥ 30、唯一请求体 schema ≥ 25、带默认值 schema ≥ 5、
     契约请求体默认值 ≥ 7、登记证据 ≥ 7、后端证据文件 ≥ 4、DTO record ≥ 5；文件缺失 / YAML 解析
     失败 / 不支持的兜底值形状 / 低于下限退出码 2，默认值不一致或证据缺失退出码 1。

只读脚本，不修改任何文件。第 73 个脚本 `check_request_body_defaults.py`，CI 在 console job 里
运行（紧随 `check_contract_defaults.py`）。
退出码：0 全部一致；1 存在不一致；2 解析退化。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

import yaml

ROOT = Path(__file__).resolve().parent.parent
SPEC = ROOT / "docs/openapi.yaml"
JAVA_ROOT = ROOT / "yichen-pay-app" / "src" / "main" / "java"
METHODS = ("get", "post", "put", "patch", "delete")

# (schema, field) -> (文件相对路径, 命中后端兜底的正则, 固定字面量兜底值或 None 表示取命名组 fallback)
REGISTRY: dict[tuple[str, str], dict] = {
    ("UpdateWebhookConfigRequest", "enabled"): {
        "file": "yichen-pay-app/src/main/java/io/github/rock/yichen/pay/app/console/ConsoleWebhookController.java",
        "pattern": r"request\.enabled\(\)\s*==\s*null\s*\|\|\s*request\.enabled\(\)",
        "literal": True,
    },
    ("CreatePlanConsoleRequest", "periodUnit"): {
        "file": "yichen-pay-app/src/main/java/io/github/rock/yichen/pay/app/api/PlanController.java",
        "pattern": r"periodUnit\s*==\s*null\s*\?\s*(?P<fallback>\"[^\"]*\")\s*:\s*periodUnit",
    },
    ("CreatePlanConsoleRequest", "trialDays"): {
        "file": "yichen-pay-app/src/main/java/io/github/rock/yichen/pay/app/billing/PlanApplicationServiceImpl.java",
        "pattern": r"command\.trialDays\(\)\s*==\s*null\s*\?\s*(?P<fallback>[A-Z][A-Z0-9_]*)\s*:\s*command\.trialDays\(\)",
    },
    ("GenerateMonthStatementBatchRequest", "limit"): {
        "file": "yichen-pay-app/src/main/java/io/github/rock/yichen/pay/app/console/ConsoleSettlementMonthStatementController.java",
        "pattern": r"request\.limit\(\)\s*==\s*null\s*\?\s*(?P<fallback>[A-Z][A-Z0-9_]*)\s*:\s*request\.limit\(\)",
    },
    ("CreatePlanRequest", "periodUnit"): {
        "file": "yichen-pay-app/src/main/java/io/github/rock/yichen/pay/app/api/PlanController.java",
        "pattern": r"periodUnit\s*==\s*null\s*\?\s*(?P<fallback>\"[^\"]*\")\s*:\s*periodUnit",
    },
    ("CreatePlanRequest", "trialDays"): {
        "file": "yichen-pay-app/src/main/java/io/github/rock/yichen/pay/app/billing/PlanApplicationServiceImpl.java",
        "pattern": r"command\.trialDays\(\)\s*==\s*null\s*\?\s*(?P<fallback>[A-Z][A-Z0-9_]*)\s*:\s*command\.trialDays\(\)",
    },
    ("MigratePlanPriceConsoleRequest", "limit"): {
        "file": "yichen-pay-app/src/main/java/io/github/rock/yichen/pay/app/billing/PlanPriceMigrationServiceImpl.java",
        "pattern": r"if \(limit == null\) \{\s*return (?P<fallback>[A-Z][A-Z0-9_]*);",
    },
}

MIN_REQUEST_OPS = 30
MIN_REQUEST_SCHEMAS = 25
MIN_DEFAULT_SCHEMAS = 5
MIN_DEFAULTS = 7
MIN_EVIDENCE = 7
MIN_FILES = 4
MIN_RECORDS = 5

STRING_LITERAL = re.compile(r'^"([^"]*)"$')
INT_LITERAL = re.compile(r"^-?\d+$")
CONST_NAME = re.compile(r"^[A-Z][A-Z0-9_]*$")


def same_value(left: object, right: object) -> bool:
    """类型严格相等：避免 Python 里 True == 1 把布尔默认值错配到整数。"""
    if isinstance(left, bool) or isinstance(right, bool):
        return isinstance(left, bool) and isinstance(right, bool) and left == right
    return type(left) is type(right) and left == right


def collect_contract_defaults() -> tuple[dict[tuple[str, str], object], dict[str, int]]:
    raw = yaml.safe_load(SPEC.read_text(encoding="utf-8"))
    if not isinstance(raw, dict) or not raw.get("paths"):
        raise ValueError("docs/openapi.yaml 解析不到 paths")
    schemas = raw.get("components", {}).get("schemas", {})
    if not isinstance(schemas, dict) or not schemas:
        raise ValueError("docs/openapi.yaml 解析不到 components.schemas")

    request_schemas: set[str] = set()
    request_ops = 0
    for path, item in raw["paths"].items():
        if not isinstance(item, dict):
            continue
        for method, op in item.items():
            if method not in METHODS or not isinstance(op, dict):
                continue
            rb = op.get("requestBody")
            if not isinstance(rb, dict):
                continue
            content = rb.get("content") or {}
            if not isinstance(content, dict):
                raise ValueError(f"{method.upper()} {path} 的 requestBody.content 不是对象")
            media = content.get("application/json") or {}
            if not isinstance(media, dict):
                raise ValueError(f"{method.upper()} {path} 的 application/json 不是对象")
            schema = media.get("schema")
            if not isinstance(schema, dict):
                continue
            ref = schema.get("$ref")
            if ref is None:
                # 内联的 string / array 请求体当前没有默认值；若将来出现带 default 的内联对象，显式退化
                props = schema.get("properties")
                if isinstance(props, dict):
                    for field, node in props.items():
                        if isinstance(node, dict) and "default" in node:
                            raise ValueError(
                                f"{method.upper()} {path} 的内联请求体字段 {field} 带 default，尚未纳入登记"
                            )
                continue
            if not isinstance(ref, str) or not ref.startswith("#/components/schemas/"):
                raise ValueError(f"{method.upper()} {path} 的请求体引用形状不支持：{ref!r}")
            name = ref.rsplit("/", 1)[-1]
            if name not in schemas:
                raise ValueError(f"{method.upper()} {path} 引用的 schema 不存在：{name}")
            request_schemas.add(name)
            request_ops += 1

    defaults: dict[tuple[str, str], object] = {}
    for name in sorted(request_schemas):
        schema = schemas[name]
        if not isinstance(schema, dict):
            raise ValueError(f"components.schemas.{name} 不是对象")
        props = schema.get("properties") or {}
        if not isinstance(props, dict):
            raise ValueError(f"components.schemas.{name}.properties 不是对象")
        for field, node in props.items():
            if isinstance(node, dict) and "default" in node:
                key = (name, field)
                if key in defaults:
                    raise ValueError(f"契约请求体默认值重复：{name}.{field}")
                defaults[key] = node["default"]
    stats = {
        "request_ops": request_ops,
        "request_schemas": len(request_schemas),
    }
    return defaults, stats


def parse_literal(expr: str, where: str) -> object:
    expr = expr.strip()
    if expr == "true":
        return True
    if expr == "false":
        return False
    if INT_LITERAL.fullmatch(expr):
        return int(expr)
    match = STRING_LITERAL.fullmatch(expr)
    if match:
        return match.group(1)
    raise ValueError(f"{where} 的兜底值形状不支持：{expr!r}")


def resolve_java_fallback(expr: str, source: str, file_label: str) -> object:
    expr = expr.strip()
    if CONST_NAME.fullmatch(expr):
        matches = re.findall(
            rf"static final\s+(?:int|long|String|boolean)\s+{re.escape(expr)}\s*=\s*([^;]+);",
            source,
        )
        if len(matches) != 1:
            raise ValueError(
                f"{file_label} 的常量 {expr} 命中 {len(matches)} 次（期望 1 次）"
            )
        return parse_literal(matches[0], f"{file_label} 常量 {expr}")
    return parse_literal(expr, file_label)


def matching_paren(text: str, open_index: int) -> int:
    depth = 0
    i = open_index
    n = len(text)
    while i < n:
        c = text[i]
        if c == '"':
            i += 1
            while i < n:
                if text[i] == "\\":
                    i += 2
                    continue
                if text[i] == '"':
                    break
                i += 1
        elif c == "(":
            depth += 1
        elif c == ")":
            depth -= 1
            if depth == 0:
                return i
        i += 1
    raise ValueError("record 声明的圆括号未闭合")


def split_components(text: str) -> list[str]:
    parts: list[str] = []
    depth = 0
    cur: list[str] = []
    for ch in text:
        if ch in "([{<":
            depth += 1
        elif ch in ")]}>":
            depth -= 1
        if ch == "," and depth == 0:
            parts.append("".join(cur).strip())
            cur = []
        else:
            cur.append(ch)
    if "".join(cur).strip():
        parts.append("".join(cur).strip())
    names: list[str] = []
    for part in parts:
        hit = re.search(r"([A-Za-z_][A-Za-z0-9_]*)\s*$", part)
        if not hit:
            raise ValueError(f"record 组件解析不到字段名：{part!r}")
        names.append(hit.group(1))
    return names


def record_components(schema_name: str) -> list[tuple[Path, list[str]]]:
    pattern = re.compile(rf"\brecord\s+{re.escape(schema_name)}\s*\(")
    hits: list[tuple[Path, list[str]]] = []
    for java in sorted(JAVA_ROOT.rglob("*.java")):
        source = java.read_text(encoding="utf-8")
        for match in pattern.finditer(source):
            open_index = source.find("(", match.start())
            close_index = matching_paren(source, open_index)
            components = split_components(source[open_index + 1 : close_index])
            hits.append((java, components))
    return hits


def main() -> int:
    try:
        contract_defaults, stats = collect_contract_defaults()
    except Exception as exc:  # noqa: BLE001 - 解析退化统一报退出码 2
        print(f"[FAIL] 请求体默认值契约解析退化：{exc}")
        return 2

    problems: list[str] = []
    resolved_evidence = 0
    equal_defaults = 0
    registry = REGISTRY
    contract_keys = set(contract_defaults)
    registry_keys = set(registry)

    # R1：契约与登记表双向一致
    for key in sorted(contract_keys - registry_keys):
        problems.append(f"{key[0]}.{key[1]}：契约声明了 default 而后端兜底登记表里没有对应条目")
    for key in sorted(registry_keys - contract_keys):
        problems.append(f"{key[0]}.{key[1]}：后端兜底登记表有条目而契约请求体里已没有该 default")

    # 先解析每个登记条目的后端证据，避免把单文件解析退化误报成多处不一致
    resolved: dict[tuple[str, str], tuple[object, str]] = {}
    try:
        for key in sorted(registry_keys):
            evidence = registry[key]
            path = ROOT / evidence["file"]
            if not path.exists():
                raise ValueError(f"{key[0]}.{key[1]} 的证据文件不存在：{evidence['file']}")
            source = path.read_text(encoding="utf-8")
            matches = list(re.finditer(evidence["pattern"], source, re.S))
            if len(matches) != 1:
                problems.append(
                    f"{key[0]}.{key[1]}：{path.name} 里的后端兜底表达式命中 {len(matches)} 次（期望 1 次）"
                )
                continue
            if "literal" in evidence:
                backend_value = evidence["literal"]
                expr_text = repr(backend_value)
            else:
                expr_text = matches[0].group("fallback")
                backend_value = resolve_java_fallback(expr_text, source, path.name)
            resolved_evidence += 1
            resolved[key] = (backend_value, f"{path.name}: {expr_text}")
    except Exception as exc:  # noqa: BLE001 - 不支持的后端兜底形状统一报退出码 2
        print(f"[FAIL] 请求体默认值后端证据解析退化：{exc}")
        return 2

    # R2 / R3：默认值相等 + DTO record 字段存在
    for key in sorted(contract_keys & registry_keys):
        if key not in resolved:
            continue
        contract_value = contract_defaults[key]
        backend_value, backend_expr = resolved[key]
        if not same_value(contract_value, backend_value):
            problems.append(
                f"{key[0]}.{key[1]}：契约 default={contract_value!r} 与后端兜底 {backend_expr} "
                f"解析出的 {backend_value!r} 不一致"
            )
        else:
            equal_defaults += 1

    default_schemas = sorted({schema for schema, _ in contract_keys})
    record_hits: dict[str, int] = {}
    try:
        for schema in default_schemas:
            hits = record_components(schema)
            record_hits[schema] = len(hits)
            if len(hits) != 1:
                problems.append(
                    f"{schema}：main 代码里同名 record 命中 {len(hits)} 次（期望 1 次）"
                )
                continue
            java, components = hits[0]
            for schema_key, field in sorted(k for k in registry_keys if k[0] == schema):
                if field not in components:
                    problems.append(
                        f"{schema}.{field}：{java.name} 的 {schema} record 组件里没有字段 {field}"
                    )
    except Exception as exc:  # noqa: BLE001 - record 解析退化统一报退出码 2
        print(f"[FAIL] 请求体默认值 DTO record 解析退化：{exc}")
        return 2

    if problems:
        print(f"[FAIL] 请求体字段默认值与后端兜底行为有 {len(problems)} 处不一致：")
        for problem in problems:
            print(f"  - {problem}")
        return 1

    distinct_files = len({entry["file"] for entry in registry.values()})
    records_found = sum(1 for count in record_hits.values() if count == 1)
    degraded = (
        stats["request_ops"] < MIN_REQUEST_OPS
        or stats["request_schemas"] < MIN_REQUEST_SCHEMAS
        or len(default_schemas) < MIN_DEFAULT_SCHEMAS
        or len(contract_keys) < MIN_DEFAULTS
        or resolved_evidence < MIN_EVIDENCE
        or distinct_files < MIN_FILES
        or records_found < MIN_RECORDS
    )
    if degraded:
        print(
            "[FAIL] 请求体默认值解析退化："
            f"请求体引用操作 {stats['request_ops']} 个（下限 {MIN_REQUEST_OPS}）、"
            f"唯一 schema {stats['request_schemas']} 个（下限 {MIN_REQUEST_SCHEMAS}）、"
            f"带默认值 schema {len(default_schemas)} 个（下限 {MIN_DEFAULT_SCHEMAS}）、"
            f"默认值字段 {len(contract_keys)} 个（下限 {MIN_DEFAULTS}）、"
            f"已解析证据 {resolved_evidence} 条（下限 {MIN_EVIDENCE}）、"
            f"证据文件 {distinct_files} 个（下限 {MIN_FILES}）、"
            f"DTO record {records_found} 个（下限 {MIN_RECORDS}）"
        )
        return 2

    print(
        "[OK] 契约请求体字段默认值与后端兜底行为一致："
        f"{len(contract_keys)} 个默认值 / {len(default_schemas)} 个 schema / "
        f"{equal_defaults} 条兜底一致 / {distinct_files} 个后端文件 / {records_found} 个 DTO record / "
        f"{stats['request_ops']} 个请求体操作"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
