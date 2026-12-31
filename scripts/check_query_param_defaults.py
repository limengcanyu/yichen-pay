#!/usr/bin/env python3
"""契约 query 参数的默认值必须与后端 @RequestParam(defaultValue) 一致（ADR 0226）。

ADR 0159 的 `check_contract_query_params.py` 只守住 query 参数的**名字**与 `required`，
从没比对 `schema.default` 与后端 `@RequestParam(defaultValue = "...")`。两边各写一份默认值：
契约写 `default: 0`、后端写 `defaultValue = "0"`，任一单方面改动都不会让任何构建失败。

  * 契约把 `size` 默认值改成 50，后端仍是 20：SDK / 第三方按契约估算每页条数，实际每页只回 20 条；
  * 后端把 `limit` 默认值从 200 改成 100，契约仍承诺 200：调用方不传 `limit` 时拿到的不是文档说的数；
  * 后端有 `defaultValue` 而契约没写 `default`：接入方不知道可以不传，也不清楚不传会得到什么；
  * 契约写了 `default` 而后端没有默认值：不传即 400，契约却告诉调用方可省略。

判定：

  R1 契约 → 后端：契约里每个带 `schema.default` 的 query 参数，后端同操作同参数必须有
     `@RequestParam(defaultValue = "...")`，且两值相等；
  R2 后端 → 契约：后端每个带 `defaultValue` 的 query 参数，契约必须写 `schema.default` 且相等；
  R3 操作与参数存在性：契约 query 参数与后端 `@RequestParam` 集合双向一致（缺失即报，不静默跳过）；
  R4 自证下限（ADR 0165）：契约 query 参数 ≥ 100、带 query 参数的操作 ≥ 35、默认值配对 ≥ 35；
     解析退化 / 重复 operation 键 / 不支持的默认值类型 / 低于下限退出码 2，默认值不一致退出码 1。

只读脚本，不修改任何文件。第 69 个脚本 `check_query_param_defaults.py`，CI 在 console job 里运行
（与 ADR 0159 的 query 参数名守卫同 job）。
退出码：0 全部一致；1 存在不一致；2 解析退化。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

import yaml

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(Path(__file__).resolve().parent))

import check_contract_query_params as query_params  # noqa: E402

SPEC = ROOT / "docs/openapi.yaml"
JAVA_ROOT = ROOT / "yichen-pay-app/src/main/java"
METHODS = ("get", "post", "put", "patch", "delete")

MIN_PARAMS = 100
MIN_OPS = 35
MIN_DEFAULTS = 35
MISSING = object()

JAVA_DEFAULT = re.compile(r'defaultValue\s*=\s*"([^"]*)"')


def norm_scalar(value: object, where: str) -> str:
    if isinstance(value, bool):
        return "true" if value else "false"
    if isinstance(value, (int, float, str)):
        return str(value)
    raise ValueError(f"{where} 的默认值不是标量：{value!r}")


def contract_defaults() -> tuple[dict[tuple[str, str, str], str | None], set[tuple[str, str]]]:
    raw = yaml.safe_load(SPEC.read_text(encoding="utf-8"))
    if not isinstance(raw, dict) or not raw.get("paths"):
        raise ValueError("docs/openapi.yaml 解析不到 paths")
    out: dict[tuple[str, str, str], str | None] = {}
    ops: set[tuple[str, str]] = set()
    for path, item in raw["paths"].items():
        if not isinstance(item, dict):
            continue
        for method, op in item.items():
            if method not in METHODS or not isinstance(op, dict):
                continue
            qparams = [
                p for p in (op.get("parameters") or []) if isinstance(p, dict) and p.get("in") == "query"
            ]
            if not qparams:
                continue
            norm_path = query_params.norm_path(path)
            op_key = (method.upper(), norm_path)
            ops.add(op_key)
            for p in qparams:
                name = p.get("name")
                if not name:
                    raise ValueError(f"{method.upper()} {path} 的 query 参数缺少 name")
                schema = p.get("schema") or {}
                if not isinstance(schema, dict):
                    raise ValueError(f"{method.upper()} {path} {name} 的 schema 不是对象")
                raw_default = schema.get("default", MISSING)
                value = None
                if raw_default is not MISSING:
                    value = norm_scalar(raw_default, f"契约 {method.upper()} {path} {name}")
                key = (op_key[0], norm_path, name)
                if key in out:
                    raise ValueError(f"契约里 query 参数重复：{key}")
                out[key] = value
    return out, ops


def backend_defaults() -> dict[tuple[str, str, str], str | None]:
    out: dict[tuple[str, str, str], str | None] = {}
    for java in JAVA_ROOT.rglob("*.java"):
        src = java.read_text(encoding="utf-8")
        prefix_hit = re.search(r'@RequestMapping\("([^"]*)"\)', src)
        prefix = prefix_hit.group(1) if prefix_hit else ""
        pattern = re.compile(
            r"@(Get|Post|Put|Delete|Patch)Mapping\s*(?:\(([^)]*)\))?(.*?)\{", re.S
        )
        for m in pattern.finditer(src):
            method = m.group(1).upper()
            args = m.group(2) or ""
            sub_hit = re.search(r'"([^"]*)"', args)
            sub = sub_hit.group(1) if sub_hit else ""
            signature = m.group(3)
            norm_path = query_params.norm_path(prefix + sub or "/")
            for rm in query_params.REQUEST_PARAM.finditer(signature):
                cursor = rm.end()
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
                    skip = query_params.TRAILING_ANNO.match(rest)
                    if not skip:
                        break
                    rest = rest[skip.end() :]
                type_var = query_params.TYPE_AND_VAR.match(rest)
                if not type_var:
                    continue
                var = type_var.group(2)
                name = query_params.request_param_name(attrs, var)
                dm = JAVA_DEFAULT.search(attrs)
                value = dm.group(1) if dm else None
                key = (method, norm_path, name)
                if key in out:
                    raise ValueError(f"后端里 query 参数重复：{key}（{java.name}）")
                out[key] = value
    return out


def main() -> int:
    try:
        c_defaults, ops = contract_defaults()
        j_defaults = backend_defaults()
    except Exception as exc:  # noqa: BLE001 - 解析退化统一报退出码 2
        print(f"[FAIL] query 参数默认值来源解析退化：{exc}")
        return 2

    problems: list[str] = []
    matched_defaults = 0
    total_params = len(set(c_defaults) | set(j_defaults))
    for key in sorted(set(c_defaults) | set(j_defaults)):
        op_name = f"{key[0]} {key[1]} {key[2]}"
        if key not in c_defaults:
            problems.append(f"{op_name}：后端有 @RequestParam 而契约没有该 query 参数")
            continue
        if key not in j_defaults:
            problems.append(f"{op_name}：契约有 query 参数而后端没有 @RequestParam")
            continue
        c_val = c_defaults[key]
        j_val = j_defaults[key]
        if c_val is None and j_val is None:
            continue
        if c_val is None:
            problems.append(
                f"{op_name}：后端 defaultValue=\"{j_val}\" 而契约没写 schema.default"
            )
        elif j_val is None:
            problems.append(
                f"{op_name}：契约 default={c_val} 而后端没有 @RequestParam(defaultValue)"
            )
        elif c_val != j_val:
            problems.append(
                f"{op_name}：契约 default={c_val} 与后端 defaultValue=\"{j_val}\" 不一致"
            )
        else:
            matched_defaults += 1

    if problems:
        print(f"[FAIL] 契约 query 参数默认值与后端 @RequestParam(defaultValue) 有 {len(problems)} 处不一致：")
        for problem in problems:
            print(f"  - {problem}")
        return 1

    if total_params < MIN_PARAMS or len(ops) < MIN_OPS or matched_defaults < MIN_DEFAULTS:
        print(
            "[FAIL] query 参数默认值解析退化："
            f"参数 {total_params} 个（下限 {MIN_PARAMS}）、操作 {len(ops)} 个（下限 {MIN_OPS}）、"
            f"默认值配对 {matched_defaults} 处（下限 {MIN_DEFAULTS}）"
        )
        return 2

    print(
        "[OK] 契约 query 参数默认值与后端 @RequestParam(defaultValue) 一致："
        f"{total_params} 个参数 / {len(ops)} 个操作 / {matched_defaults} 处默认值"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
