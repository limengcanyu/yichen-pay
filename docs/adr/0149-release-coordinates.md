# ADR 0149：发布坐标必须一致（仓库 / workflow / Dockerfile / 文档）

- 状态：已采纳
- 日期：2026-12-25
- 关联：ADR 0007（标签发布渠道）、ADR 0109（镜像构建韧性）

## 背景

一条发布链路把「同一个东西」的名字手抄了四五遍：

| 坐标 | 写在哪 | 谁在用 |
|---|---|---|
| 镜像地址 | `release.yml` 用 `ghcr.io/${GITHUB_REPOSITORY,,}` 动态推导 | CI 推送 |
| 镜像地址（文档） | `README.md` 手写 `ghcr.io/<owner>/yichen-pay` | 用户 `docker pull` |
| jar 名 | `Dockerfile` 的 `ARG APP_VERSION=…` + `COPY …yichen-pay-app-${APP_VERSION}.jar` | 本地 `docker compose --build` |
| 发布版本 | `release.yml` 的 `build-args: APP_VERSION=…` | 发布镜像、`versions:set` 之后 |
| Release 资产名 | `release.yml` 的 `shasum` 与 `files:` 两处 | 用户下载 SDK |
| 仓库链接 | `SECURITY.md` 的私密漏洞报告入口 | 报告漏洞的人 |

这些不一致全是**静默**的：CI 四个 job 与 Release 都照常绿，只有用户照文档 `docker pull` 时 404、
或者打开安全报告入口时落到一个不存在的地址（仓库改过名，GHCR 与文档都不会自动跟）。

**本轮首跑就抓到两处真实缺陷**：

- `README.md` 写 `ghcr.io/rock/…`，而本仓库是 `limengcanyu/yichen-pay` —— 镜像文档地址与
  `release.yml` 实际推送的地址不同，`docker pull` 会 404；
- `SECURITY.md` 的漏洞报告入口同样写成 `github.com/rock/…`，安全报告会落到不存在的页面。

两处都是 M6-4 引入发布工程时手抄的，此后一直没有校验点。

## 决策

新增 `scripts/check_release_coordinates.py`（纯 stdlib，`git` 读 remote、正则读 pom/Dockerfile/workflow/文档），
校验五件事：

1. `Dockerfile` 的 `ARG APP_VERSION=` 默认值 == 根 `pom.xml` 的 `<version>`（本地构建路径唯一来源）
2. `release.yml` 的 build-args 里必须把 `steps.version.outputs.version` 传给 `APP_VERSION`
3. sdk 模块派生的 jar 名（`artifactId` 或 `finalName` + `<版本>`）必须与 `release.yml` 的
   `shasum` 与 `files:` 两处一致（**两处**，只对上一处等于漏改另一处）
4. 文档（根 `*.md` + `docs/**/*.md`）里每个真实的 `ghcr.io/<owner>/<repo>` 必须等于
   `ghcr.io/<remote 解析出的 owner/repo>`；`<owner>` / `*` / `$` 这类占位符写法跳过
5. 文档里形如 `github.com/<X>/yichen-pay` 的链接，`X` 必须是本仓库 owner；只收 repo 名等于本仓库的
   那些，避免误伤指向外部仓库的地址

守卫：remote 解析不到、文档里一处真实镜像坐标都没扫到、根 pom 没有 `<version>`、sdk pom 找不到
`</parent>` 之后的 `artifactId`——任一情况直接 FAIL。

## 为什么用 remote 而不是写死 `limengcanyu`

`release.yml` 用的是 `GITHUB_REPOSITORY`（在 fork 或改名的仓库里自动跟随），文档写的却是字面量。
如果脚本也写死 owner，那么仓库再改名时脚本和文档一起错、依然全绿——**期望值必须来自与 release 同一
来源**：本地读 `git remote get-url origin`，CI 里 checkout 会把 origin 设成当前仓库，两者语义一致。

## 不做什么

1. 不校验镜像 tag 规则（`vX.Y.Z` 已在 `release.yml` 里用 bash 校验，属执行时失败，不是静默）。
2. 不校验镜像里的 jar 是否真能启动（属 `docker` job 与 `scripts/e2e.sh` 的运行态验收）。
3. 不校验 `org.opencontainers.image.*` 标签的取值（`GITHUB_SERVER_URL`/`GITHUB_REPOSITORY` 由 runner 提供）。
4. 不覆盖 `docker-compose.yml` 的 `image: yichen-pay:local`：那是本地一次性名字，不是发布坐标。
5. 不校验 `pom.xml` 里各模块版本与根版本一致（`versions-maven-plugin` 与 Maven 自身会拦）。

## 已知限制

1. 文档扫描范围是根 `*.md` 与 `docs/**/*.md`；`CONTRIBUTING.md`、`SECURITY.md` 在根目录自然包含，
   但 `.github/` 下的模板与 issue 模板不在范围内（当前没有镜像地址引用）。
2. `ghcr.io` 只认字面量；用变量拼出来的地址（如 `` `ghcr.io/${OWNER}/...` ``）里的 `${` 会被当作
   占位符跳过，不校验——这种写法在文档里本来也不可读。
3. `github.com` 那条只认 repo 名为 `yichen-pay` 的链接；将来拆出子仓库（如 `yichen-pay-sdk` 独立仓）
   需要把 repo 名列表化。
4. 依赖 `git` 与 network 无关，但要求工作区有 `origin`；把仓库拷成无 remote 的目录后单独跑这个脚本会 FAIL。

## 验证

- 首跑抓到上述两处真实缺陷（README 的 `ghcr.io/rock/…`、SECURITY.md 的 `github.com/rock/…`），
  改成 `limengcanyu` 后 `[OK]`，五条明细：
  `jar 定位：Dockerfile APP_VERSION=0.1.0-SNAPSHOT，根 pom 0.1.0-SNAPSHOT` /
  `发布镜像：APP_VERSION 由标签解析出的版本传入` / `Release 资产：yichen-pay-sdk-<版本>.jar 在 release.yml 里 2 处一致` /
  `镜像坐标：文档里 1 处真实地址，期望 ghcr.io/limengcanyu/yichen-pay` /
  `仓库链接：文档里 2 处指向 github.com/*/yichen-pay，owner 均为 limengcanyu`。
- 反向验证四处全红：
  1. `Dockerfile` 的 `ARG APP_VERSION` 改 `0.2.0-SNAPSHOT` → `与根 pom 的 0.1.0-SNAPSHOT 不一致`；
  2. 删掉 `release.yml` 的 `APP_VERSION=${{ steps.version.outputs.version }}` → `build-args 里没有把 … 传给 APP_VERSION`；
  3. sdk pom 加 `<finalName>yichen-sdk</finalName>` → `按 yichen-sdk.jar 匹配到 0 处，应为 2 处`；
  4. 守卫：把 README 的镜像坐标删成 `镜像:<版本>` → `一处真实镜像坐标都没扫到`。
- 开发中修掉一处自己的解析错误：sdk pom 的**第一个** `<artifactId>` 是 `<parent>` 块里的父 POM 名，
  首版据此派生出 `yichen-pay-<版本>.jar`、把 release.yml 的两处正确路径判成失配；改成从 `</parent>`
  之后取（与 M92 `>>`、M95 引号二次提取、M98 嵌套 `}`、M100 `environment` 缩进同型：第一版解析器
  总在「看起来一样但位置不同」的地方漏东西）。
