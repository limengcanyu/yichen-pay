#!/usr/bin/env python3
"""发布坐标必须在仓库、workflow、Dockerfile 与文档之间一致（ADR 0149）。

一条发布链路把「同一个东西」的名字写了四五遍，每一遍都是一次手抄：

- 镜像地址：`release.yml` 用 `ghcr.io/${GITHUB_REPOSITORY,,}` 动态推导，而 README / quickstart 里是
  手写的 `ghcr.io/<owner>/<repo>`。写错 owner 时，CI 四 job 全绿、Release 也照常创建，只有照文档
  `docker pull` 的用户拉不到镜像（GHCR 不会因为仓库改名而重定向）。
- 镜像里的 jar 名：`Dockerfile` 用 `ARG APP_VERSION` 拼出 `yichen-pay-app-${APP_VERSION}.jar`，默认值
  必须等于根 `pom.xml` 的 `<version>`（本地 `docker compose --build` 不传 build-arg）；`release.yml`
  又必须把标签解析出的版本传进 `APP_VERSION`（发布路径）。
- Release 资产名：`yichen-pay-sdk-<版本>.jar` 由 sdk 模块的 `artifactId` + 版本派生，`release.yml`
  里两处（`shasum` 与 `files:`）各手写一遍。

校验四件事（静态、不需要打包）：

1. `Dockerfile` 的 `ARG APP_VERSION=` 默认值 == 根 `pom.xml` 的 `<version>`
2. `release.yml` 里有 `APP_VERSION=` 构建参数（否则发布镜像会去找 SNAPSHOT 版的 jar）
3. sdk 模块派生的 jar 名与 `release.yml` 两处路径一致
4. 文档里每个真实（非占位）的 `ghcr.io/<owner>/<repo>` 都等于本仓库的 `owner/repo`

退出码：0 全部一致；1 有不一致或解析不到（含空集守卫）。
"""

from __future__ import annotations

import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
DOCKERFILE = ROOT / "Dockerfile"
ROOT_POM = ROOT / "pom.xml"
SDK_POM = ROOT / "yichen-pay-sdk/pom.xml"
RELEASE = ROOT / ".github/workflows/release.yml"

REMOTE = re.compile(r"github\.com[:/]([^/]+)/(.+?)(?:\.git)?$")
GHCR = re.compile(r"ghcr\.io/([A-Za-z0-9_.\-<>*{}$]+)/([A-Za-z0-9_.\-<>*{}$]+)")
# 只收「repo 名就是本仓库」的链接，避免误伤指向外部仓库的地址；owner 单独捕获
GITHUB_REPO = re.compile(r"github\.com/([A-Za-z0-9_.\-<>*{}$]+)/yichen-pay\b")
# 文档里指向本仓库的链接下限（真实值 2：贡献指引与安全报告入口）。
# 同段代码里镜像坐标那侧已有「一处都没扫到」的检查，这一侧漏了——0 处时「owner 均为 X」是空真（ADR 0165）。
MIN_REPO_LINKS = 1
ARG_VERSION = re.compile(r"^ARG APP_VERSION=(\S+)\s*$", re.MULTILINE)
POM_VERSION = re.compile(r"<version>([^<]+)</version>")
POM_ARTIFACT = re.compile(r"<artifactId>([^<]+)</artifactId>")
POM_FINAL_NAME = re.compile(r"<finalName>([^<]+)</finalName>")


def origin_slug() -> str:
    """本仓库的 `owner/repo`（小写），从 git remote 读——与 release.yml 的 GITHUB_REPOSITORY 同一来源。"""
    try:
        url = subprocess.run(
            ["git", "config", "--get", "remote.origin.url"],
            cwd=ROOT,
            capture_output=True,
            text=True,
            check=True,
        ).stdout.strip()
    except (subprocess.CalledProcessError, FileNotFoundError):
        sys.exit("[FAIL] 读不到 git remote origin，无法确定镜像坐标应是什么")
    match = REMOTE.search(url)
    if not match:
        sys.exit(f"[FAIL] remote origin 不是 GitHub 地址：{url}")
    return f"{match.group(1)}/{match.group(2)}".lower()


def root_version() -> str:
    text = ROOT_POM.read_text(encoding="utf-8")
    match = POM_VERSION.search(text)
    if not match:
        sys.exit("[FAIL] 根 pom.xml 里找不到 <version>")
    return match.group(1).strip()


def sdk_jar_name() -> str:
    text = SDK_POM.read_text(encoding="utf-8")
    final_name = POM_FINAL_NAME.search(text)
    if final_name:
        return final_name.group(1).strip() + ".jar"
    # `<parent>` 块里也有 artifactId（父 POM 名），模块自己的要从 `</parent>` 之后找
    body = text.split("</parent>", 1)[-1]
    artifact = POM_ARTIFACT.search(body)
    if not artifact:
        sys.exit("[FAIL] yichen-pay-sdk/pom.xml 的 `</parent>` 之后找不到 <artifactId>")
    return f"{artifact.group(1).strip()}-<版本>.jar"


def doc_files() -> list[Path]:
    files = [path for path in ROOT.glob("*.md")]
    files += sorted((ROOT / "docs").rglob("*.md"))
    return [path for path in files if "site/" not in path.as_posix()]


def main() -> int:
    problems: list[str] = []
    lines: list[str] = []

    slug = origin_slug()
    expected = f"ghcr.io/{slug}"

    # 1. Dockerfile 的默认 APP_VERSION == 根 pom version
    docker = DOCKERFILE.read_text(encoding="utf-8")
    arg_match = ARG_VERSION.search(docker)
    if not arg_match:
        problems.append("Dockerfile 里没有 `ARG APP_VERSION=...`（默认值是本地 compose 构建的唯一来源）")
    else:
        pom_version = root_version()
        if arg_match.group(1).strip() != pom_version:
            problems.append(
                f"Dockerfile 的 `ARG APP_VERSION={arg_match.group(1).strip()}` 与根 pom 的 `{pom_version}` 不一致"
                "（本地 `docker compose --build` 会找不到 jar）"
            )
    lines.append(f"jar 定位：Dockerfile APP_VERSION={arg_match.group(1).strip() if arg_match else '(缺)'}，根 pom {root_version()}")

    # 2. release.yml 必须把版本传进 APP_VERSION
    release = RELEASE.read_text(encoding="utf-8")
    if not re.search(r"APP_VERSION=\$\{\{\s*steps\.version\.outputs\.version\s*\}\}", release):
        problems.append("release.yml 的 build-args 里没有把 `steps.version.outputs.version` 传给 `APP_VERSION`（发布镜像会去找 SNAPSHOT 版 jar）")
    else:
        lines.append("发布镜像：APP_VERSION 由标签解析出的版本传入")

    # 3. sdk 派生的 jar 名与 release.yml 两处路径一致
    jar = sdk_jar_name()
    jar_pattern = re.escape(jar).replace(re.escape("<版本>"), r"\$\{\{\s*steps\.version\.outputs\.version\s*\}\}")
    occurrences = len(re.findall(jar_pattern, release))
    if occurrences < 2:
        problems.append(
            f"release.yml 里按 `{jar}` 匹配到 {occurrences} 处，应为 2 处（`shasum` 与 Release `files:`）"
            "——sdk 模块改了 artifactId 或 finalName 后这里会静默失配"
        )
    lines.append(f"Release 资产：{jar} 在 release.yml 里 {occurrences} 处一致")

    # 4. 文档里的镜像坐标 == 本仓库
    mentions: list[str] = []
    for path in doc_files():
        for owner, repo in GHCR.findall(path.read_text(encoding="utf-8")):
            label = f"ghcr.io/{owner}/{repo}"
            if any(char in label for char in "<>*{$"):
                continue  # 占位符写法（`ghcr.io/<owner>/yichen-pay`）不参与比对
            mentions.append(f"{path.relative_to(ROOT)}: {label}")
            if label.lower() != expected:
                problems.append(f"{path.relative_to(ROOT)} 里的镜像地址 `{label}` 不等于本仓库的 `{expected}`（照文档 pull 会 404）")
    if not mentions:
        problems.append("文档里一处真实镜像坐标都没扫到（正则或写法变了？）——发布地址必须至少在一处写清楚")
    lines.append(f"镜像坐标：文档里 {len(mentions)} 处真实地址，期望 {expected}")

    # 5. 文档里指向本仓库的 github.com 链接，owner 必须对（安全报告入口、贡献指引等）
    owner = slug.split("/")[0]
    repo = slug.split("/")[1]
    repo_links = 0
    for path in doc_files():
        for name in GITHUB_REPO.findall(path.read_text(encoding="utf-8")):
            if any(char in name for char in "<>*{$"):
                continue
            repo_links += 1
            if name.lower() != owner:
                problems.append(f"{path.relative_to(ROOT)} 里的 `github.com/{name}/{repo}` 与本仓库 `{owner}/{repo}` 不一致")
    if repo_links < MIN_REPO_LINKS:
        problems.append(
            f"文档里指向本仓库的 github.com 链接只扫到 {repo_links} 处（下限 {MIN_REPO_LINKS}）——"
            "要么贡献指引/安全报告入口被删了，要么链接写法变了；0 处时「owner 均正确」是空真"
        )
    lines.append(f"仓库链接：文档里 {repo_links} 处指向 `github.com/*/{repo}`，owner 均为 `{owner}`")

    if problems:
        print(f"[FAIL] 发布坐标有 {len(problems)} 处不一致：")
        for item in problems:
            print(f"  - {item}")
        return 1

    print("[OK] 发布坐标一致（仓库 / workflow / Dockerfile / 文档）：")
    for line in lines:
        print(f"  {line}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
