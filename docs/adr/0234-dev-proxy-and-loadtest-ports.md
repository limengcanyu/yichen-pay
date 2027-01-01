# ADR 0234：应用端口剩余手抄面必须单一来源——控制台开发代理、压测默认地址与路径守卫端口参数化

## 背景

ADR 0231 把 `application.yml` 的 `server.port` 对齐到镜像、编排、观测栈、`smoke.sh` / `e2e.sh`、
OpenAPI 与运维 / README / SDK / 安全审计里的部署工件，但明确把控制台开发端口（5173）与其他辅助
位置留在判据外。继续盘点仓库里现行端口引用，仍有以下位置各自手抄且静默失效：

| 位置 | 手抄内容 | 不跟着改的后果 |
|---|---|---|
| `yichen-pay-console/vite.config.ts` | `server.port: 5173` 与代理 `/api` 的 `target: 'http://localhost:8080'` | 改开发端口后 README / quickstart 仍把开发者引到旧地址；改 `server.port` 后 `npm run dev` 的 `/api` 代理打旧端口，前端请求全部失败，但构建与单测仍绿 |
| `scripts/load-test.js` | 默认 `BASE_URL` 写死 `http://localhost:8080` | 改应用端口后 k6 压测默认连旧端口，请求全部失败，看起来像压测环境没起来 |
| `README.md` | `npm run dev # http://localhost:5173，/api 代理到 8080`、k6 Docker 示例 `host.docker.internal:8080`、Compose 说明「8080 直接对外暴露」 | 照文档启动前端或压测会连错端口；安全提示里的暴露端口过期 |
| `docs/quickstart.md` | 「访问 `http://localhost:5173`，`/api` 会代理到 8080」「服务默认监听 `8080`」 | 新人第一份文档同时写错开发端口与应用端口 |
| `docs/security-audit.md` | H-1 / M-3 两处裸 `8080` 文案 | 审计报告描述的暴露面与实际端口不一致 |
| `scripts/check_actuator_path.py` / `scripts/check_context_path.py` | `COMPOSE_PATH` 正则写死 `localhost:8080(/...)` | 改应用端口后两个路径守卫从 compose healthcheck 解析不到路径，构建假红；若为绕开假红把正则改成跳过，则路径守卫本身静默失效 |

ADR 0231 的 R5 是精确锚点，不会自动发现新增的文档端口说明；ADR 0211 / 0212 的端口扫描只认
「带路径的 `localhost:PORT`」，故意跳过裸 `http://localhost:5173` 与散文里的 `8080`。因此这些
位置改动任何一处都不会让现有守卫变红。

## 决策

不新增校验脚本，继续扩展第 74 个脚本 `scripts/check_server_port.py`——端口事实仍只有一份守卫，
新加 R7：

- **开发端口单源**：`yichen-pay-console/vite.config.ts` 的 `server` 段必须恰好 1 处
  `port: <整数>` 且在 1..65535，取它作为唯一 `dev_port`；取不到 / 重复 / 越界 / 文件缺失按解析退化
  退出码 2；
- **代理目标**：`vite.config.ts` 的 `/api` 代理 `target` 必须恰好 1 处
  `http://localhost:端口`，端口等于 `server.port`；
- **压测默认地址**：`scripts/load-test.js` 的 `const BASE = __ENV.BASE_URL || 'http://localhost:端口';`
  恰好 1 处，端口等于 `server.port`；
- **混合锚点**：`README.md` 的 `npm run dev` 注释与 `docs/quickstart.md` 的开发地址句各恰好命中
  1 次，捕获组 1 等于 `dev_port`、捕获组 2 等于 `server.port`；
- **应用端口文档锚点**：`README.md` 的 k6 Docker `host.docker.internal:端口` 与「直接对外暴露」
  句、`docs/quickstart.md` 的「服务默认监听端口」、`docs/security-audit.md` 的 H-1 / M-3 两处裸
  端口文案各恰好命中 1 次且端口等于 `server.port`；
- **R7 自证下限（ADR 0165）**：开发端口事实 ≥ 3（Vite 配置 + README + quickstart）、应用端口
  消费者 ≥ 9（Vite 代理 + load-test + 两条混合锚点的代理组 + 五条应用文档锚点）；任一项低于下限
  或解析退化退出码 2，锚点命中 0 / ≥ 2 次或端口不一致退出码 1；
- **路径守卫端口参数化**：`check_actuator_path.py` 与 `check_context_path.py` 的 `COMPOSE_PATH`
  从 `localhost:8080(/...)` 改为 `localhost:(\d+)(/...)`，只取路径组（group 2）做路径比对；端口
  数值仍由 `check_server_port.py` 单独守，不在路径守卫里重复维护第二份端口事实。

R1–R5 的既有判据与计数不变，脚本输出追加开发端口与消费者计数，CI 位置仍是 docs job（不新增脚本
与步骤，脚本总数仍为 75）。

## 首跑实测

首跑零既有漂移（`server.port=8080`、`vite server.port=5173`；开发端口 3 处 / 应用端口消费者 9 处
全部一致），输出：

```
[OK] 服务端口单一来源：server.port=8080；Dockerfile EXPOSE 1 处 / compose 3 项 / 观测栈 app 端口 3 处 / 脚本默认端口 3 处 / 文档端口 13 处 / OpenAPI servers 1 处 / 安全审计 3 处 / 开发端口 5173（3 处）/ 应用端口消费者 9 处均一致
```

## 反向验证

`/tmp/m186_rev.py`，29 段检查全通过（基线 3 段 + V1–V19 + P1–P2 + T1–T2 + 复位 3 段）：

| # | 变异 | 期望 |
|---|---|---|
| V1 | `vite.config.ts` `server.port` 5173→5174 | exit 1 |
| V2 | `vite.config.ts` `/api` 代理 target 8080→8081 | exit 1 |
| V3 | `scripts/load-test.js` 默认 `BASE_URL` 8080→8081 | exit 1 |
| V4 | `README.md` `npm run dev` 注释开发端口 5173→5174 | exit 1 |
| V5 | `README.md` `npm run dev` 注释代理端口 8080→8081 | exit 1 |
| V6 | `docs/quickstart.md` 开发地址 5173→5174 | exit 1 |
| V7 | `docs/quickstart.md` 代理端口 8080→8081 | exit 1 |
| V8 | `docs/quickstart.md` 服务默认监听 8080→8081 | exit 1 |
| V9 | `README.md` k6 Docker `host.docker.internal:8080`→8081 | exit 1 |
| V10 | `README.md`「8080 直接对外暴露」→8081 | exit 1 |
| V11 | `docs/security-audit.md` H-1 裸端口 8080→8081 | exit 1 |
| V12 | `docs/security-audit.md` M-3 裸端口 8080→8081 | exit 1 |
| V13 | `vite.config.ts` 删掉 `server.port` | exit 2 |
| V14 | `vite.config.ts` `server.port` 改成 0（越界） | exit 2 |
| V15 | `vite.config.ts` 删掉 `/api` 代理 target | exit 1 |
| V16 | `scripts/load-test.js` 默认地址表达式被删 | exit 1 |
| V17 | `README.md` 的开发注释重复出现 | exit 1 |
| V18 | 缺失 `vite.config.ts` | exit 2 |
| V19 | 只把 compose healthcheck 的 8080 改成 8081：端口守卫 exit 1，两个路径守卫仍 exit 0（不再写死 8080 假红） | 分别 1 / 0 / 0 |
| P1 | 正对照：Vite / README / quickstart 的 5173 同步改 5174，端口 + quickstart + README 守卫全绿 | exit 0 |
| P2 | 正对照：16 个工件 8080 同步改 8081，端口 + 两个路径守卫 + quickstart + README 守卫全绿 | exit 0 |
| T1 | `MIN_DEV_PORTS` 抬到 999 | exit 2 |
| T2 | `MIN_CONSUMER_PORTS` 抬到 999 | exit 2 |

## 关键取舍

- **扩展 `check_server_port.py` 而不是新增脚本**：R7 与 R1–R5 守的是同一件「端口单一来源」，放
  同一守卫可避免两个脚本互相覆盖又各自维护锚点；脚本总数、CI 步骤与登记簿不变；
- **开发端口以 `vite.config.ts` 为单源**：README / quickstart 里的 `5173` 是给开发者的入口，
  真正的监听端口由 Vite 配置决定，因此 R7 把两者比到一起，而不是从文档反推；
- **精确锚点而非全局扫描 `8080` / `5173`**：README 与运维文档里存在大量历史数量叙述（M183 的
  「首跑零漂移」等）和合法的显式覆盖示例（`PORT=18080`、`BASE_URL=http://localhost:18080`），
  全局替换会误伤；每个现行位置用精确锚点并要求恰好命中 1 次，新增位置需显式登记；
- **路径守卫只取路径不校验端口**：`check_actuator_path.py` / `check_context_path.py` 的职责是
  base-path / context-path，端口值由 `check_server_port.py` 守；把正则端口参数化即可消除假红，
  不在两个旧脚本里再复制一份期望端口。

## 已知限制

- 只做静态核对，不实际执行 `npm run dev`、Vite 代理转发或 k6 压测；发现端口不一致仍需真跑一次
  开发服务器与压测验证；
- `vite.config.ts` 用正则读取 `server` 段里的 `port` 与 `/api` 代理 `target`，若以后把配置拆到
  单独文件、改用变量或动态生成，需要同步扩展解析逻辑；
- 不覆盖 `docs/operations.md`、README 未来新增的端口说明；新增现行端口位置时必须同步扩充
  `MIXED_PORT_ANCHORS` / `APP_DOC_ANCHORS`；
- 仍不校验 `scripts/smoke.sh` 的 `PORT=18080`、README / 运维文档里的 `BASE_URL=http://localhost:18080`
  这类显式覆盖示例（它们是合法用法，不是默认值）。
