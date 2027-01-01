# ADR 0243：SDK 文档的 Maven 依赖示例坐标必须与项目当前版本一致

## 背景

ADR 0149 的 `scripts/check_release_coordinates.py` 把发布链路里的版本与坐标收敛到单一来源：
`Dockerfile` 的 `ARG APP_VERSION`、`release.yml` 的构建参数、Release 资产名、文档镜像地址与仓库
链接；ADR 0241 又把第 6–8 项扩展到 `mkdocs.yml` / 根 `pom.xml` / Issue 模板。

但 `docs/sdk.md` 的「安装」一节还手抄了一份 Maven 依赖示例：

```xml
<dependency>
  <groupId>io.github.rock</groupId>
  <artifactId>yichen-pay-sdk</artifactId>
  <version>0.1.0-SNAPSHOT</version>
</dependency>
```

这三个字段都是第二事实：

- `<version>` 必须等于根 `pom.xml` 的 `<version>`（当前 `0.1.0-SNAPSHOT`）。本地按文档执行
  `./mvnw -pl yichen-pay-sdk install` 后，若根版本升到 `0.2.0-SNAPSHOT` 而示例仍写
  `0.1.0-SNAPSHOT`，用户照抄示例会解析不到已安装的 SDK；CI 全绿，没有任何守卫发现；
- `<groupId>` 必须等于根 `pom.xml` 的 `<groupId>`（当前 `io.github.rock`）；
- `<artifactId>` 必须等于 `yichen-pay-sdk/pom.xml` 的模块 `artifactId`（当前 `yichen-pay-sdk`）。

README 的 Java SDK 段没有依赖 XML 片段，只有安装命令 `./mvnw -pl yichen-pay-sdk install`，因此当前
只有 `docs/sdk.md` 一处需要守卫。`docs/openapi.yaml` 的 `info.version` 虽然同值，但它是 API 契约
版本元数据，`release.yml` 发布时只对 Maven 工程执行 `versions:set`、不会改契约文件，口径不同，本期
不纳入。

## 决策

**在既有脚本 `scripts/check_release_coordinates.py` 增加第 9 项，不新增脚本。** 新增
`check_sdk_dependency_snippet()`：

- 读取 `docs/sdk.md`，要求文档中存在 `<dependency>...</dependency>` 块恰好 1 处（缺失文档 / 块数
  不是 1 都直接报问题，不靠空集通过）；
- 在该块内分别提取 `<groupId>` / `<artifactId>` / `<version>`，各要求恰好 1 处；
- 期望值分别来自根 `pom.xml` 的项目级 `<groupId>`、`yichen-pay-sdk/pom.xml` 在 `</parent>` 之后的
  模块 `<artifactId>`、根 `pom.xml` 的 `<version>`（复用既有 `root_version()`，新增
  `root_group_id()` 与 `sdk_artifact_id()`，后者同时被 `sdk_jar_name()` 复用）；
- 任一字段与期望值不等即报不一致；新增自证下限 `MIN_SDK_DOC_FIELDS = 3`，抽到的字段数小于 3 时
  报解析退化；
- 脚本 docstring 由「校验八件事」改为「校验九件事」并补第 9 项说明；输出新增一行 SDK 依赖示例
  字段明细；脚本总数仍 79。

**1. 为什么校验整组 Maven 坐标而不只校验版本。** 用户复制的是整段 XML；只守版本时，groupId 或
artifactId 被改错（或文档一直沿用旧名）同样导致解析失败，而版本守卫不会报警。三个字段刚好对应
根项目 groupId、SDK 模块 artifactId 与根项目 version，全部可从现有 POM 派生，无新增手抄常量。

**2. 为什么要求 `<dependency>` 块恰好 1 处。** `docs/sdk.md` 当前只有这一处 Maven 依赖示例；允许
0 处会让「依赖示例被删」变成空真通过，允许 2 处会让第二个片段绕过校验且不知道哪一处是 SDK 示例。
若未来需要写 Jackson 等其它依赖示例，应把扫描收窄到含 `yichen-pay-sdk` 的块或改为对每个 SDK
依赖块校验，而不是放宽本项计数。

**3. 为什么不把 `docs/openapi.yaml` 的 `info.version` 一起纳入。** OpenAPI 的 `info.version` 是
契约版本；`release.yml` 发布标签时只执行 Maven `versions:set`，不改 OpenAPI 文件，两者更新时机
与语义不同。若后续希望契约版本也跟项目版本联动，应单独设计发布期同步与守卫，不在本项顺手绑定。

**4. 文档与索引同步。** 新增 ADR 0243 与索引行；`docs/operations.md` 的「发布坐标必须一致」章节
补第 9 项行与 M195 说明；`AGENTS.md` 里程碑表与进度 bullet、README Roadmap、CHANGELOG
`Unreleased` 各加 M195 一条。

## 首跑实测

首跑零既有漂移（`docs/sdk.md` 三个字段与根项目 / SDK 模块逐字相同）：

```
[OK] 发布坐标一致（仓库 / workflow / Dockerfile / 文档）：
  jar 定位：Dockerfile APP_VERSION=0.1.0-SNAPSHOT，根 pom 0.1.0-SNAPSHOT
  发布镜像：APP_VERSION 由标签解析出的版本传入
  Release 资产：yichen-pay-sdk-<版本>.jar 在 release.yml 里 2 处一致
  镜像坐标：文档里 2 处真实地址，期望 ghcr.io/limengcanyu/yichen-pay
  仓库链接：文档里 8 处指向 `github.com/*/yichen-pay`，owner 均为 `limengcanyu`
  站点与仓库元数据：mkdocs.yml / pom.xml / Issue 模板共 7 个字段，均指向 `limengcanyu/yichen-pay` 与 `limengcanyu.github.io/yichen-pay/`（edit_uri 分支与 docs.yml 一致）
  SDK 依赖示例：docs/sdk.md 的 groupId / artifactId / version 共 3 个字段，与根 pom 和 sdk 模块一致
```

## 反向验证

`/tmp/m195_rev.py`，14 段检查全部通过（V0 基线 + V1–V12 变异 / 正对照 + V13 复位后基线）：

| 组 | 变异 / 正对照 | 期望 |
|---|---|---|
| V0 | 基线 | exit 0 `[OK]`，输出 SDK 依赖示例共 3 个字段 |
| V1 | `docs/sdk.md` 示例版本改成 `0.0.1-SNAPSHOT` | exit 1：`<version>` 写成旧值，应为 `0.1.0-SNAPSHOT` |
| V2 | 示例 `<groupId>` 改成 `io.github.other` | exit 1：`<groupId>` 不一致 |
| V3 | 示例 `<artifactId>` 改成 `yichen-pay-client` | exit 1：`<artifactId>` 不一致 |
| V4 | 只把根 `pom.xml` 版本升到 `0.2.0-SNAPSHOT`，示例不改 | exit 1：示例 `<version>` 旧于根 pom（同时触发 Dockerfile 项） |
| V5 | 删掉示例块里的 `<version>` 行 | exit 1：实际 0 处 + 只抽到 2 个字段（低于下限 3） |
| V6 | 删掉整个 `<dependency>` 块 | exit 1：示例应恰好 1 处，实际 0 处 |
| V7 | 追加重复的 `<dependency>` 块 | exit 1：示例应恰好 1 处，实际 2 处 |
| V8 | 删除 `docs/sdk.md` | exit 1：缺少 docs/sdk.md |
| V9 | 只把根 `pom.xml` 的 `<groupId>` 改成 `io.github.alt`，示例不改 | exit 1：示例 `<groupId>` 旧于根 pom |
| V10 | 示例块内重复写两行 `<version>` | exit 1：`<version>` 实际 2 处 |
| V11 | 把 `MIN_SDK_DOC_FIELDS` 抬到 4 | exit 1：只抽到 3 个字段（下限 4） |
| V12 | 正对照：根 pom / Dockerfile / `docs/sdk.md` 同步升到 `0.2.0-SNAPSHOT` | exit 0 `[OK]`，共 3 个字段一致 |
| V13 | 全部还原 | exit 0 `[OK]` |

## 关键取舍

- **复用 `check_release_coordinates.py` 而不是新增第 80 个脚本**：版本与坐标解析（`root_version`、
  POM 读取、origin / docs 分支）已经在该脚本里，新增独立脚本只会复制一套 POM 解析并可能与既有
  Dockerfile / SDK jar 名守卫各自漂移；
- **期望值全部从现有 POM 派生，不在脚本里写死 `io.github.rock` / `0.1.0-SNAPSHOT`**：与 ADR 0149
  「脚本跟着仓库走」一致，groupId、artifactId 或版本变更时只需同步真实 POM 与文档示例；
- **严格校验块与标签各恰好 1 处**：沿用 ADR 0165 的空真防护；缺失时明确报解析不到，而不是「未命中
  所以跳过」；
- **只守 `docs/sdk.md`，不扫全部 Markdown 里的 `<dependency>`**：README 只有安装命令，其它文档
  没有 Maven 依赖片段；全库扫描会把第三方依赖示例误当 SDK 坐标，且未来文档示例增多时需要单独维护
  豁免表。

## 已知限制

- 只校验 `docs/sdk.md` 中的 Maven 依赖示例；若未来在 README、quickstart 或其它文档增加 SDK 依赖
  片段，需要扩展本项或新增对应锚点，否则新片段会脱离守卫；
- 不校验 `docs/sdk.md` 里 `mvn -pl yichen-pay-sdk install` 命令中的模块名；模块名前缀变了但文档
  没变时本项不会报警（当前模块名由根 `pom.xml` 的 `<modules>` 另行维护）；
- 不覆盖 `docs/openapi.yaml` 的 `info.version`（见决策第 3 点），其与项目版本的一致性仍需另行
  设计；
- 发布标签时 `release.yml` 只在 runner 临时执行 `versions:set`，不会回写文档；本项守的是主分支
  `SNAPSHOT` 状态下文档示例与 POM 同步，不校验 tag 发布后文档站的版本展示。
