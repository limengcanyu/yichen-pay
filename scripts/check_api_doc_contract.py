#!/usr/bin/env python3
"""校验 docs/api.md 的端点表格与 OpenAPI 契约双向一致（ADR 0181）。

`docs/api.md` 是文档站的「API 参考」，被 M113 手工对齐过一次（当时修掉 46 处与契约不符）。
但它是**手抄**契约的副本，`mkdocs build --strict` 只检查链接与导航，不检查表格里的内容：

  * 方法或路径写错一个字母，读者照文档调试会打到不存在的端点（404），而文档站照样构建成功；
  * 路径里多写一个 query 键（`?foo=...`），契约没这个参数，Spring 会静默丢弃并回落默认值，
    读者以为筛选生效了、结果永远是全量；
  * 契约新增一个开放 API 而忘了补文档，读者永远不知道有这个端点；
  * 路径变量名改了，文档里的 `{orderNo}` 还停在旧名，复制粘贴即 404。

判定分四段：

  R1 文档 → 契约：每行的「方法 + 归一化路径（`{xxx}` 抹成 `{}`）」必须命中契约；
  R2 契约 → 文档：契约里**开放 API**（非 `/api/console/` 前缀）的每个操作都必须在文档里出现。
     控制台端点不强制：api.md 是对外 API 参考，控制台是内部 UI，只列一部分作索引（现状 104 个里列 37 个）；
  R3 query 键：文档路径里写的 query 键必须落在契约该操作的 query 参数里（文档可以省略分页参数，
     不能凭空造名字）；
  R4 路径变量名：归一化后命中，说明位置对齐了；这一步再比 `{var}` 的**名字序列**——
     契约改名为 `{orderNo}` 而文档还写 `{id}`，两者归一化相同、照文档调用即 404。

另有一条格式守卫（防空真，ADR 0165）：表格里凡是「第二列以 / 开头」的行，方法列必须是五种方法与之一，
否则报「这一行没被解析到」——格式漂移不该让脚本安静地少读几行。

只读脚本，不修改任何文件。CI 在 docs job 里运行。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

import yaml

ROOT = Path(__file__).resolve().parent.parent
SPEC = ROOT / "docs/openapi.yaml"
DOC = ROOT / "docs/api.md"

METHODS = ("GET", "POST", "PUT", "DELETE", "PATCH")
CONSOLE_PREFIX = "/api/console/"

# 解析退化的下限：读到的行数太少说明表格格式变了或契约读空，不许以 [OK] 退出。
MIN_DOC_ROWS = 60
MIN_OPEN_OPS = 30
MIN_SPEC_OPS = 120

ROW = re.compile(r"^\|\s*(.+?)\s*\|\s*(.+?)\s*\|", re.M)
VAR = re.compile(r"\{([A-Za-z0-9_]+)\}")


def norm(path: str) -> str:
    """把 `{xxx}` 抹成 `{}`：位置对了才谈得上比名字（同 ADR 0147 的归一化）。"""
    return VAR.sub("{}", path)


def contract_ops() -> dict[tuple[str, str], tuple[str, dict[str, object]]]:
    """键是（方法, 归一化路径），值是（契约原始路径, 该操作的 query 参数与变量）。

    用归一化路径当键，是为了让 R4 有真值：精确按字面匹配时，变量名一变 R1 就先报「没有这个操作」，
    R4 永远不会被触发，就成了一条永真的判定。
    """
    spec = yaml.safe_load(SPEC.read_text(encoding="utf-8"))
    components = spec.get("components") or {}
    shared = components.get("parameters") or {}
    ops: dict[tuple[str, str], tuple[str, dict[str, object]]] = {}
    for path, item in (spec.get("paths") or {}).items():
        for method in METHODS:
            op = item.get(method.lower())
            if not isinstance(op, dict):
                continue
            query: set[str] = set()
            for param in op.get("parameters") or []:
                if isinstance(param, dict) and "$ref" in param:
                    name = param["$ref"].split("/")[-1]
                    param = shared.get(name) or {}
                if isinstance(param, dict) and param.get("in") == "query":
                    query.add(str(param.get("name")))
            key = (method, norm(path))
            if key in ops:
                raise SystemExit(f"契约里两个路径归一化后相同：{ops[key][0]} 与 {path}")
            ops[key] = (path, {"query": query, "vars": VAR.findall(path)})
    return ops


def doc_rows(text: str) -> tuple[list[tuple[str, str, str]], list[tuple[str, str]]]:
    rows: list[tuple[str, str, str]] = []
    malformed: list[tuple[str, str]] = []
    for m in ROW.finditer(text):
        first = m.group(1).strip()
        second = m.group(2).strip()
        target = second.strip("`").strip()
        if not target.startswith("/"):
            continue
        method = first.strip("`").strip().upper()
        if method not in METHODS:
            malformed.append((first, second))
            continue
        rows.append((method, target.split("?")[0], target))
    return rows, malformed


def main() -> int:
    ops = contract_ops()
    if len(ops) < MIN_SPEC_OPS:
        print(f"[FAIL] 契约只解析出 {len(ops)} 个操作，少于 {MIN_SPEC_OPS}，脚本读错了结构")
        return 2

    rows, malformed = doc_rows(DOC.read_text(encoding="utf-8"))
    if len(rows) < MIN_DOC_ROWS:
        print(f"[FAIL] docs/api.md 只解析出 {len(rows)} 行端点，少于 {MIN_DOC_ROWS}，脚本读错了结构")
        return 2

    problems: list[str] = []
    for first, second in malformed:
        problems.append(
            f"docs/api.md 的表格行「{first} | {second}」第二列是路径，但方法列不是五种方法与之一："
            "这一行没被解析到（ADR 0181）"
        )

    doc_ops: set[tuple[str, str]] = set()
    for method, path, raw in rows:
        key = (method, path)
        doc_ops.add(key)
        hit = ops.get((method, norm(path)))
        if hit is None:
            problems.append(f"docs/api.md 写的 {method} {raw} 在契约里没有这个操作（ADR 0181）")
            continue
        contract_path, op = hit
        _, _, query = raw.partition("?")
        if query:
            keys = [part.split("=")[0].strip() for part in query.split("&") if part.strip()]
            stray = sorted(set(keys) - set(op["query"]))
            if stray:
                problems.append(
                    f"docs/api.md 的 {method} {path} 写了契约没有的 query 键 {stray}"
                    f"（契约查询参数：{sorted(op['query'])}）：Spring 会静默丢弃（ADR 0181）"
                )
        if VAR.findall(path) != op["vars"]:
            problems.append(
                f"docs/api.md 的 {method} {path} 路径变量是 {VAR.findall(path)}，"
                f"契约是 {contract_path} 的 {op['vars']}：改名后照文档调用即 404（ADR 0181）"
            )

    open_ops = {key for key in ops if not key[1].startswith(CONSOLE_PREFIX)}
    if len(open_ops) < MIN_OPEN_OPS:
        print(f"[FAIL] 契约里开放 API 只有 {len(open_ops)} 个，少于 {MIN_OPEN_OPS}，脚本读错了结构")
        return 2
    doc_norm = {(method, norm(path)) for method, path in doc_ops}
    for method, path in sorted(open_ops - doc_norm):
        problems.append(
            f"契约里的开放 API {method} {ops[(method, path)][0]} 没有出现在 docs/api.md："
            "读者不知道有这个端点（ADR 0181）"
        )

    if problems:
        for p in problems:
            print(f"[FAIL] {p}")
        print(f"\n共 {len(problems)} 处缺口")
        return 1

    console_rows = len({key for key in doc_ops if key[1].startswith(CONSOLE_PREFIX)})
    print(
        f"[OK] docs/api.md {len(rows)} 行端点全部命中契约："
        f"契约 {len(ops)} 个操作里开放 API {len(open_ops)} 个全覆盖，"
        f"控制台 {console_rows} 个按索引列出（不强制全列）；"
        f"query 键均为契约参数子集，路径变量序列逐行一致"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
