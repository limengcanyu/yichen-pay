# CLAUDE.md

本项目的 AI 协作规范统一维护在 [AGENTS.md](AGENTS.md)，请完整阅读后再修改代码。

关键约定速记：

- 金额只用「分」的整数，禁止浮点
- 状态迁移必须走白名单，先校验后赋值
- `yichen-pay-core` 保持纯 Java，不引入框架
- 改状态机要同步 `docs/state-machine.md` 与测试
