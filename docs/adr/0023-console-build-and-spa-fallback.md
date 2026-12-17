# ADR 0023：控制台构建接入与 SPA 深链回退

- 状态：已采纳
- 日期：2026-12-15

## 背景

控制台静态资源输出到 `yichen-pay-app/src/main/resources/static/`，该目录被 `.gitignore` 忽略，
只能由开发者手动执行 `npm run build` 生成。`Dockerfile` 只执行 `mvn package`，CI 与发布流水线
都是全新 checkout，构建上下文里没有前端产物，因此发布镜像打开 `/` 是 404；本地能跑只是因为
工作区残留了旧产物，构建结果依赖未跟踪文件，不可复现。

另一个问题是 SPA 深链回退由 `ConsoleSpaController` 手写路径清单维护，只覆盖了部分前端路由。
新增「我的 API Key」「Webhook 投递」「审计日志」页面后清单没有同步，用户在这三个页面刷新会 404。

## 决策

1. **由 Maven 统一构建控制台**
   - `yichen-pay-app` 引入 `frontend-maven-plugin`，绑定 `generate-resources`，依次执行
     `install-node-and-npm`、`npm ci`、`npm run build`
   - Node 由插件下载到模块 `target/`，不要求构建机预装 Node
   - 产物路径保持 `vite.config.ts` 现有的 `../yichen-pay-app/src/main/resources/static`，
     紧随其后的 `process-resources` 会自动打进 jar，`spring-boot:run` 与测试行为不变
   - 新增 `-Dskip.console=true` 跳过前端构建，仅用于只跑后端测试的场景

2. **镜像构建不依赖本地产物**
   - `.dockerignore` 排除 `yichen-pay-console/node_modules`、`yichen-pay-app/src/main/resources/static`
     与 `yichen-pay-console/dist`，避免把开发者工作区的旧产物带进镜像
   - 镜像内仍由同一条 `mvn package` 生成控制台，保证「本地构建 = CI 构建 = 发布镜像」
   - Docker 构建挂载 `/root/.npm` 缓存，减少重复下载

3. **SPA 回退改为资源解析器，不再维护路由清单**
   - 新增 `ConsoleWebConfig`，为 `/**` 配置 `PathResourceResolver` 子类
   - 请求命中真实静态资源则原样返回；否则仅当路径不属于 `api/`、`actuator/` 且不含扩展名时
     回退 `index.html`，其余仍按 404 处理
   - 删除 `ConsoleSpaController`，新增前端页面无需再改后端

4. **测试**
   - `SpaFallbackResourceResolverTest` 覆盖深链、静态资源、缺失资源、API 与 Actuator 路径
   - 打包后人工冒烟：验证 jar 内 `static/index.html` 存在，启动后深链返回 200、未知 API 返回 404

## 取舍

- **Maven 插件 vs Dockerfile 多阶段 Node**：多阶段构建只能修镜像，`mvn package` 仍然产不出控制台，
  本地与 CI 行为继续分裂；插件方案用一条命令覆盖 jar、镜像与本地运行，代价是 Maven 构建变慢。
- **构建期下载 Node vs 要求预装**：插件自带下载，构建机无 Node 也能跑；首次构建需要网络，
  完全离线环境需预热插件缓存。
- **资源解析器 vs 路由清单**：解析器把「什么算前端路由」收敛成一条规则，新增页面零改动；
  代价是路径规则需要单测守护，否则误放行会把 404 变成 200。
- **构建产物继续写在源码目录 vs 改为 `dist` + 资源拷贝**：前者沿用现有约定，改动最小；
  目录已被忽略，不会污染提交。

## 后果

- 全新 clone 后 `mvn package` 即可得到带控制台的 jar，`docker compose up --build` 的镜像也包含控制台；
- Java 侧构建时间增加约 1 分钟，可用 `-Dskip.console=true` 跳过；
- 前端仍需 Node 才能独立开发（`npm run dev`，5173 端口代理 `/api`）；
- 深链刷新不再依赖后端路由清单，与 `vue-router` 的页面增删解耦。
