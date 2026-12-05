# ADR 0007：M6 标签驱动的版本与发布渠道

- 状态：已采纳
- 日期：2026-12-04

## 背景

M5 的 SDK 只能从源码安装，Docker 镜像也只能本地构建。M6 需要一个不依赖维护者本机凭据、
可重复执行的发布流程，同时避免为了发布而频繁修改主分支中的 Maven 版本。

## 决策

1. 标签格式采用 `vX.Y.Z`，允许 `vX.Y.Z-rc.N` 形式的预发布；发布 runner 校验标签
2. 主分支保持 `0.1.0-SNAPSHOT`，发布 runner 用 Versions Maven Plugin 临时切换为标签版本
3. 发布前重新执行全量测试；Docker 镜像必须先通过 Trivy 高危 / 严重漏洞扫描再推送
4. 镜像发布到 GHCR，使用精确版本标签，不自动移动 `latest`；Dockerfile 通过 `APP_VERSION` 定位发布 JAR
5. GitHub Release 自动生成变更说明，并附带 SDK 二进制 JAR 与 SHA-256 校验和
6. SDK 当前不发布 Maven Central；用户可下载 Release JAR 或继续从源码安装
7. 发布使用工作流自带的 `GITHUB_TOKEN`，权限限定为 `contents: write` 与 `packages: write`

## 取舍

- **发布提交回写主分支**：可追溯版本号，但增加机器人提交与分支权限复杂度；当前只在 runner 改版本
- **Maven Central**：接入需要 namespace 验证、签名与独立凭据，不属于本次最小发布切片
- **自动更新 latest**：使用方便，但会让部署悄然升级；当前只发布不可移动意图的精确版本标签
- **跳过发布前扫描**：复用 CI 结果更快，但标签可能指向不同提交，发布前重新扫描更可靠

## 后果

- 任意维护者推送符合约定的标签即可触发一致的测试、扫描与发布流程
- Release 中的 SDK JAR 仍需调用方自行管理 Jackson 依赖；Maven Central 可后续单独接入
- GHCR 镜像与 GitHub Release 的实际发布只能在推送标签后验证，本地演练不代替远端权限验证
