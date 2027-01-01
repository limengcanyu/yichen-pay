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

校验九件事（静态、不需要打包）：

1. `Dockerfile` 的 `ARG APP_VERSION=` 默认值 == 根 `pom.xml` 的 `<version>`
2. `release.yml` 里有 `APP_VERSION=` 构建参数（否则发布镜像会去找 SNAPSHOT 版的 jar）
3. sdk 模块派生的 jar 名与 `release.yml` 两处路径一致
4. 文档里每个真实（非占位）的 `ghcr.io/<owner>/<repo>` 都等于本仓库的 `owner/repo`
5. 文档里指向本仓库 `github.com/*/yichen-pay` 链接的 owner 必须等于 origin 的 owner
6. `mkdocs.yml` 的 `site_url` / `repo_url` / `repo_name` / `edit_uri` 必须指向本仓库，
   `edit_uri` 的分支必须等于 `docs.yml` 唯一推送分支（默认分支）
7. 根 `pom.xml` 项目级 `<url>` 必须等于本仓库的 GitHub 地址
8. `.github/ISSUE_TEMPLATE/config.yml` 的安全报告链接与文档站链接必须指向本仓库与
   `<owner>.github.io/<repo>/`
9. `docs/sdk.md` 的 Maven 依赖示例里 `<groupId>` / `<artifactId>` / `<version>` 必须等于根
   `pom.xml` 的 groupId、sdk 模块的 artifactId 与根项目 version（照抄示例装不到旧版本）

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
DOCS_WORKFLOW = ROOT / ".github/workflows/docs.yml"
MKDOCS = ROOT / "mkdocs.yml"
ISSUE_CONFIG = ROOT / ".github/ISSUE_TEMPLATE/config.yml"
SDK_DOC = ROOT / "docs/sdk.md"

REMOTE = re.compile(r"github\.com[:/]([^/]+)/(.+?)(?:\.git)?$")
GHCR = re.compile(r"ghcr\.io/([A-Za-z0-9_.\-<>*{}$]+)/([A-Za-z0-9_.\-<>*{}$]+)")
# 只收「repo 名就是本仓库」的链接，避免误伤指向外部仓库的地址；owner 单独捕获
GITHUB_REPO = re.compile(r"github\.com/([A-Za-z0-9_.\-<>*{}$]+)/yichen-pay\b")
# 文档里指向本仓库的链接下限（真实值 2：贡献指引与安全报告入口）。
# 同段代码里镜像坐标那侧已有「一处都没扫到」的检查，这一侧漏了——0 处时「owner 均为 X」是空真（ADR 0165）。
MIN_REPO_LINKS = 1
MIN_METADATA_FACTS = 7
MIN_SDK_DOC_FIELDS = 3
ARG_VERSION = re.compile(r"^ARG APP_VERSION=(\S+)\s*$", re.MULTILINE)
POM_VERSION = re.compile(r"<version>([^<]+)</version>")
POM_GROUP_ID = re.compile(r"^  <groupId>([^<]+)</groupId>\s*$", re.MULTILINE)
POM_ARTIFACT = re.compile(r"<artifactId>([^<]+)</artifactId>")
POM_FINAL_NAME = re.compile(r"<finalName>([^<]+)</finalName>")
PROJECT_URL = re.compile(r"^  <url>([^<]+)</url>\s*$", re.MULTILINE)
DOCS_BRANCHES = re.compile(r"^\s+branches:\s*\[([^\]]+)\]\s*$", re.MULTILINE)
ISSUE_URL = re.compile(r"^\s+url:\s*(\S+)\s*$", re.MULTILINE)
DEPENDENCY_BLOCK = re.compile(r"<dependency>(.*?)</dependency>", re.DOTALL)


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


def root_group_id() -> str:
    text = ROOT_POM.read_text(encoding="utf-8")
    match = POM_GROUP_ID.search(text)
    if not match:
        sys.exit("[FAIL] 根 pom.xml 里找不到项目级 <groupId>")
    return match.group(1).strip()


def sdk_artifact_id() -> str:
    text = SDK_POM.read_text(encoding="utf-8")
    # `<parent>` 块里也有 artifactId（父 POM 名），模块自己的要从 `</parent>` 之后找
    body = text.split("</parent>", 1)[-1]
    artifact = POM_ARTIFACT.search(body)
    if not artifact:
        sys.exit("[FAIL] yichen-pay-sdk/pom.xml 的 `</parent>` 之后找不到 <artifactId>")
    return artifact.group(1).strip()


def sdk_jar_name() -> str:
    text = SDK_POM.read_text(encoding="utf-8")
    final_name = POM_FINAL_NAME.search(text)
    if final_name:
        return final_name.group(1).strip() + ".jar"
    return f"{sdk_artifact_id()}-<版本>.jar"


def doc_files() -> list[Path]:
    files = [path for path in ROOT.glob("*.md")]
    files += sorted((ROOT / "docs").rglob("*.md"))
    return [path for path in files if "site/" not in path.as_posix()]


def docs_branch() -> str:
    """文档站唯一推送分支来自 docs.yml 的 on.push.branches（edit_uri 必须指向同一分支）。"""
    text = DOCS_WORKFLOW.read_text(encoding="utf-8")
    blocks = DOCS_BRANCHES.findall(text)
    if len(blocks) != 1:
        sys.exit(
            f"[FAIL] docs.yml 里 `branches: [...]` 应恰好 1 处（实际 {len(blocks)} 处），"
            "否则无法确定文档站发布分支"
        )
    branches = [item.strip().strip("'\"") for item in blocks[0].split(",") if item.strip()]
    if len(branches) != 1:
        sys.exit(f"[FAIL] docs.yml 推送分支应恰好 1 个（实际 {branches}），edit_uri 分支无法唯一确定")
    return branches[0]


def mkdocs_field(text: str, key: str, problems: list[str]) -> str | None:
    matches = re.findall(rf"^{re.escape(key)}:\s*(.+?)\s*$", text, re.MULTILINE)
    if len(matches) != 1:
        problems.append(f"mkdocs.yml 的 `{key}` 应恰好 1 处，实际命中 {len(matches)} 处")
        return None
    return matches[0].strip().strip("'\"")


def check_metadata(slug: str, owner: str, repo: str, problems: list[str]) -> int:
    """校验站点 / pom / Issue 模板里手抄的仓库坐标，返回成功抽到的字段数。"""
    checked = 0
    repo_url = f"https://github.com/{slug}"
    pages_url = f"https://{owner}.github.io/{repo}/"
    branch = docs_branch()

    mkdocs = MKDOCS.read_text(encoding="utf-8") if MKDOCS.exists() else ""
    if not mkdocs:
        problems.append("缺少 mkdocs.yml，无法校验文档站坐标")
    else:
        expected = {
            "site_url": pages_url,
            "repo_url": repo_url,
            "repo_name": slug,
            "edit_uri": f"edit/{branch}/docs/",
        }
        for key, want in expected.items():
            got = mkdocs_field(mkdocs, key, problems)
            if got is None:
                continue
            checked += 1
            if got != want:
                problems.append(f"mkdocs.yml 的 `{key}` 写成 `{got}`，应为 `{want}`")

    pom = ROOT_POM.read_text(encoding="utf-8")
    pom_urls = PROJECT_URL.findall(pom)
    if len(pom_urls) != 1:
        problems.append(f"根 pom.xml 项目级 `<url>` 应恰好 1 处，实际 {len(pom_urls)} 处")
    else:
        checked += 1
        if pom_urls[0].strip() != repo_url:
            problems.append(f"根 pom.xml 的 `<url>` 写成 `{pom_urls[0].strip()}`，应为 `{repo_url}`")

    issue = ISSUE_CONFIG.read_text(encoding="utf-8") if ISSUE_CONFIG.exists() else ""
    if not issue:
        problems.append("缺少 .github/ISSUE_TEMPLATE/config.yml，无法校验问题反馈入口")
    else:
        urls = ISSUE_URL.findall(issue)
        security = [u for u in urls if u.endswith("/security/advisories/new")]
        pages = [u for u in urls if ".github.io/" in u]
        if len(security) != 1:
            problems.append(f"Issue 模板安全报告链接应恰好 1 处，实际 {len(security)} 处：{security}")
        else:
            checked += 1
            want = f"{repo_url}/security/advisories/new"
            if security[0] != want:
                problems.append(f"Issue 模板安全报告链接写成 `{security[0]}`，应为 `{want}`")
        if len(pages) != 1:
            problems.append(f"Issue 模板文档站链接应恰好 1 处，实际 {len(pages)} 处：{pages}")
        else:
            checked += 1
            if pages[0] != pages_url:
                problems.append(f"Issue 模板文档站链接写成 `{pages[0]}`，应为 `{pages_url}`")

    if checked < MIN_METADATA_FACTS:
        problems.append(
            f"站点 / 仓库元数据只抽到 {checked} 个字段（下限 {MIN_METADATA_FACTS}），"
            "解析可能退化或字段被删"
        )
    return checked


def check_sdk_dependency_snippet(problems: list[str]) -> int:
    """校验 docs/sdk.md 的 Maven 依赖示例坐标，返回成功抽到的字段数。"""
    if not SDK_DOC.exists():
        problems.append("缺少 docs/sdk.md，无法校验 SDK 依赖示例")
        return 0
    text = SDK_DOC.read_text(encoding="utf-8")
    blocks = DEPENDENCY_BLOCK.findall(text)
    if len(blocks) != 1:
        problems.append(
            f"docs/sdk.md 的 `<dependency>` 示例应恰好 1 处，实际 {len(blocks)} 处"
        )
        return 0
    block = blocks[0]
    expected = {
        "groupId": root_group_id(),
        "artifactId": sdk_artifact_id(),
        "version": root_version(),
    }
    checked = 0
    for tag, want in expected.items():
        matches = re.findall(rf"<{tag}>([^<]+)</{tag}>", block)
        if len(matches) != 1:
            problems.append(
                f"docs/sdk.md 的 SDK 依赖示例 `<{tag}>` 应恰好 1 处，实际 {len(matches)} 处"
            )
            continue
        checked += 1
        got = matches[0].strip()
        if got != want:
            problems.append(
                f"docs/sdk.md 的 SDK 依赖示例 `<{tag}>` 写成 `{got}`，应为 `{want}`"
            )
    if checked < MIN_SDK_DOC_FIELDS:
        problems.append(
            f"docs/sdk.md 的 SDK 依赖示例只抽到 {checked} 个字段（下限 {MIN_SDK_DOC_FIELDS}），"
            "解析可能退化或字段被删"
        )
    return checked


def main() -> int:
    problems: list[str] = []
    lines: list[str] = []

    slug = origin_slug()
    owner, repo = slug.split("/")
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
        for gh_owner, gh_repo in GHCR.findall(path.read_text(encoding="utf-8")):
            label = f"ghcr.io/{gh_owner}/{gh_repo}"
            if any(char in label for char in "<>*{$"):
                continue  # 占位符写法（`ghcr.io/<owner>/yichen-pay`）不参与比对
            mentions.append(f"{path.relative_to(ROOT)}: {label}")
            if label.lower() != expected:
                problems.append(f"{path.relative_to(ROOT)} 里的镜像地址 `{label}` 不等于本仓库的 `{expected}`（照文档 pull 会 404）")
    if not mentions:
        problems.append("文档里一处真实镜像坐标都没扫到（正则或写法变了？）——发布地址必须至少在一处写清楚")
    lines.append(f"镜像坐标：文档里 {len(mentions)} 处真实地址，期望 {expected}")

    # 5. 文档里指向本仓库的 github.com 链接，owner 必须对（安全报告入口、贡献指引等）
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

    # 6-8. 仓库 / 站点元数据：mkdocs.yml、根 pom.xml、Issue 模板（原先是 rock/... 手抄面）
    metadata_checked = check_metadata(slug, owner, repo, problems)
    lines.append(
        f"站点与仓库元数据：mkdocs.yml / pom.xml / Issue 模板共 {metadata_checked} 个字段，"
        f"均指向 `{slug}` 与 `{owner}.github.io/{repo}/`（edit_uri 分支与 docs.yml 一致）"
    )

    # 9. docs/sdk.md 的 Maven 依赖示例 == 根 pom / sdk 模块当前坐标
    sdk_doc_fields = check_sdk_dependency_snippet(problems)
    lines.append(
        f"SDK 依赖示例：docs/sdk.md 的 groupId / artifactId / version 共 {sdk_doc_fields} 个字段，"
        "与根 pom 和 sdk 模块一致"
    )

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
