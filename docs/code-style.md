# 代码规范

本文件补充具体编码风格。金额、状态机、幂等、模块依赖等硬性约束以
[AGENTS.md](https://github.com/limengcanyu/yichen-pay/blob/main/AGENTS.md) 为准，两者冲突时以 AGENTS.md 为准。

## 适用范围

- 适用于全部 Java 模块（core / ledger / adapter / app / sdk）与 `yichen-pay-console` 前端代码
- 新增代码必须遵守；修改既有文件时保持原有风格，不顺手做全文件格式化

## 通用约定

- 注释、Javadoc、提交信息与文档用中文；标识符用英文
- 编码 UTF-8，换行 LF，行尾不留空格；由 `.gitattributes` 与 `.editorconfig` 统一约束
- Java 缩进 4 空格；TS / Vue / JSON 缩进 2 空格
- Java 单行建议不超过 120 字符，前端单行建议不超过 100 字符
- 不使用通配符 import，删除未使用的 import
- 不做与需求无关的重构、重命名和格式化，避免评审噪音

## Java

### 分层与依赖

- `api` / `console` 层只做参数校验、权限判断与 DTO 转换，业务逻辑放在 service
- service 负责事务边界与用例编排；只读查询不加 `@Transactional`
- 持久化统一用 `JdbcClient` 手写 SQL，全部参数绑定，禁止拼接用户输入
- 构造器注入、字段 `final`；不使用字段注入，不在业务代码中 `new` 服务实例

### 命名

- 控制器 `XxxController`，服务接口 `XxxService` + `XxxServiceImpl`，仓储 `JdbcXxxRepository`
- 请求 / 响应模型用 `record`，集中放在对应 `XxxViews` 或独立 record 中
- 布尔值用 `is` / `has` 前缀或明确形容词；避免无共识缩写

### 注释

- public 类与业务方法写 Javadoc，说明用途、边界以及幂等 / 事务语义
- 行内注释解释「为什么」，不复述代码字面含义
- 状态码、差异类型、错误语义在首次出现处说明取值含义

### 异常与错误

- 资源不存在抛 `NoSuchElementException`（映射 404），参数错误抛 `IllegalArgumentException`（映射 400）
- 权限问题走安全规则或 `ResponseStatusException`（403），不要用 404 掩盖越权以外的错误
- 不吞异常；不把渠道原始响应、密钥、SQL 细节返回给客户端
- 对外错误信息用中文且可操作，排查上下文写入服务端日志

### 日志

- 使用 SLF4J 参数化日志（`log.info("... {}", value)`），禁止字符串拼接
- 异常作为最后一个参数传入，保留堆栈；不要只记录 `e.getMessage()`
- 不打印密钥、Authorization、完整卡号、手机号、邮箱；必要信息脱敏后保留后四位
- 日志带业务标识（`paymentNo`、`refundNo`、`batchId`、`merchantNo`），便于按单检索
- `ERROR` 只用于需要人工介入的失败；可重试的投递失败用 `WARN`

## 前端（Vue 3 + TypeScript）

- 统一使用 `<script setup lang="ts">` 与 Composition API；全局状态用 Pinia setup store
- 单引号、不加分号、2 空格缩进，与现有代码保持一致
- 页面组件命名 `XxxView.vue`，可复用组件放 `src/components`
- 所有 HTTP 请求集中在 `src/api/*`，组件不直接使用 axios；错误统一用 `errorMessage(e)` 展示
- 类型定义放 `src/api/types.ts`，字段与后端 camelCase 保持一致
- 金额展示用 `formatAmount`，时间用 `formatTime`，状态文案与颜色集中在 `utils/format.ts`，禁止在页面内另写映射
- 权限以后端为准；`auth.isAdmin` 只用于隐藏入口和按钮，不承担安全职责
- 列表页沿用 `PageResult` + `el-pagination` 的分页约定
- 优先复用 Element Plus 与现有全局样式类（`panel`、`table-footer` 等）

## 数据库与迁移

- 迁移文件命名 `V{序号}__{snake_case}.sql`，序号单调递增；已发布的迁移禁止修改
- 表名用单数 snake_case；主键 `id`；时间字段 `created_at` / `updated_at`
- 金额字段 `*_minor BIGINT` 配 `currency CHAR(3)`；状态用 `VARCHAR` + 应用枚举，不用数据库 ENUM
- 外键列 `*_id`；索引命名 `idx_{表简称}_{列或用途}`，唯一约束用 `uq_{表}_{列}`
- 新增查询条件必须能命中索引，涉及大表时先看执行计划
- 迁移保持向前兼容：删除或重命名列分两步（先停用写入，再清理），不要在同一个版本里直接删

## 接口契约

- 改接口必须同步 `docs/openapi.yaml`，`OpenApiContractTest` 会校验路径与 HTTP 方法
- JSON 字段用 camelCase；金额字段以 `Minor` 结尾并使用最小货币单位整数；时间用 ISO-8601
- 错误响应统一为 `{"message": "..."}`

## 测试

- 后端测试分层、命名与断言要求见 AGENTS.md「测试规范」
- 新增接口至少覆盖：正常路径、越权（403）、资源不存在（404）、幂等或重复提交
- 测试数据显式构造，不依赖当前时间、执行顺序与外部网络
- 前端提交前至少通过 `npm run build`（包含 `vue-tsc` 类型检查）

## 提交与文档

- 提交信息使用 `<type>: <中文描述>`，`type` 取 `feat` / `fix` / `docs` / `test` / `chore` / `refactor`
- 一个提交只做一件事，测试与实现放在同一提交
- 架构决策写入 `docs/adr/NNNN-*.md`；里程碑完成同步 README、CHANGELOG 与 AGENTS.md 进度

## 自动化检查

本地命令：

```bash
./mvnw spotless:apply                          # 格式化 Java
./mvnw spotless:check                          # 校验 Java 格式（./mvnw verify 已包含）
./mvnw verify                                  # 测试 + 格式 + ArchUnit 架构约束
cd yichen-pay-console
npm run test                                # Vitest 单元测试
npm run lint                                # 前端 ESLint 静态检查
npm run format                              # 格式化前端 TS / Vue
npm run format:check                        # 校验前端格式
```

CI 门禁：`./mvnw -B verify`（Maven Wrapper 固定 3.10.3）执行 `spotless:check`、全量测试与 `ArchitectureTest`；
`console` 作业执行 `npm run test`、`npm run lint`、`npm run format:check` 与 `npm run build`（含 `vue-tsc` 类型检查）。
提交前先本地格式化并跑 lint，避免 CI 因格式或规则失败。

## 评审清单

- [ ] 命名、分层与依赖方向符合上述约定
- [ ] 测试已补充或更新，异常与越权路径已覆盖
- [ ] 日志未泄露敏感信息，数据库迁移向前兼容
- [ ] OpenAPI、ADR、README / CHANGELOG 已同步
- [ ] 没有混入无关改动或格式化噪音
