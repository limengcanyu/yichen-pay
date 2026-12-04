# GitHub Copilot 指令

遵循仓库根目录的 [AGENTS.md](../AGENTS.md)。

要点：

- Java 21 / Maven 多模块，包名 `io.github.rock.yichen.pay.*`
- 金额用 `long` 最小货币单位，禁止浮点
- 状态变更必须通过状态机校验
- `yichen-pay-core` 不引入 Spring / JPA / Jackson
