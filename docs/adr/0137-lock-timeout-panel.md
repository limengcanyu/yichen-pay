# ADR 0137：锁超时上总览面板，测试容器打本仓标签

## 状态

已采纳（M89）

## 背景

M88 有了计数器 `yichen_lock_timeouts_total{zone,target}` 与告警 `YichenLockTimeouts`。但告警只回答
「总量过线了」，接着说不出人真正要问的三件事：

| 问题 | 现状 | 代价 |
|---|---|---|
| 现在多少 | 告警只说 > 20，不报当前值 | 去 Prometheus 手敲 PromQL |
| 哪个 zone | 告警不区分 zone（ADR 0136 限制 4） | 手敲 `sum by (zone)` |
| 是不是在恶化 | 没有曲线，只有瞬时判断 | 反复查询、自己比时间点 |

比「多敲几次」更麻烦的是**口径不一致**：人凭印象敲成 `[5m]`、阈值凭印象写成 10，就会得出「面板没超、
告警却在响」的错误结论，然后去怀疑告警规则。面板与告警必须读同一句话。

`deploy/observability/grafana/dashboards/yichen-pay-overview.json` 目前 8 个面板，没有锁超时这一格。

另外记一条与本仓测试环境相关的事实：本机多仓并行（`jxf-boot`、`yichen-*` 等），清理 Testcontainers
孤儿容器时若用全机级过滤 `label=org.testcontainers=true`，会连带删掉别的仓正在跑的容器。归属要能分辨。

## 决策

### 1. 加在既有总览面板，不新开仪表盘

锁超时与退款卡单、对账工单同属「运行态健康」，都在同一块屏上被扫。另开一张表意味着出事时多点一次，
而 ADR 0029 决策 4「仪表盘只做一张总览」的意图正是不让面板数量成为负担。新面板排在最后一行。

### 2. 表达式与告警同口径：`sum by (zone) (increase(...[10m]))`，阈值线 20

面板的 A 查询与 `alerts.yml` 里 `YichenLockTimeouts` 的表达式**语义完全相同**（同指标、同 10 分钟窗口、
同 20 的线），只是用 `sum by (zone)` 把三行拆开。阈值参考线读同一个数：面板自己就能回答「过线了没有」，
不必回 Prometheus 再敲一遍。

### 3. 用 `increase` 不用原始计数器

计数器进程内累计、重启归零（ADR 0136 限制 1）。画原始值的话每次发布后曲线掉到 0，看起来像
「问题自己好了」；`increase` 对重置有明确语义，掉零只意味着「这段时间没发生」。

### 4. 只按 zone 拆，不按 target 拆

三条线（`api` / `console` / `recovery`）是一屏能扫完的判据，尤其是 **`recovery` 长期非零**——
它意味着有事务长期持着那一行，卡单永远不会收敛。`target`（`payment` / `refund` / `unknown`）回答的是
「哪类单据」，那是点进去、看日志或查 `pg_stat_activity` 的事；五条线画在一起，人会先数颜色再想问题。

### 5. 附带：测试容器打本仓标签，清理只按标签过滤

`AbstractPostgresIntegrationTest` 的单例容器加 `.withLabel("io.yichen.project", "yichen-pay")`，
清理命令改为：

```bash
docker rm -f $(docker ps -aq --filter "label=io.yichen.project=yichen-pay")
```

只影响本仓起的容器，`asura-*`、`yc-*`、`yichen-mall-*`、`yichen-cloud-*`、`yichen-mes-*` 一律不受影响。
本仓临时起的库（如全量 verify 用的外部 PostgreSQL）统一用 `yichen-pay-` 名字前缀，同理按前缀清理。
**不再使用全机级的 `label=org.testcontainers=true` 过滤。**

## 已知限制

1. **多实例下按 zone 求和**，看不到单个实例的分布。要按实例拆需要 `instance` 标签进 legend，
   而本地单实例用不上，暂不做。
2. **面板不区分 target**，定位到「退款被占」还是「账本被占」要回 `/actuator/prometheus` 看标签。
3. **阈值 20 在两处各写一遍**（`alerts.yml` 与面板 JSON）。改一个忘另一个就会出现面板与告警不一致，
   这正是本 ADR 想避免的问题。用 recording rule 把阈值收敛到一处是可行的正解，但要新增 Prometheus
   规则并接受「规则本身也要被监控」，暂不做，靠本文件与 `docs/operations.md` 的同步要求约束。
4. 面板只在 `docker compose --profile observability` 启动时可见，默认栈没有 Grafana。

## 验证

- JSON 合法性：`python3 -m json.tool` 解析通过；
- **真加载**：起一次性 Grafana（命名 `yichen-pay-grafana-check`，挂本仓 provisioning 与 dashboards），
  `/api/health` 为 `ok`，容器日志无 dashboard 解析错误，`GET /api/dashboards/uid/yichen-pay-overview`
  返回 9 个面板，新面板的 `expr` 与 `alerts.yml` 的窗口、阈值逐字一致；
- 校验后 `docker rm -f yichen-pay-grafana-check`，不残留；
- `mkdocs build --strict` 通过（本文进入 ADR 导航）。
