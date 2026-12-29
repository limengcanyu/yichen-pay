#!/usr/bin/env python3
"""Java 读的每个配置键都必须在 yml 里有定义，默认值两侧一致，文档表要覆盖（ADR 0201）。

背景：配置守卫一直只做一个方向。`check_config_keys.py`（ADR 0143）要求「yml 的键有代码读」，
反向留白的理由是「`@Value` 都带默认值，测试会用 properties 覆盖」；ADR 0144 又只把**没写默认值**的
占位符纳入反向核对（那种缺键会让应用启动就崩）。`${yichen.x:默认值}` 这个形态于是完全豁免。

结果是 16 个键只有注解里有默认值、yml 里根本没有——其中 6 个已经被 `docs/operations.md` /
`docs/api.md` / `docs/state-machine.md` 当成可配置项写出来了（扣款重试阶梯、逾期宽限期、试用宽限、
悬置回查开关、结算差异闸门、运营总览人工窗口）。运维照着文档改 yml 时找不到那一行，只能凭记忆新增，
层级一写错（`billing.charge-retry-delays-days`）Spring 就静默忽略未知键——「改了配置没生效」没有任何
可见信号。

判定分六段：

  R1 定义：Java 里每个 `${yichen.*}` 键必须在 `application*.yml` 有叶子键。
  R2 默认值一致：yml 的值若是 `${ENV:v}`（含嵌套），取最内层 `v` 与注解默认值比较；纯字面量直接比。
     同一个键在多处注解里写了不同默认值也在此报红——那说明连代码内部都不是一个口径。
  R3 文档覆盖：`docs/operations.md` 的「配置参考」表必须列出每个 `yichen.*` 键。
  R4 文档取值：表里写的默认值必须等于 yml 的默认值。
  R5 表无死键：表里不得出现 yml 已不存在的键（删了配置项，文档还在教人配它）。
  R6 自证计数：yml 的 yichen 键 ≥ 85、注解键 ≥ 60、文档表行 ≥ 85（ADR 0165）。

只读脚本，不修改任何文件。CI 在 test job 里运行。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
RESOURCES = ROOT / "yichen-pay-app/src/main/resources"
JAVA_ROOTS = [ROOT / "yichen-pay-app/src/main", ROOT / "yichen-pay-core/src/main"]
DOC = ROOT / "docs/operations.md"

DOC_ROW = re.compile(r"^\|\s*`(yichen\.[A-Za-z0-9._-]+)`\s*\|\s*`([^`]*)`\s*\|")
EMPTY_MARK = "（空）"
REF_MARK = "（引用"

MIN_YML_KEYS = 85
MIN_JAVA_KEYS = 60
MIN_DOC_ROWS = 85


def yml_leaves() -> tuple[dict[str, str], int]:
    """返回 (叶子键 → 原始值) 与叶子总数。只认 `key: value`，跳过注释与列表项。"""
    leaves: dict[str, str] = {}
    for path in sorted(RESOURCES.glob("application*.yml")):
        stack: list[tuple[int, str]] = []
        for raw in path.read_text(encoding="utf-8").split("\n"):
            body = raw.strip()
            if not body or body.startswith("#") or body.startswith("- ") or ":" not in body:
                continue
            indent = len(raw) - len(raw.lstrip(" "))
            key, _, rest = body.partition(":")
            key = key.strip().strip("'\"")
            while stack and stack[-1][0] >= indent:
                stack.pop()
            stack.append((indent, key))
            if rest.strip():
                leaves[".".join(k for _, k in stack)] = rest.strip()
    return leaves, len(leaves)


def split_top_level(text: str) -> tuple[str, str | None]:
    """在顶层第一个 `:` 处切分；返回 (key, 默认值原文或 None)。"""
    depth = 0
    for i, ch in enumerate(text):
        if ch == "{":
            depth += 1
        elif ch == "}":
            depth -= 1
        elif ch == ":" and depth == 0:
            return text[:i], text[i + 1 :]
    return text, None


def effective_default(raw: str) -> str:
    """把 `${ENV:v}` / `${A:${B:v}}` 求成最内层字面量；非占位符按字面量返回。"""
    value = raw.strip().strip('"').strip("'")
    for _ in range(10):
        if not (value.startswith("${") and value.endswith("}")):
            return value
        _, default = split_top_level(value[2:-1])
        if default is None:
            return ""
        value = default.strip()
    return value


def placeholders(source: str) -> list[tuple[str, str]]:
    """扫源码里所有 `${...}`（支持嵌套），展开成 [(键, 有效默认值)]。"""
    hits: list[tuple[str, str]] = []
    i = 0
    while True:
        start = source.find("${", i)
        if start < 0:
            return hits
        depth = 0
        j = start + 1
        end = -1
        while j < len(source):
            if source.startswith("${", j):
                depth += 1
                j += 2
                continue
            if source[j] == "}":
                if depth == 0:
                    end = j
                    break
                depth -= 1
            j += 1
        if end < 0:
            return hits
        inner = source[start + 2 : end]
        key, default = split_top_level(inner)
        key = key.strip()
        if key:
            hits.append((key, effective_default(default) if default is not None else ""))
        # 嵌套占位符单独展开
        if default and "${" in default:
            hits.extend(placeholders(default))
        i = end + 1


def java_keys() -> dict[str, set[str]]:
    """返回 {键: {该键在注解里出现过的一组默认值}}，只看 yichen.* 前缀。"""
    found: dict[str, set[str]] = {}
    for root in JAVA_ROOTS:
        for path in sorted(root.rglob("*.java")):
            for key, default in placeholders(path.read_text(encoding="utf-8")):
                if key.startswith("yichen."):
                    found.setdefault(key, set()).add(default)
    return found


def doc_rows() -> dict[str, str]:
    rows: dict[str, str] = {}
    for line in DOC.read_text(encoding="utf-8").split("\n"):
        hit = DOC_ROW.match(line)
        if hit:
            rows[hit.group(1)] = hit.group(2).strip()
    return rows


def main() -> int:
    leaves, leaf_count = yml_leaves()
    yml_defaults = {k: effective_default(v) for k, v in leaves.items()}
    yml_yichen = {k: v for k, v in yml_defaults.items() if k.startswith("yichen.")}
    keys = java_keys()
    rows = doc_rows()

    problems: list[str] = []

    # R1 定义
    for key in sorted(keys):
        if key not in yml_defaults:
            problems.append(
                f"R1 {key} 只在注解里有默认值 {sorted(keys[key])}，application.yml 没有这个键："
                "运维按文档改 yml 找不到锚点，层级写错也不会报错"
            )

    # R2 默认值一致
    for key in sorted(keys):
        defaults = keys[key]
        if len(defaults) > 1:
            problems.append(f"R2 {key} 在注解里写了多个不同默认值 {sorted(defaults)}：代码内部就不是一个口径")
            continue
        if key not in yml_defaults:
            continue
        java_default = next(iter(defaults))
        yml_default = yml_defaults[key]
        if java_default != yml_default:
            problems.append(
                f"R2 {key} 的默认值两侧不一致：注解 {java_default!r} / yml {yml_default!r}"
            )

    # R3 文档覆盖
    for key in sorted(yml_yichen):
        if key not in rows:
            problems.append(
                f"R3 {key} 没有进 docs/operations.md 的「配置参考」表：运维不知道它存在、也不知道默认值"
            )

    # R4 文档取值
    for key, shown in sorted(rows.items()):
        if shown.startswith(REF_MARK):
            continue
        expected = "" if shown == EMPTY_MARK else shown
        if key in yml_defaults and expected != yml_defaults[key]:
            problems.append(
                f"R4 配置参考表里 {key} 写的是 {shown!r}，yml 的默认值是 {yml_defaults[key]!r}"
            )

    # R5 表无死键
    for key in sorted(rows):
        if key.startswith("yichen.") and key not in yml_defaults:
            problems.append(f"R5 配置参考表里的 {key} 在 application.yml 里已经不存在了：文档在教人配一个死键")

    # R6 自证计数
    if len(yml_yichen) < MIN_YML_KEYS:
        problems.append(f"R6 yml 只解析到 {len(yml_yichen)} 个 yichen 叶子键（下限 {MIN_YML_KEYS}）：解析器退化了")
    if len(keys) < MIN_JAVA_KEYS:
        problems.append(f"R6 只解析到 {len(keys)} 个注解键（下限 {MIN_JAVA_KEYS}）")
    if len(rows) < MIN_DOC_ROWS:
        problems.append(f"R6 配置参考表只解析到 {len(rows)} 行（下限 {MIN_DOC_ROWS}）")

    if problems:
        for p in problems:
            print(f"[FAIL] {p}")
        print(
            f"[FAIL] yml {len(yml_yichen)} 个 yichen 键（共 {leaf_count} 个叶子）/ 注解 {len(keys)} 个键 / "
            f"配置参考表 {len(rows)} 行（ADR 0201）"
        )
        return 1

    print(
        f"[OK] 配置键三方一致：yml {len(yml_yichen)} 个 yichen 键（共 {leaf_count} 个叶子）"
        f"都有代码读、注解默认值与 yml 默认值逐键相同；注解 {len(keys)} 个键全部在 yml 有定义；"
        f"配置参考表 {len(rows)} 行与 yml 双向咬合（ADR 0201）"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
