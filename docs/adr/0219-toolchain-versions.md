# ADR 0219：文档声明的基础工具链版本必须与仓库真实配置一致

## 背景

README、quickstart、code-style 里手写着一批「运行这个仓库需要什么」的环境事实：

- 「仓库自带 Maven Wrapper（`./mvnw` 固定 X）」——三份文档各写一遍；
- 「JDK N」「镜像分两阶段构建（Maven 打包 → JRE N 运行）」——文档、根 `pom.xml`、
  `Dockerfile` 两阶段基镜像、CI `setup-java` 各自写一份；
- 控制台构建由 `frontend-maven-plugin` 下载固定 Node（`<nodeVersion>`），CI 的 `console` job
  另写一份 `node-version` 直接跑 `npm run test / lint / build`。

这些数字是两份独立事实：改了一边，另一边不会让任何构建失败，但读者会按旧版本准备环境或排障。

**首跑抓到 3 处既有漂移**：M59 依赖升级已把 Maven Wrapper 升到 `3.10.3`
（`CHANGELOG.md` 的 M59 条目记录了 wrapper `3.10.3`），而三份文档仍写「固定 3.9.9」：

1. `README.md:1089`「`./mvnw` 固定 3.9.9」；
2. `docs/quickstart.md:6`「仓库自带 `./mvnw`，固定 3.9.9」；
3. `docs/code-style.md:111`「Maven Wrapper 固定 3.9.9」。

JDK 与 Node 基线当前一致（JDK 21、Node 主版本 22），但同样没有守卫。

## 决策

新增第 62 个校验脚本 `scripts/check_toolchain_versions.py`（纯标准库），四段：

- **R1 Maven Wrapper**：从 `.mvn/wrapper/maven-wrapper.properties` 的 `distributionUrl`
  解析 `apache-maven/<版本>`，必须等于文档中含 `./mvnw` 或 `Maven Wrapper` 并声明
  「固定 X」的每一处版本；
- **R2 JDK 基线**：根 `pom.xml` 的 `<java.version>`、`Dockerfile` 构建阶段
  （`maven:...-eclipse-temurin-N`）与运行阶段（`eclipse-temurin:N-jre`）、CI `setup-java`
  的 `java-version` 必须互相一致；文档中每处「JDK N」必须等于它，README 中「JRE N」必须等于
  运行镜像主版本；
- **R3 Node 基线**：`yichen-pay-app/pom.xml` 的 `<nodeVersion>` 主版本必须等于 CI
  的 `node-version`（插件下载的 Node 与 CI console job 直接跑 npm 的 Node 不能分叉）；
- **R4 自证下限（ADR 0165）**：Wrapper 文档声明 ≥ 3 处、JDK 文档声明 ≥ 3 处、JRE 文档声明
  ≥ 1 处；任何源配置解析不到（如 `<java.version>` 缺失、Dockerfile 运行阶段不是
  `eclipse-temurin`、CI 版本声明不是恰好 1 处）或文档声明数低于下限退出码 2，
  业务不一致退出码 1。

只扫描面向使用者的文档（`README.md`、`CONTRIBUTING.md`、`docs/*.md`）；`docs/adr/` 是历史决策、
`CHANGELOG.md` 是当时记录，`README.md` 的 `## Roadmap` 章节是历史记录，都不改动也不校验
（CHANGELOG 里「固定 Maven 3.9.9」是 M0 时期的真实记录，保留）。

**同轮修法**：三份文档的「固定 3.9.9」改成「固定 3.10.3」。

## 现状盘点（首跑实测）

| 项 | 实测 |
|---|---|
| Maven Wrapper | `3.10.3`（`maven-wrapper.properties`），文档 3 处声明 |
| JDK | `21`（根 pom `<java.version>` == Dockerfile 构建 21 / 运行 21 == CI 21），文档 JDK 3 处、JRE 1 处 |
| Node | 插件 `v22.23.2`（主版本 22）== CI `node-version: '22'` |
| 首跑不一致 | 3 处：三份文档把 Wrapper 固定版本写成 3.9.9 |

## 反向验证

变异逐段断言退出码与命中串（`/tmp/m171_rev.py`，十八段全红 + 基线绿 + 复位后绿）：

| # | 变异 | 期望 |
|---|---|---|
| V1 | README 固定版本 3.10.3 → 3.9.9 | exit 1 / R1 README.md |
| V2 | quickstart 固定版本 3.10.3 → 3.9.9 | exit 1 / R1 docs/quickstart.md |
| V3 | code-style 固定版本 3.10.3 → 3.9.9 | exit 1 / R1 docs/code-style.md |
| V4 | `maven-wrapper.properties` 3.10.3 → 3.11.0（源变文档不变） | exit 1 / R1 |
| V5 | 根 pom `<java.version>` 21 → 22 | exit 1 / R2 |
| V6 | Dockerfile 运行镜像 21-jre → 17-jre | exit 1 / R2 |
| V7 | Dockerfile 构建镜像 temurin-21 → temurin-17 | exit 1 / R2 |
| V8 | CI `java-version` 21 → 17 | exit 1 / R2 |
| V9 | README「JDK 21」→「JDK 22」 | exit 1 / R2 README.md |
| V10 | quickstart「JDK 21」→「JDK 17」 | exit 1 / R2 docs/quickstart.md |
| V11 | CONTRIBUTING「JDK 21」→「JDK 17」 | exit 1 / R2 CONTRIBUTING.md |
| V12 | README「JRE 21」→「JRE 17」 | exit 1 / R2 README.md |
| V13 | 插件 `<nodeVersion>` v22.23.2 → v24.1.0 | exit 1 / R3 |
| V14 | CI `node-version: '22'` → '20' | exit 1 / R3 |
| V15 | quickstart 删掉「固定 3.10.3」声明（Wrapper 声明 3→2 处） | exit 2 / 解析退化 |
| V16 | 根 pom 删掉 `<java.version>` | exit 2 / 解析退化 |
| V17 | Dockerfile 运行阶段 `FROM` 改成 `openjdk:21` | exit 2 / 解析退化 |
| V18 | 三份文档删掉「JDK 21」的数字（JDK 声明 3→0 处） | exit 2 / 解析退化 |

## 关键取舍

- **只校验「显式写出来的声明」**：文档写「JDK 21」就查它；「Maven 3.9+（可选）」说的是
  自备 Maven 的最低门槛，不是 Wrapper 固定版本，不强行比对（`3.10.3` 仍满足 `3.9+`）。
- **Dockerfile 构建阶段不比对 Maven 版本**：基础镜像 `maven:3.9-eclipse-temurin-21` 用的是发行版
  自带的 `mvn`，不是仓库的 `./mvnw`；两者是不同构建路径，只比对 JDK 主版本，不把镜像 Maven
  版本绑到 Wrapper 上。
- **JDK 只比主版本**：`pom.xml` 的 `<java.version>` 与 Dockerfile 的 `temurin:21`、CI 的
  `java-version: '21'` 都是主版本口径；文档写的也是主版本，按主版本比较避免逼所有位置写补丁号。
- **历史文档不回写**：`CHANGELOG.md`、`docs/adr/` 与 `README.md` 的 `## Roadmap` 章节保留当时的事实，
  不纳入扫描；否则每次升级都去改历史记录，会丢失「当时为什么这么写」的证据。

## 已知限制

- 不校验文档中「Maven 3.9+」这类下界声明是否仍兼容 Wrapper 版本；
- 不校验 `Dockerfile` 构建阶段的 Maven 发行版版本（只校验 JDK 主版本），也不校验镜像 digest 是否过期；
- Node 只比对主版本（插件 `v22.23.2` 与 CI `'22'`），不比对补丁号；
- 只扫描 `README.md`（跳过 `## Roadmap`）、`CONTRIBUTING.md`、`docs/*.md`，不扫描 `docs/adr/`、
  `CHANGELOG.md` 或其他目录。

## 影响

- 新增第 62 个校验脚本 `scripts/check_toolchain_versions.py`，接进 CI 的 `docs` job（紧随
  `check_alert_doc_facts.py`）；
- 修正三份文档的 Maven Wrapper 固定版本 3.9.9 → 3.10.3：`README.md`、`docs/quickstart.md`、
  `docs/code-style.md`；
- `docs/operations.md` 新增本节说明；脚本总数 61 → 62，登记簿分布 `docs` 26 + `console` 36、
  序号 26–62；
- `.github/workflows/ci.yml` 登记簿注释 61 → 62，新增「校验文档声明的工具链版本与仓库配置一致」步骤；
- `docs/adr/index.md`、`AGENTS.md`、`README.md`、`CHANGELOG.md` 同步。