# AGENTS.md

本文件是本项目的 AI 协作入口。任何 AI 编码工具在修改代码前，应先完整阅读本文件。

## 项目是什么

易宸（Yichen Pay，仓库 `yichen-pay`）是一个开源支付编排与账务内核，面向 SaaS 收款场景。

- **支付编排**：多渠道统一接入、路由、重试与降级
- **账务内核**：复式记账，每笔资金变动借贷必须平衡
- **对账**：业务单、渠道单、资金流水三方核对

一句话：本项目解决的是「钱不能算错」，不是「把支付接口调通」。

## 合规红线（不可突破）

- 本项目是技术中间件，不做资金存管、清算、备付金
- 不实现「平台代收再分给商户」的二清逻辑
- 不存储卡号、CVV、完整 PAN，只允许保存渠道返回的 token
- 不添加任何为绕过监管而存在的功能

## 技术栈

| 项 | 选择 |
|---|---|
| 语言 | Java 21 |
| 构建 | Maven 3.9+，多模块 |
| 框架 | Spring Boot 3（M1 引入，领域层保持纯 Java） |
| 数据库 | PostgreSQL |
| 缓存与锁 | Redis |
| 测试 | JUnit 5 |
| 许可证 | Apache-2.0 |

## 模块与依赖方向

```
yichen-pay-core  ←  yichen-pay-ledger
                 ←  yichen-pay-app
                 ←  yichen-pay-adapter-stripe
```

- `yichen-pay-core`：领域模型、状态机、端口接口，**禁止依赖任何框架**
- `yichen-pay-ledger`：复式记账模型
- `yichen-pay-app`：用例编排
- `yichen-pay-adapter-stripe`：渠道适配器

禁止反向依赖：core 不得 import app、adapter 或 ledger。

## 包名

```
io.github.rock.yichen.pay.<module>.<layer>
```

## 核心领域模型

| 聚合 | 状态 |
|---|---|
| `PaymentOrder` 支付单 | 已实现 |
| `RefundOrder` 退款单 | 已实现 |
| `JournalEntry` 记账凭证 | 已实现 |
| `Subscription` 订阅 | M1 |
| `Invoice` 账单 | M1 |

详见 `docs/domain-model.md`。

## 硬性编码规则

1. **金额**：`long` 最小货币单位（分），禁止 `double` / `float`，统一用 `Money` 值对象
2. **状态**：只能走 `PaymentStatus` / `RefundStatus` 白名单；先 `ensureTransition` 校验，再赋值
3. **不变量**：在值对象或聚合构造器中校验（非空、非负、借贷平衡），不要散落在 service 层
4. **幂等**：所有写入口必须带幂等键，最终由数据库唯一索引兜底
5. **领域层纯净**：core 模块不得引入 Spring、JPA、Jackson 等
6. **语言**：注释和文档用中文，标识符用英文
7. **测试**：JUnit 5，测行为不测实现；新增状态迁移必须配套用例
8. **提交物**：不提交 `target/`、`.idea/`、`*.iml`
9. **架构决策**：新决策写入 `docs/adr/NNNN-*.md`
10. **状态机变更**：必须同时改代码、`docs/state-machine.md` 和测试

## 常用命令

```bash
mvn test                                                    # 全部测试
mvn -pl yichen-pay-core test                                # 单模块测试
mvn -pl yichen-pay-core -Dtest=PaymentOrderTest test        # 单个测试类
mvn package -DskipTests                                     # 打包
```

## 文档索引

- `README.md`：定位、合规声明、Roadmap
- `docs/domain-model.md`：聚合、字段、不变量、幂等规则
- `docs/state-machine.md`：支付、退款、订阅三张状态机
- `docs/adr/`：架构决策记录

## 当前进度

- **M0 完成**：Maven 骨架、领域模型、状态机、20 个单元测试
- **M1 进行中**：Spring Boot 接入、PostgreSQL 表结构与仓储、Stripe 测试模式端到端、Demo 接口

## 与 AI 协作的约定

- 改代码前先读相关 docs 和既有实现，不要凭空新增抽象
- 保持改动最小，不做未被要求的重构
- 每个新能力配套测试；测试失败先读第一条错误
- 不确定的架构选择先提出来，写 ADR 再实施
