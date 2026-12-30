#!/usr/bin/env python3
"""README 的模块依赖表必须与 Maven 模块实际依赖一致（ADR 0220）。

README「## 模块」表列着五个模块与各自的依赖，是新人理解「谁依赖谁」的第一张图；
根 `pom.xml` 的 `<modules>` 与各模块 `pom.xml` 的内依赖是另一份独立事实。
表写错了不会让任何构建失败：实际编译依赖已经由 Maven 解决，README 只是把人带偏。

首跑抓到的既有漂移：

  - `yichen-pay-app` 行写「依赖 core」，实际 `pom.xml` 直接依赖 core、ledger、adapter-stripe；
  - README 没写 ledger 与 adapter-stripe，读者会以为 app 只依赖 core，改分层时按错图评估影响面。

判定四段：

  R1 模块集合：根 `pom.xml` 的 `<modules>` 与 README「## 模块」表第一列集合双向一致，
     每个模块恰好一行；
  R2 依赖声明：表里「依赖」列的每个 token 必须是已知模块（全名或去掉 `yichen-pay-` 前缀的简称），
     且该模块 `pom.xml` 确实直接依赖它（只算 groupId 为 `io.github.rock`、非 test scope 的依赖）；
  R3 反向覆盖：每个模块 `pom.xml` 里的每条内依赖都必须在 README 该行「依赖」列里出现；
  R4 自证下限（ADR 0165）：reactor 模块 ≥ 5、README 表行 ≥ 5、内依赖边 ≥ 4；根 pom 或表解析为
     空直接退出码 2，业务不一致退出码 1；全部一致但数量低于下限退出码 2。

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

NS = {"m": "http://maven.apache.org/POM/4.0.0"}
GROUP_ID = "io.github.rock"

MIN_MODULES = 5
MIN_EDGES = 4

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


def readme_rows() -> list[tuple[str, str, str]]:
    lines = read(README).splitlines()
    start = next((i for i, line in enumerate(lines) if line.strip() == "## 模块"), None)
    if start is None:
        print("[FAIL] README.md 缺少「## 模块」小节")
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
    rows = readme_rows()
    if not modules or not rows:
        print(
            f"[FAIL] 解析退化：根 pom 模块数 {len(modules)}、README 模块表行数 {len(rows)}"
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

    # R1 模块集合双向 + 行唯一
    table: dict[str, list[str]] = {}
    for name, _, deps_cell in rows:
        table.setdefault(name, []).append(deps_cell)
    for name, cells in sorted(table.items()):
        if len(cells) > 1:
            problems.append(f"R1 README 模块表里 `{name}` 出现 {len(cells)} 行，应恰好一行")
        if name not in set(modules):
            problems.append(f"R1 README 模块表里的 `{name}` 不在根 pom 的 <modules> 中")
    for module in modules:
        if module not in table:
            problems.append(f"R1 根 pom 的模块 `{module}` 没有出现在 README「## 模块」表里")

    # R2 表 → 实际依赖；R3 实际依赖 → 表
    declared_edges = 0
    for name, cells in sorted(table.items()):
        if name not in actual or not cells:
            continue
        tokens = parse_tokens(cells[0])
        declared: set[str] = set()
        for token in tokens:
            target = canonical(token, set(modules))
            if target is None:
                problems.append(
                    f"R2 README 模块 `{name}` 的依赖 token `{token}` 不是已知模块"
                    f"（可用全名或去掉 `yichen-pay-` 前缀的简称）"
                )
                continue
            declared.add(target)
            if target not in actual[name]:
                problems.append(
                    f"R2 README 模块 `{name}` 声明依赖 `{target}`，但它的 pom.xml 里没有这条直接依赖"
                )
        declared_edges += len(declared)
        for dep in sorted(actual[name]):
            if dep not in declared:
                problems.append(
                    f"R3 模块 `{name}` 的 pom.xml 直接依赖 `{dep}`，README 该行「依赖」列没有写出来"
                )

    if problems:
        print(f"[FAIL] README 模块依赖表与 Maven 模块实际依赖有 {len(problems)} 处不一致：")
        for problem in problems:
            print(f"  - {problem}")
        return 1

    edges = sum(len(deps) for deps in actual.values())
    if len(modules) < MIN_MODULES or len(rows) < MIN_MODULES or edges < MIN_EDGES:
        print(
            f"[FAIL] 自证下限失败：模块 {len(modules)}（下限 {MIN_MODULES}）、"
            f"表行 {len(rows)}（下限 {MIN_MODULES}）、内依赖边 {edges}（下限 {MIN_EDGES}）"
        )
        return 2

    print(
        "[OK] README 模块依赖表与 Maven 模块实际依赖一致："
        f"{len(modules)} 个模块 / {len(rows)} 行；内依赖边 {edges} 条（表内声明 {declared_edges} 条）"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())