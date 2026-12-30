#!/usr/bin/env python3
"""文档声明的基础工具链版本必须与仓库真实配置一致（ADR 0219）。

README、quickstart、code-style 里手写着「`./mvnw` 固定 X」「JDK N」「JRE N」这类
环境声明，它们与仓库里的真实配置是两份独立事实，写错不会让任何构建失败：

  - Maven Wrapper 已从 3.9.9 升级到 3.10.3（M59 依赖升级），三份文档仍写「固定 3.9.9」；
  - `pom.xml` 的 `<java.version>`、`Dockerfile` 的两阶段基镜像、CI 的 `setup-java`
    各自写着一个 JDK 主版本，文档也写一份，改了一边另一边不会红；
  - 控制台构建由 `frontend-maven-plugin` 下载固定 Node（`v22.23.2`），CI 的 console job
    另写 `node-version: '22'`，主版本漂了本地构建与 CI 就会跑在不同 Node 上。

判定四段：

  R1 Maven Wrapper：`.mvn/wrapper/maven-wrapper.properties` 的 `distributionUrl`
     解析出的版本，必须等于文档里「`./mvnw` / Maven Wrapper ... 固定 X」声明的 X；
  R2 JDK 基线：根 `pom.xml` 的 `<java.version>`、`Dockerfile` 构建阶段与运行阶段的
     temurin 主版本、CI `setup-java` 的 `java-version` 两侧一致；文档里每处
     「JDK N」必须等于它，README 的「JRE N 运行」必须等于运行镜像主版本；
  R3 Node 基线：`yichen-pay-app/pom.xml` 的 `<nodeVersion>` 主版本必须等于 CI
     `node-version`（console job 直接跑 npm 脚本，与插件下载的 Node 不能分叉）；
  R4 自证下限（ADR 0165）：Wrapper 文档声明 ≥ 3 处、JDK 文档声明 ≥ 3 处、JRE 文档
     声明 ≥ 1 处；任何一处源配置解析不到或文档声明数低于下限退出码 2，业务不一致退出码 1。

只读脚本，不修改任何文件。第 62 个脚本 `check_toolchain_versions.py`，CI 在 docs job 里运行。
退出码：0 全部一致；1 存在不一致；2 解析退化。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
WRAPPER = ROOT / ".mvn" / "wrapper" / "maven-wrapper.properties"
POM = ROOT / "pom.xml"
APP_POM = ROOT / "yichen-pay-app" / "pom.xml"
DOCKERFILE = ROOT / "Dockerfile"
CI = ROOT / ".github" / "workflows" / "ci.yml"

# 只扫面向使用者的文档；docs/adr 是历史决策、CHANGELOG 是当时记录、
# README 的 Roadmap 章节也是历史记录，都不改也不校验
DOC_FILES = [
    ROOT / "README.md",
    ROOT / "CONTRIBUTING.md",
    *sorted((ROOT / "docs").glob("*.md")),
]

MIN_WRAPPER_CLAIMS = 3
MIN_JDK_CLAIMS = 3
MIN_JRE_CLAIMS = 1

MAVEN_URL = re.compile(r"apache-maven/([0-9]+(?:\.[0-9]+)+)/")
POM_JAVA = re.compile(r"<java\.version>\s*([0-9]+)\s*</java\.version>")
DOCKER_BUILD_JDK = re.compile(
    r"^FROM\s+maven:[^\s@]*eclipse-temurin-([0-9]+)", re.MULTILINE
)
DOCKER_RUN_JDK = re.compile(r"^FROM\s+eclipse-temurin:([0-9]+)-jre", re.MULTILINE)
CI_JAVA = re.compile(r"java-version:\s*['\"]?([0-9]+)")
CI_NODE = re.compile(r"node-version:\s*['\"]?([0-9]+)")
APP_NODE = re.compile(
    r"<nodeVersion>\s*v?([0-9]+)\.([0-9]+)\.([0-9]+)\s*</nodeVersion>"
)
WRAPPER_CLAIM = re.compile(r"固定\s*([0-9]+\.[0-9]+\.[0-9]+)")
JDK_CLAIM = re.compile(r"JDK\s*([0-9]+)")
JRE_CLAIM = re.compile(r"JRE\s*([0-9]+)")


def read(path: Path) -> str:
    if not path.exists():
        raise SystemExit(f"[FAIL] 找不到 {path}")
    return path.read_text(encoding="utf-8")


def doc_line(
    path: Path, text: str, offset: int
) -> str:
    line = text[:offset].count("\n") + 1
    return f"{path.relative_to(ROOT)}:{line}"


def wrapper_version(text: str) -> str | None:
    match = MAVEN_URL.search(text)
    return match.group(1) if match else None


def pom_java(text: str) -> str | None:
    match = POM_JAVA.search(text)
    return match.group(1) if match else None


def docker_jdks(text: str) -> tuple[str | None, str | None]:
    build = DOCKER_BUILD_JDK.search(text)
    runtime = DOCKER_RUN_JDK.search(text)
    return (build.group(1) if build else None, runtime.group(1) if runtime else None)


def ci_versions(text: str, pattern: re.Pattern[str]) -> list[str]:
    return pattern.findall(text)


def app_node_version(text: str) -> tuple[str, str] | None:
    match = APP_NODE.search(text)
    if not match:
        return None
    return (f"{match.group(1)}.{match.group(2)}.{match.group(3)}", match.group(1))


def main() -> int:
    wrapper = wrapper_version(read(WRAPPER))
    java = pom_java(read(POM))
    build_jdk, runtime_jdk = docker_jdks(read(DOCKERFILE))
    ci_text = read(CI)
    ci_java = ci_versions(ci_text, CI_JAVA)
    ci_node = ci_versions(ci_text, CI_NODE)
    node = app_node_version(read(APP_POM))

    wrapper_claims: list[tuple[str, str]] = []
    jdk_claims: list[tuple[str, str]] = []
    jre_claims: list[tuple[str, str]] = []
    for path in DOC_FILES:
        text = read(path)
        in_roadmap = False
        for offset, line in _lines_with_offsets(text):
            # README 的 Roadmap 是历史记录，和 CHANGELOG / docs/adr 一样不当作现行环境声明
            if path == ROOT / "README.md" and line.startswith("## "):
                in_roadmap = line.strip() == "## Roadmap"
            if in_roadmap:
                continue
            if "mvnw" in line or "Maven Wrapper" in line:
                for match in WRAPPER_CLAIM.finditer(line):
                    wrapper_claims.append(
                        (doc_line(path, text, offset + match.start()), match.group(1))
                    )
            for match in JDK_CLAIM.finditer(line):
                jdk_claims.append(
                    (doc_line(path, text, offset + match.start()), match.group(1))
                )
            for match in JRE_CLAIM.finditer(line):
                jre_claims.append(
                    (doc_line(path, text, offset + match.start()), match.group(1))
                )

    degraded: list[str] = []
    if not wrapper:
        degraded.append("`maven-wrapper.properties` 里解析不到 apache-maven/<版本>")
    if not java:
        degraded.append("根 `pom.xml` 里解析不到 `<java.version>`")
    if not build_jdk or not runtime_jdk:
        degraded.append("`Dockerfile` 里解析不到构建/运行阶段的 temurin 主版本")
    if len(ci_java) != 1:
        degraded.append(f"CI `java-version` 应恰好 1 处，实际 {len(ci_java)} 处")
    if len(ci_node) != 1:
        degraded.append(f"CI `node-version` 应恰好 1 处，实际 {len(ci_node)} 处")
    if not node:
        degraded.append("`yichen-pay-app/pom.xml` 里解析不到 `<nodeVersion>`")
    if len(wrapper_claims) < MIN_WRAPPER_CLAIMS:
        degraded.append(
            f"文档里「./mvnw ... 固定 X」只解析到 {len(wrapper_claims)} 处"
            f"（下限 {MIN_WRAPPER_CLAIMS}）"
        )
    if len(jdk_claims) < MIN_JDK_CLAIMS:
        degraded.append(
            f"文档里「JDK N」只解析到 {len(jdk_claims)} 处"
            f"（下限 {MIN_JDK_CLAIMS}）"
        )
    if len(jre_claims) < MIN_JRE_CLAIMS:
        degraded.append(
            f"文档里「JRE N」只解析到 {len(jre_claims)} 处"
            f"（下限 {MIN_JRE_CLAIMS}）"
        )
    if degraded:
        print("[FAIL] 工具链版本解析退化，不能报 OK：")
        for item in degraded:
            print(f"  - {item}")
        return 2

    problems: list[str] = []

    # R1 Maven Wrapper
    for where, claimed in wrapper_claims:
        if claimed != wrapper:
            problems.append(
                f"R1 {where} 写 Maven Wrapper 固定 {claimed}，"
                f"maven-wrapper.properties 实际是 {wrapper}"
            )

    # R2 JDK 基线：源配置先互相对齐，文档再对齐源码
    expected_java = java
    for where, value in (
        ("Dockerfile 构建阶段基镜像", build_jdk),
        ("Dockerfile 运行阶段基镜像", runtime_jdk),
        ("CI setup-java", ci_java[0]),
    ):
        if value != expected_java:
            problems.append(
                f"R2 {where} 是 JDK {value}，根 pom `<java.version>` 是 {expected_java}"
            )
    for where, claimed in jdk_claims:
        if claimed != expected_java:
            problems.append(f"R2 {where} 写 JDK {claimed}，根 pom 是 JDK {expected_java}")
    for where, claimed in jre_claims:
        if claimed != runtime_jdk:
            problems.append(
                f"R2 {where} 写 JRE {claimed}，Dockerfile 运行镜像是 JRE {runtime_jdk}"
            )

    # R3 Node 基线
    if node:
        full, major = node
        if major != ci_node[0]:
            problems.append(
                f"R3 frontend-maven-plugin 下载 Node {full}（主版本 {major}），"
                f"CI console job 用 node-version {ci_node[0]}"
            )

    if problems:
        print(f"[FAIL] 文档声明的工具链版本与仓库配置有 {len(problems)} 处不一致：")
        for problem in problems:
            print(f"  - {problem}")
        return 1

    full_node = node[0] if node else "?"
    print(
        "[OK] 文档声明的工具链版本与仓库配置一致："
        f"Maven Wrapper {wrapper}（文档 {len(wrapper_claims)} 处）；"
        f"JDK {expected_java} == Dockerfile 构建 {build_jdk} / 运行 {runtime_jdk} "
        f"== CI {ci_java[0]}（文档 JDK {len(jdk_claims)} 处、JRE {len(jre_claims)} 处）；"
        f"Node 主版本 {ci_node[0]} == frontend-maven-plugin v{full_node}"
    )
    return 0


def _lines_with_offsets(text: str) -> list[tuple[int, str]]:
    lines: list[tuple[int, str]] = []
    offset = 0
    for line in text.splitlines(keepends=True):
        lines.append((offset, line))
        offset += len(line)
    return lines


if __name__ == "__main__":
    sys.exit(main())