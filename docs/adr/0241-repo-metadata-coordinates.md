# ADR 0241：仓库与文档站元数据坐标必须与 remote 一致

## 背景

ADR 0149 的 `scripts/check_release_coordinates.py` 把发布链路里的镜像地址、jar 名与文档链接钉在
`git remote get-url origin` 上，但它的扫描范围只有根目录 `*.md` 与 `docs/**/*.md`。仓库还有一层
「用户点得到、CI 看不见」的元数据坐标，全部仍是早期上游的 `rock/yichen-pay` 与 `master`：

| 文件 | 字段 | 现值（修正前） | 实际应为 |
|---|---|---|---|
| `mkdocs.yml` | `site_url` | `https://rock.github.io/yichen-pay/` | `https://limengcanyu.github.io/yichen-pay/` |
| `mkdocs.yml` | `repo_url` | `https://github.com/rock/…` | `https://github.com/limengcanyu/yichen-pay` |
| `mkdocs.yml` | `repo_name` | `rock/yichen-pay` | `limengcanyu/yichen-pay` |
| `mkdocs.yml` | `edit_uri` | `edit/master/docs/` | `edit/main/docs/` |
| 根 `pom.xml` | 项目级 `<url>` | `https://github.com/rock/…` | `https://github.com/limengcanyu/yichen-pay` |
| `.github/ISSUE_TEMPLATE/config.yml` | 安全报告链接 | `https://github.com/rock/…/security/advisories/new` | `https://github.com/limengcanyu/yichen-pay/security/advisories/new` |
| `.github/ISSUE_TEMPLATE/config.yml` | 文档站链接 | `https://rock.github.io/yichen-pay/` | `https://limengcanyu.github.io/yichen-pay/` |

实际仓库是 `limengcanyu/yichen-pay`，默认分支是 `main`（`origin/HEAD -> origin/main`，也是
`.github/workflows/docs.yml` 唯一推送分支）。这些错值不会让任何现有检查变红：

- `mkdocs build --strict` 只检查站内链接与语法，不校验 `site_url` / `repo_url` 是否指向真实站点；
- 文档站页面右上角的仓库按钮、编辑本页链接与 canonical / sitemap 会指向别人的仓库或不存在的
  `master` 分支，读者点击 404；
- `.github/ISSUE_TEMPLATE/config.yml` 的「报告安全漏洞」是安全披露入口，错 owner 会把白帽引到
  不存在的页面（或别人的仓库），属于静默失效；
- 根 `pom.xml` 的 `<url>` 是将来发布制品时写进 POM 的项目主页，错主人同样无人拦截。

## 决策

**1. 复用 `scripts/check_release_coordinates.py`（ADR 0149），不新增脚本。** 现有第 4、5 项只扫
文档，本期新增第 6–8 项元数据校验，期望值继续从 `git remote get-url origin` 派生（owner 与 repo
小写化）：

- **第 6 项 `mkdocs.yml` 四个字段**：`site_url` 必须等于
  `https://<owner>.github.io/<repo>/`，`repo_url` 必须等于
  `https://github.com/<owner>/<repo>`，`repo_name` 必须等于 `<owner>/<repo>`，`edit_uri` 必须等于
  `edit/<branch>/docs/`。每个键按行锚点要求恰好命中 1 处（缺失 / 重复 / 写成占位符都是问题）。
- **第 7 项根 `pom.xml` 项目级 `<url>`**：只匹配行首两个空格的 `<url>` 行（项目级坐标），
  要求恰好 1 处并等于 `https://github.com/<owner>/<repo>`；`<licenses>` 里的 Apache URL 是另一个
  缩进层级，不参与比对。
- **第 8 项 Issue 模板链接**：`config.yml` 的 `url:` 行里，以 `/security/advisories/new` 结尾的
  安全报告链接恰好 1 处且等于 `https://github.com/<owner>/<repo>/security/advisories/new`，
  以 `.github.io/` 出现的文档站链接恰好 1 处且等于 `https://<owner>.github.io/<repo>/`。
- **默认分支来源**：取 `.github/workflows/docs.yml` 的 `on.push.branches`，要求恰好 1 条（当前
  `main`），`edit_uri` 的分支必须等于它；`branches` 缺失 / 多条直接 `[FAIL]`，不读取
  `refs/remotes/origin/HEAD`（CI checkout 不保证有该引用，且本地/CI 口径会分叉）。
- **自证下限**：元数据成功抽到的字段数不得低于 `MIN_METADATA_FACTS = 7`
  （4 + 1 + 2），解析退化或删字段时即使「恰好每项都有问题」也已报红，下限再兜一层。
- 顺手把第 4 项 GHCR 扫描循环变量改名为 `gh_owner` / `gh_repo`，避免遮蔽第 5 项与元数据检查用的
  `owner` / `repo`。

**2. 修正 7 处 stale 坐标。** 按上表改为 `limengcanyu` 与 `main`，保留文档中历史叙述
（`docs/operations.md` ADR 0149 章节里「曾经写成 rock/yichen-pay」的排障说明、ADR 0149 正文、
`CHANGELOG.md` / `AGENTS.md` 的旧里程碑记录）不改。

**3. 不新增脚本与序号。** 脚本总数仍 79，CI `docs` job 的调用行不变（同一脚本多校验三段）。

**4. 文档与索引同步。** 新增 ADR 0241 与索引行；`docs/operations.md` 在 ADR 0149 章节的坐标表补
三行并说明元数据修正；AGENTS 里程碑表、进度 bullet、README Roadmap 与 CHANGELOG `Unreleased`
各加 M193 一条。

## 首跑实测

把新检查跑在修正前的三份文件上，7 处全部命中（exit 1；下面输出里的旧仓库地址缩略为
`github.com/rock/…`，避免这篇 ADR 自己被同一守卫扫成漂移）：

```
[FAIL] 发布坐标有 7 处不一致：
  - mkdocs.yml 的 `site_url` 写成 `https://rock.github.io/yichen-pay/`，应为 `https://limengcanyu.github.io/yichen-pay/`
  - mkdocs.yml 的 `repo_url` 写成 `https://github.com/rock/…`，应为 `https://github.com/limengcanyu/yichen-pay`
  - mkdocs.yml 的 `repo_name` 写成 `rock/yichen-pay`，应为 `limengcanyu/yichen-pay`
  - mkdocs.yml 的 `edit_uri` 写成 `edit/master/docs/`，应为 `edit/main/docs/`
  - 根 pom.xml 的 `<url>` 写成 `https://github.com/rock/…`，应为 `https://github.com/limengcanyu/yichen-pay`
  - Issue 模板安全报告链接写成 `https://github.com/rock/…/security/advisories/new`，应为 `https://github.com/limengcanyu/yichen-pay/security/advisories/new`
  - Issue 模板文档站链接写成 `https://rock.github.io/yichen-pay/`，应为 `https://limengcanyu.github.io/yichen-pay/`
```

修正后 exit 0，元数据一段输出：

```
站点与仓库元数据：mkdocs.yml / pom.xml / Issue 模板共 7 个字段，均指向 `limengcanyu/yichen-pay` 与 `limengcanyu.github.io/yichen-pay/`（edit_uri 分支与 docs.yml 一致）
```

元数据 7 个字段与既有五项仍保持 `[OK]`：文档 2 处真实镜像坐标、2 处仓库链接，jar 定位与发布资产一致。

## 反向验证

`/tmp/m193_rev.py`，15 段检查全部通过（V0 基线 + V1–V13 变异 / 正对照 + V14 复位）：

| 组 | 变异 / 正对照 | 期望 |
|---|---|---|
| V0 | 基线 | exit 0 `[OK]` |
| V1–V4 | 分别把 `mkdocs.yml` 的 `site_url` / `repo_url` / `repo_name` 改回 `rock`，`edit_uri` 改成 `edit/master/docs/` | 各自 exit 1，报错点名对应字段 |
| V5 | 根 `pom.xml` 项目级 `<url>` 改成 `rock/yichen-pay` | exit 1，报错点名根 pom |
| V6–V7 | 分别把 Issue 模板安全报告链接 / 文档站链接改回 `rock` | 各自 exit 1，报错点名对应链接 |
| V8 | 删除 `mkdocs.yml` 的 `site_url` 行 | exit 1：字段命中 0 处 + 元数据只抽到 6 个字段（低于下限 7） |
| V9 | `docs.yml` 的 `branches: [main, release]` | exit 1：`推送分支应恰好 1 个` |
| V10 | 删除 `docs.yml` 的 `branches:` 行 | exit 1：`branches: [...]` 应恰好 1 处 |
| V11 | `site_url` 写成占位符 `https://<owner>.github.io/<repo>/` | exit 1（占位符不被当作合法坐标） |
| V12 | 正对照：改 `<licenses>` 里的 Apache URL | exit 0（项目级 `<url>` 与其互不干扰） |
| V13 | 正对照：在 `docs/index.md` 追加占位符 `ghcr.io/<owner>/yichen-pay` | exit 0，且输出仍为 `owner 均为 limengcanyu`（循环变量不遮蔽） |
| V14 | 全部还原 | exit 0 `[OK]` |

## 关键取舍

- **期望值来自 git remote 与 docs.yml，而不是写死 `limengcanyu`**：仓库再改名 / 换 owner 时，只需
  改 git remote 与 workflow，脚本自动跟着走；写死则脚本与元数据会一起停在旧值且全绿。
- **分支来源选 `docs.yml` 的 `on.push.branches` 而不是 `origin/HEAD`**：`docs.yml` 是文档站发布
  分支的单一事实（`edit_uri` 编辑的正是被发布的那份分支），且不依赖 CI runner 是否保留
  `refs/remotes/origin/HEAD`（`actions/checkout` 的浅克隆不保证有）。
- **复用既有脚本而不新增第 80 个脚本**：这些都是「发布坐标」的一部分，放在同一个脚本里共享
  `origin_slug()`、退出码与 CI 调用位置，避免再造一个会独立漂移的 remote 解析器。
- **Issue 模板只认 `url:` 行里的两类链接**：按用途各要求恰好 1 处，比全量 YAML 解析（需第三方
  依赖）更轻，且新增其他联系链接（如讨论区）不会误杀；`config.yml` 是纯配置，`url:` 行格式稳定。

## 已知限制

- **文档站地址按 GitHub Pages 默认项目路径 `<owner>.github.io/<repo>/` 推导**：当前仓库没有
  `docs/CNAME` 自定义域名；若以后接入自定义域名，需要同步改 `mkdocs.yml` 的 `site_url` 并扩展
  这项守卫的期望值来源；
- **不联网校验远端是否存在**：守卫只保证「所有工件彼此一致地指向 remote 推导出的地址」，不验证
  GitHub Pages 是否真的开启或页面是否可访问（CI 无网络凭据也不该依赖外部探测）；
- **只扫根 `pom.xml`、`mkdocs.yml` 与 Issue 模板 `config.yml` 的指定字段**：其他子模块 POM 的项目
  URL、Issue 模板正文 Markdown 里手写的仓库链接不在本期范围；当前仓库里这几处已确认为 0 处；
- **历史文档不追改**：ADR 0149 / `docs/operations.md` 排障段里保留 `rock/yichen-pay` 作为「曾写错」
  的反面说明，`CHANGELOG.md` 与 `AGENTS.md` 的旧记录同样不改字面值。
