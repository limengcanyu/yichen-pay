## 变更说明

<!-- 说明动机、行为变化与关键取舍 -->

## 关联 Issue

<!-- 例如：Closes #12 -->

## 验证方式

<!-- 列出实际执行的命令与结果 -->

- [ ] `mvn test` 通过
- [ ] `docker compose build` 通过（涉及部署时）
- [ ] `mkdocs build --strict` 通过（涉及文档时）

## 检查清单

- [ ] 已阅读 `AGENTS.md` 与相关 docs
- [ ] 新增/修改逻辑有对应测试
- [ ] 状态机变更已同步 `docs/state-machine.md`
- [ ] 接口变更已同步 `docs/openapi.yaml`
- [ ] 架构决策已写入 `docs/adr/`
- [ ] 未提交 `target/`、`.idea/`、密钥或日志
