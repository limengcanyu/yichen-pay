# 易宸 Yichen Pay

> 开源支付编排与账务内核，让「钱对得上」成为默认行为。

易宸（Yichen Pay）是面向 SaaS 收款场景的开源支付基础设施，解决的核心问题不是「把支付接口调通」，
而是「钱不能算错」。

## 核心能力

- **支付编排**：多渠道统一接入、路由、重试与降级，业务代码不感知渠道差异
- **账务内核**：复式记账，每笔资金变动借贷必相等
- **对账能力**：业务单、渠道单、资金流水三方核对，差错有独立处理流程

## 模块

| 模块 | 职责 | 依赖 |
|---|---|---|
| `yichen-pay-core` | 领域模型、状态机、端口定义，无框架依赖 | 无 |
| `yichen-pay-ledger` | 复式记账模型 | core |
| `yichen-pay-app` | 应用服务（用例编排） | core、ledger、adapter-stripe |
| `yichen-pay-adapter-stripe` | Stripe 渠道适配器 | core |
| `yichen-pay-sdk` | Java 客户端与 Webhook 验签工具 | 无 |

## 从哪里开始

- [快速开始](quickstart.md)：本地运行、Docker 部署与演示请求
- [API 参考](api.md)：OpenAPI 契约、错误码与端点列表
- [领域模型](domain-model.md) / [状态机](state-machine.md)：数据与状态约束
- [架构决策](adr/index.md)：技术选型与关键取舍
- [安全审计](security-audit.md)：风险结论与部署约束

## 合规声明

本项目是**技术中间件**，不提供支付业务，不涉及资金存管、清算与备付金。
接入方须自行取得所在地要求的支付业务资质，并独立承担合规责任。
