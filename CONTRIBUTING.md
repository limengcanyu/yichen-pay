# 贡献指南

感谢参与易宸（Yichen Pay）。本项目是支付编排与账务内核，正确性与可审计性优先于开发速度。

开始之前请先完整阅读 [AGENTS.md](AGENTS.md)，它是编码约定与架构边界的唯一事实来源。
具体代码风格、前端约定与评审清单见 [docs/code-style.md](docs/code-style.md)。

## 开发环境

- JDK 21（本机默认 JDK 若非 21，先 `export JAVA_HOME=$(/usr/libexec/java_home -v 21)`）
- Maven 3.9+（可选；直接用仓库自带 `./mvnw` 即可）
- Docker（Testcontainers 集成测试与本地 PostgreSQL 需要）

```bash
docker compose up -d
./mvnw test
```

集成测试的 PostgreSQL 容器带 `io.yichen.project=yichen-pay` 标签。构建被中断留下的孤儿容器按标签清理，
**不要用全机级的 `label=org.testcontainers=true`**——本机可能同时有别的项目在跑测试：

```bash
docker rm -f $(docker ps -aq --filter "label=io.yichen.project=yichen-pay")
```

## 流程

1. Fork 仓库并从 `main` 切出功能分支，例如 `feat/refund-retry`
2. 小步提交，提交信息使用 `<type>: <中文描述>`，`type` 取 `feat` / `fix` / `docs` / `test` / `chore`
3. 提交 PR 前确保 `./mvnw verify` 通过；前端运行 `npm run format:check` 与 `npm run build`；涉及文档时运行 `mkdocs build --strict`
4. PR 描述写清动机、行为变化与验证方式，并关联对应 Issue

## 硬性要求

- 每个新能力必须配套测试；测试失败先读第一条错误，不盲目重跑
- 金额只用最小货币单位的整数（`Money`），禁止浮点
- 状态迁移必须走白名单；修改状态机要同步 `docs/state-machine.md` 与测试
- 所有写入口必须带幂等键，数据库唯一索引兜底
- `yichen-pay-core` 禁止依赖 Spring、JPA、Jackson 等框架
- 架构决策写入 `docs/adr/NNNN-*.md`，不要只体现在代码里
- 不做未被要求的重构，保持改动最小

## 文档与契约

- HTTP 契约：`docs/openapi.yaml`，改接口必须同步，否则 `OpenApiContractTest` 会失败
- 文档站：`mkdocs serve` 本地预览；`mkdocs build --strict` 必须通过
- 项目进度与下一步：更新 `AGENTS.md` 对应章节

## 安全

不要通过公开 Issue 报告安全漏洞，请按 [SECURITY.md](SECURITY.md) 私下报告。

## 行为准则

参与本项目即表示同意遵守 [CODE_OF_CONDUCT.md](CODE_OF_CONDUCT.md)。
