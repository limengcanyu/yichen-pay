# ADR 0008：升级 Spring Boot 4 以清除高危依赖漏洞

- 状态：已采纳
- 日期：2026-12-05

## 背景

M6 引入的 Trivy 镜像扫描在 `0.1.0` 发布前连续失败。扫描报告显示 5 条 HIGH/CRITICAL：

| 组件 | 级别 | 修复基线 |
|---|---|---|
| spring-webmvc | CRITICAL | 7.0.9 |
| spring-webmvc | HIGH | 6.2.19 / 7.0.8 |
| tomcat-embed-core | CRITICAL | 10.1.35 |
| tomcat-embed-core | HIGH | 10.1.34 |
| jackson-core | HIGH | 2.18.8 / 2.21.4 |

项目当时使用 Spring Boot 3.3.5（Spring 6.1.14、Tomcat 10.1.31、Jackson 2.17.2）。
Spring 6.2 最新补丁 6.2.19 只覆盖其中 4 条，CRITICAL 的 spring-webmvc 漏洞仅在 Spring 7 修复。

## 决策

1. 升级到 Spring Boot 4.1.3，实际解析为 Spring Framework 7.0.11、Tomcat 11.0.27、Jackson 2.21.8
2. 保留 Testcontainers 1.21.4：2.0 修改了 artifact 命名，与本次安全修复无关，避免扩大迁移面
3. 应用继续使用 Jackson 2 序列化 outbox 负载，显式注册 Jackson 2 `ObjectMapper`；
   其余 Web 序列化由 Boot 4 默认的 Jackson 3 承担
4. 按 Boot 4 的模块化调整依赖与测试：
   - 新增 `spring-boot-flyway`，否则迁移不再自动执行
   - `TestRestTemplate` 迁移到 `spring-boot-resttestclient`，并需 `@AutoConfigureTestRestTemplate`
   - `@AutoConfigureObservability` 由 `@AutoConfigureMetrics` 取代，依赖 `spring-boot-starter-micrometer-metrics-test`
   - 移除显式 `junit-bom`，改由 Boot 4 管理 JUnit 6；surefire 升至 3.5.6
5. 升级后执行全量测试并重新扫描镜像，扫描通过才允许发布

## 取舍

- **只升到 Boot 3.5**：改动更小，但无法修复 CRITICAL，只能做风险接受，与发布门禁冲突
- **迁移到 Testcontainers 2.0**：与安全修复无关，命名与 API 变更会增加回归面，暂缓
- **全面迁移到 Jackson 3**：可以去掉双版本共存，但当前 Jackson 2 序列化仅用于 outbox，迁移收益有限
- **忽略漏洞**：会削弱门禁可信度，且无法证明运行时不受影响

## 后果

- 镜像不再包含上述 5 条 HIGH/CRITICAL 漏洞，发布门禁可以真实通过
- 应用同时携带 Jackson 2 与 Jackson 3；SDK 保持 Jackson 2，调用方需自行管理依赖
- 后续可单独评估 Testcontainers 2.0 与 Jackson 3 的完整迁移
