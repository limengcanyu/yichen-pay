# 0087 前端依赖主版本升级的路线与边界

## 状态

已接受（M60-1、M60-2、M60-3 均已实施）

## 背景

M59-1 引入 Dependabot 后，`/yichen-pay-console` 在首轮就开出三个跨主版本的 PR：

| PR | 内容 | 跨度 |
|---|---|---|
| #12 | `vue` 3.5.13→3.5.48、`vue-router` 4.5→5.7.6、`pinia` 2.3→4.1.1、`vue-tsc` 2.2→3.4.3 | 运行时与类型检查，两个主版本 |
| #14 | `vite` 6.4→8.4.4、`@vitejs/plugin-vue` 5.2→6.1.2、`vitest` 2.1→5.1.2、`eslint` 9.39→10.17、`eslint-plugin-vue` 9.33→10.13、`typescript` 5.6.3→7.1.2、`prettier` 3.10.2→3.10.3 | 构建、测试、lint、类型，四个主版本 |
| #17 | `jsdom` 25.0.1→31.3.0 | 六个主版本 |

本地合并 #12 时 `npm ci` 直接失败，暴露了这些包之间的硬约束：

```text
peerOptional vite@"^7.3.0 || ^8.0.0" from vue-router@5.7.6
```

同一次查询还发现两条更硬的边界：

- `typescript-eslint`（当前 8.76.0，最新 8.77.0）的 peer 是 `typescript >=4.8.4 <6.1.0`，
  **TypeScript 7 在它任何已发布版本里都不可用**。而本项目 `npm run lint` 依赖它。
- `vue-router@5` 的 peer 还要求 `pinia ^3.0.4 || ^4.0.2`，即 `pinia 2` 与 `vue-router 5` 不能共存。

也就是说，Dependabot 的「升级链分组」在这里不够细：`vue-router` 属于运行时组，却依赖构建组的
`vite` 版本。照 PR 单组合并必然破 peer；三组一起合则把「升级」与「改代码」混成一坨，出问题无法定位。

## 决策

### 1. 按依赖方向拆三个里程碑，一次只升一层

| 里程碑 | 内容 | 前置 |
|---|---|---|
| M60-1 | `vite` 8、`@vitejs/plugin-vue` 6、`vitest` 5、`jsdom` 31 | 无 |
| M60-2 | `vue` 3.5.48、`vue-router` 5、`pinia` 4、`vue-tsc` 3 | M60-1（`vue-router 5` 要求 `vite ≥7`） |
| M60-3 | `eslint` 10、`eslint-plugin-vue` 10 | 无（但排在 M60-2 之后，便于一次只看 lint 的报错） |

每一层单独走「改 `package.json` → `npm install` 更新锁文件 → `npm run test` / `lint` / `format:check` /
`build` 四项全绿 → 提交」，四项里任意一项红就当场修，不带病进下一层。

### 2. TypeScript 暂不升到 7，由 Dependabot 显式忽略

`typescript-eslint` 的 peer 上限 `<6.1.0` 是上游硬约束，不是本项目能绕过的：升到 TS 7 会让
`npm run lint` 在 `npm ci` 阶段就 ERESOLVE 失败。TS 7 是原生重写版本，`vue-tsc` 对它的支持也尚无
明确承诺。因此 `dependabot.yml` 的 npm 段加 `ignore: dependency-name: typescript,
update-types: [version-update:semver-major]`，等 `typescript-eslint` 与 `vue-tsc` 都声明支持后再评估。

### 3. `jsdom` 随 M60-1 一起升，因为它只服务于 `vitest` 的 `environment: 'jsdom'`

`jsdom` 25→31 跨六个主版本，但它在项目里唯一的角色是给单元测试提供 DOM。它和 `vitest` 同属测试栈，
放在同一层升级，出问题只在一个面（测试环境）暴露，比拆开做两次更容易定位。

## 不做

- **不做一次性整组合并**：三组加起来的 diff 会同时触碰构建配置、路由、状态管理、lint 规则与类型检查，
  任何一处红都要在一堆变更里二分定位，违反「一次只做一个组件」。
- **不强行升 TypeScript 7**：见决策 2。
- **不为兼容新版本的 peer 约束去 `--legacy-peer-deps` 或 `--force`**：那只是把冲突藏进
  `node_modules`，`npm ci` 在 CI 上仍会失败，等于把问题推迟到合并之后。
- **不改用 pnpm / yarn 的宽松解析**：换包管理器解决的是解析策略，不是版本真实不兼容。

## 后果

- 三个 PR 不会以「一键合并」的方式关闭，而是随对应里程碑的 `package.json` 变更由 Dependabot 自动关闭；
  在里程碑完成前它们保持 open，作为待办的可见提醒。
- 每次升级只动一层，四项检查的失败原因面窄，修起来有明确方向（如 M60-1 的失败只会来自构建或测试环境）。
- `vite 8` 要求 `node ^20.19.0 || >=22.12.0`，项目里有**两个** node 来源必须同步升级：
  CI 的 `actions/setup-node`（已从 `20` 改 `22`）与 `yichen-pay-app/pom.xml` 中
  `frontend-maven-plugin` 的 `nodeVersion`（`v20.18.1` → `v22.23.2`，`npmVersion` → `10.9.8`）。
  只改前者时 `console` job 会绿，但 `docker` job 在镜像内 `mvn -DskipTests package` 阶段失败
  （run 139 实测）。
- `eslint-plugin-vue@10` 需要显式的 `vue-eslint-parser ^10.5.1`：它不在依赖树里自动满足，
  必须写进 `devDependencies`，否则 `npm install` 阶段就 ERESOLVE（M60-3 实测）。
- 已知限制：`vue-router 5` 的 breaking change 尚未逐条核对（本项目只用 `createRouter` /
  `createWebHistory` / `beforeEach` / `:pathMatch(.*)*` 等基础能力，风险集中在守卫返回值与类型），
  M60-2 实施时以四项检查为准。
