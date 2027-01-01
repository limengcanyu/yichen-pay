#!/usr/bin/env python3
"""README 与文档站首页的模块表必须与 Maven 模块实际依赖一致（ADR 0220 / ADR 0244）。

README「## 模块」与 `docs/index.md`「## 模块」各有一张模块表，列着五个模块的职责与依赖，
是新人理解「谁依赖谁」的第一张图；根 `pom.xml` 的 `<modules>` 与各模块 `pom.xml` 的内依赖
是另一份独立事实。表写错了不会让任何构建失败：实际编译依赖已经由 Maven 解决，文档只是把人
带偏。

M172（ADR 0220）首跑抓到的既有漂移：

  - `yichen-pay-app` 行写「依赖 core」，实际 `pom.xml` 直接依赖 core、ledger、adapter-stripe；
  - README 没写 ledger 与 adapter-stripe，读者会以为 app 只依赖 core，改分层时按错图评估影响面。

M196（ADR 0244）扩展时发现文档站首页 `docs/index.md` 也有一张模块表，且 `yichen-pay-app`
行的依赖仍停在 `core`（M172 只修了 README），两张表还在各自手抄「职责」列。

判定五段：

  R1 模块集合：根 `pom.xml` 的 `<modules>` 与 README / `docs/index.md` 两张「## 模块」表的
     第一列分别双向一致，每个模块在每张表里恰好一行；
  R2 依赖声明：两张表里「依赖」列的每个 token 必须是已知模块（全名或去掉 `yichen-pay-` 前缀的
     简称），且该模块 `pom.xml` 确实直接依赖它（只算 groupId 为 `io.github.rock`、非 test scope
     的依赖）；
  R3 反向覆盖：每个模块 `pom.xml` 里的每条内依赖都必须在两张表各自该行「依赖」列里出现；
  R4 职责一致：两张表同一模块的「职责」列不能为空且必须逐字一致（同一份第二事实的两份拷贝）；
  R5 自证下限（ADR 0165）：reactor 模块 ≥ 5、两张表各 ≥ 5 行、内依赖边 ≥ 4、职责配对 ≥ 5；
     缺文件 / 根 pom 或任一表解析为空 / 低于下限退出码 2，业务不一致退出码 1。

只读脚本，不修改任何文件。第 63 个脚本 `check_module_dependencies.py`，CI 在 docs job 里运行。
退出码：0 全部一致；1 存在不一致；2 解析退化。
"""

from __future__ import annotations

import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
POM = ROOT / "pom.xml"
README = ROOT / "README.md"
INDEX = ROOT / "docs/index.md"

NS = {"m": "http://maven.apache.org/POM/4.0.0"}
GROUP_ID = "io.github.rock"

MIN_MODULES = 5
MIN_EDGES = 4
MIN_RESPONSIBILITIES = 5

TABLE_ROW = re.compile(r"^\|\s*`([^`]+)`\s*\|\s*(.*?)\s*\|\s*(.*?)\s*\|\s*$")
TOKEN_SPLIT = re.compile(r"[、,，/;；\s]+")


def read(path: Path) -> str:
    if not path.exists():
        print(f"[FAIL] 缺少文件：{path.relative_to(ROOT)}")
        raise SystemExit(2)
    return path.read_text(encoding="utf-8")


def root_modules() -> list[str]:
    root = ET.parse(POM).getroot()
    return [str(node.text).strip() for node in root.findall("./m:modules/m:module", NS)]


def internal_deps(module: str) -> set[str]:
    path = ROOT / module / "pom.xml"
    if not path.exists():
        print(f"[FAIL] 模块 {module} 缺少 pom.xml，无法核对依赖")
        raise SystemExit(2)
    root = ET.parse(path).getroot()
    deps: set[str] = set()
    for dep in root.findall("./m:dependencies/m:dependency", NS):
        group = (dep.findtext("m:groupId", default="", namespaces=NS) or "").strip()
        scope = (dep.findtext("m:scope", default="compile", namespaces=NS) or "compile").strip()
        artifact = (dep.findtext("m:artifactId", default="", namespaces=NS) or "").strip()
        if group == GROUP_ID and scope != "test" and artifact:
            deps.add(artifact)
    return deps


def module_rows(path: Path, label: str) -> list[tuple[str, str, str]]:
    lines = read(path).splitlines()
    start = next((i for i, line in enumerate(lines) if line.strip() == "## 模块"), None)
    if start is None:
        print(f"[FAIL] {label} 缺少「## 模块」小节")
        raise SystemExit(2)
    rows: list[tuple[str, str, str]] = []
    for line in lines[start + 1 :]:
        if line.startswith("## "):
            break
        match = TABLE_ROW.match(line)
        if match:
            rows.append((match.group(1).strip(), match.group(2).strip(), match.group(3).strip()))
    return rows


def parse_tokens(cell: str) -> list[str]:
    text = cell.strip().strip("`").strip()
    if not text or text in ("无", "—", "-"):
        return []
    return [token.strip().strip("`") for token in TOKEN_SPLIT.split(text) if token.strip().strip("`")]


def canonical(token: str, known: set[str]) -> str | None:
    if token in known:
        return token
    full = f"yichen-pay-{token}"
    if full in known:
        return full
    return None


def main() -> int:
    modules = root_modules()
    raw_tables = {
        "README.md": module_rows(README, "README.md"),
        "docs/index.md": module_rows(INDEX, "docs/index.md"),
    }
    if not modules or any(not rows for rows in raw_tables.values()):
        counts = "、".join(f"{label} {len(rows)} 行" for label, rows in raw_tables.items())
        print(
            f"[FAIL] 解析退化：根 pom 模块数 {len(modules)}、{counts}"
            "（不能把读空当成一致）"
        )
        return 2

    actual: dict[str, set[str]] = {}
    for module in modules:
        actual[module] = internal_deps(module)
        unknown = actual[module] - set(modules)
        if unknown:
            print(f"[FAIL] 模块 {module} 依赖了 reactor 之外的内模块：{sorted(unknown)}")
            return 2

    problems: list[str] = []

    # R1 模块集合双向 + 行唯一（两张表各自核对）
    parsed: dict[str, dict[str, tuple[str, str]]] = {}
    for label, rows in raw_tables.items():
        grouped: dict[str, list[tuple[str, str]]] = {}
        for name, responsibility, deps_cell in rows:
            grouped.setdefault(name, []).append((responsibility, deps_cell))
        table: dict[str, tuple[str, str]] = {}
        for name, entries in sorted(grouped.items()):
            if len(entries) > 1:
                problems.append(f"R1 {label} 模块表里 `{name}` 出现 {len(entries)} 行，应恰好一行")
            table[name] = entries[0]
            if name not in set(modules):
                problems.append(f"R1 {label} 模块表里的 `{name}` 不在根 pom 的 <modules> 中")
        for module in modules:
            if module not in table:
                problems.append(f"R1 根 pom 的模块 `{module}` 没有出现在 {label}「## 模块」表里")
        parsed[label] = table

    # R2 两张表各自 → 实际依赖；R3 实际依赖 → 两张表各自覆盖
    declared_edges = {label: 0 for label in raw_tables}
    for label, table in parsed.items():
        for name, (_, deps_cell) in sorted(table.items()):
            if name not in actual:
                continue
            tokens = parse_tokens(deps_cell)
            declared: set[str] = set()
            for token in tokens:
                target = canonical(token, set(modules))
                if target is None:
                    problems.append(
                        f"R2 {label} 模块 `{name}` 的依赖 token `{token}` 不是已知模块"
                        f"（可用全名或去掉 `yichen-pay-` 前缀的简称）"
                    )
                    continue
                declared.add(target)
                if target not in actual[name]:
                    problems.append(
                        f"R2 {label} 模块 `{name}` 声明依赖 `{target}`，"
                        "但它的 pom.xml 里没有这条直接依赖"
                    )
            declared_edges[label] += len(declared)
            for dep in sorted(actual[name]):
                if dep not in declared:
                    problems.append(
                        f"R3 模块 `{name}` 的 pom.xml 直接依赖 `{dep}`，"
                        f"{label} 该行「依赖」列没有写出来"
                    )

    # R4 两张表「职责」列同源且非空
    readme_table = parsed["README.md"]
    index_table = parsed["docs/index.md"]
    responsibility_pairs = 0
    for module in modules:
        if module not in readme_table or module not in index_table:
            continue
        readme_resp = readme_table[module][0].strip()
        index_resp = index_table[module][0].strip()
        if not readme_resp or not index_resp:
            problems.append(f"R4 模块 `{module}` 的「职责」列在 README 或 docs/index.md 为空")
            continue
        responsibility_pairs += 1
        if readme_resp != index_resp:
            problems.append(
                f"R4 模块 `{module}` 的「职责」在两份文档不一致："
                f"README 为 `{readme_resp}`，docs/index.md 为 `{index_resp}`"
            )

    if problems:
        print(f"[FAIL] 模块表与 Maven 模块实际依赖有 {len(problems)} 处不一致：")
        for problem in problems:
            print(f"  - {problem}")
        return 1

    edges = sum(len(deps) for deps in actual.values())
    if (
        len(modules) < MIN_MODULES
        or edges < MIN_EDGES
        or responsibility_pairs < MIN_RESPONSIBILITIES
        or any(len(rows) < MIN_MODULES for rows in raw_tables.values())
    ):
        counts = "、".join(f"{label} {len(rows)} 行" for label, rows in raw_tables.items())
        print(
            f"[FAIL] 自证下限失败：模块 {len(modules)}（下限 {MIN_MODULES}）、"
            f"{counts}（下限 {MIN_MODULES}）、内依赖边 {edges}（下限 {MIN_EDGES}）、"
            f"职责配对 {responsibility_pairs}（下限 {MIN_RESPONSIBILITIES}）"
        )
        return 2

    declared_summary = " / ".join(
        f"{label} {count}" for label, count in declared_edges.items()
    )
    print(
        "[OK] README 与 docs/index.md 模块表均与 Maven 模块实际依赖一致："
        f"{len(modules)} 个模块 / README {len(raw_tables['README.md'])} 行 / "
        f"docs/index.md {len(raw_tables['docs/index.md'])} 行；"
        f"内依赖边 {edges} 条（表内声明 {declared_summary} 条） / "
        f"职责一致 {responsibility_pairs} 条"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
