#!/usr/bin/env python3
"""现行文档里声称的验证测试类必须真实存在（ADR 0250）。

`docs/security-audit.md`、`docs/operations.md`、`docs/api.md`、`CONTRIBUTING.md` 等现行文档
常用反引号点名某个测试类（如 `ConsoleSessionSecurityIntegrationTest`、`OpenApiContractTest`）
作为修复或契约的验证证据。测试类随重构改名、拆分或删除后，文档仍把旧名字当作「已经验证」，
CI 全绿、读文档的人却找不到那个类，也无法从名字回溯真正的覆盖点。

判定三件事：

  R1 引用存在：现行文档里反引号包住的 Java 测试类名（`XxxTest` / `XxxIT`）必须在任意 Maven
     模块的 `src/test/java/**/*.java` 中有同名文件；
  R2 扫描自证：测试类文件数必须 ≥ 100（防止扫描根路径写错后把「找不到测试」误判成没有引用）；
  R3 自证下限（ADR 0165）：扫描文档 ≥ 6 篇、引用 ≥ 8 处、唯一测试类 ≥ 8 个；任一低于下限、
     文件读取失败或解析退化为 0 时退出码 2；引用缺失退出码 1。

范围只含现行文档：`README.md`（剔除 `## Roadmap` 到下一个 `## ` 之间的历史路线图）、
`CONTRIBUTING.md`、`SECURITY.md` 与 `docs/*.md`。`docs/adr/**`、`AGENTS.md`、`CHANGELOG.md`
是历史叙述，不纳入——ADR 快照里的旧测试名不应逼着后人改历史。

只读脚本，不修改任何文件。CI 在 docs job 里运行。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
DOCS = [ROOT / "README.md", ROOT / "CONTRIBUTING.md", ROOT / "SECURITY.md", *sorted((ROOT / "docs").glob("*.md"))]

TEST_REF = re.compile(r"`([A-Z][A-Za-z0-9]*(?:Test|[a-z]IT))`")
ROADMAP = re.compile(r"^## Roadmap\b.*?(?=^## )", re.MULTILINE | re.DOTALL)

MIN_DOCS = 6
MIN_REFS = 8
MIN_UNIQUE_TESTS = 8
MIN_TEST_CLASSES = 100


def strip_roadmap(text: str) -> str:
    return ROADMAP.sub("", text, count=1)


def collect_refs() -> tuple[list[tuple[str, int, str]], int, list[str]]:
    diffs: list[tuple[str, int, str]] = []
    scanned = 0
    problems: list[str] = []
    for path in DOCS:
        if not path.is_file():
            continue
        try:
            text = path.read_text(encoding="utf-8")
        except OSError as exc:
            problems.append(f"R1 读不到 {path.relative_to(ROOT)}：{exc}")
            continue
        scanned += 1
        if path.name == "README.md":
            text = strip_roadmap(text)
        for lineno, line in enumerate(text.splitlines(), 1):
            for name in TEST_REF.findall(line):
                diffs.append((str(path.relative_to(ROOT)), lineno, name))
    return diffs, scanned, problems


def test_classes() -> set[str]:
    found: set[str] = set()
    for root in ROOT.glob("*/src/test/java"):
        for path in root.rglob("*.java"):
            found.add(path.stem)
    return found


def main() -> int:
    refs, scanned, parse_problems = collect_refs()
    classes = test_classes()
    unique = {name for _, _, name in refs}

    if len(classes) < MIN_TEST_CLASSES:
        parse_problems.append(
            f"R2 只扫描到 {len(classes)} 个 src/test 测试类（下限 {MIN_TEST_CLASSES}）：测试根路径解析退化"
        )
    if scanned < MIN_DOCS:
        parse_problems.append(f"R3 只扫描到 {scanned} 篇现行文档（下限 {MIN_DOCS}）")
    if len(refs) < MIN_REFS:
        parse_problems.append(f"R3 只解析到 {len(refs)} 处测试类引用（下限 {MIN_REFS}）")
    if len(unique) < MIN_UNIQUE_TESTS:
        parse_problems.append(f"R3 只解析到 {len(unique)} 个唯一测试类（下限 {MIN_UNIQUE_TESTS}）")

    problems: list[str] = []
    for doc_file, lineno, name in refs:
        if name not in classes:
            problems.append(
                f"R1 {doc_file}:{lineno} 引用 {name}，但 src/test/java 下没有同名 .java："
                "测试改名 / 拆分 / 删除后，文档仍把它当作验证证据"
            )

    if parse_problems:
        for p in parse_problems:
            print(f"[FAIL] {p}")
        print(
            f"[FAIL] 现行文档测试类引用守卫无法完成（扫描 {scanned} 篇 / 引用 {len(refs)} 处 / "
            f"唯一 {len(unique)} 个 / 测试类 {len(classes)} 个，ADR 0250）"
        )
        return 2

    if problems:
        for p in problems:
            print(f"[FAIL] {p}")
        print(
            f"[FAIL] 现行文档测试类引用守卫发现 {len(problems)} 处缺失（引用 {len(refs)} 处，ADR 0250）"
        )
        return 1

    print(
        f"[OK] 现行文档里引用的验证测试类全部存在：扫描 {scanned} 篇（README 不含 Roadmap）/ "
        f"引用 {len(refs)} 处 / {len(unique)} 个唯一测试类；全部命中 src/test 同名 .java，"
        f"测试类 {len(classes)} 个（ADR 0250）"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
