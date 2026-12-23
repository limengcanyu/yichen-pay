# ADR 0109：镜像构建里依赖下载的韧性

## 状态

已采纳（M69-0）

## 背景

CI 的 docker job 已经两次把流水线打成红的，两次都不是代码问题：

- 一次是 `构建镜像` 步 49 秒退出，`mvn -B -DskipTests package` 直接非零；同一命令在本地
  跑 2m22s 成功（`/tmp/pkg_m672.log`）。
- 修完后重跑又能过。上一轮成功时这一步耗时 117 秒，失败时 49 秒——49 秒说明它没走到编译，
  而是在下载依赖的阶段就断了。

本机没有 `gh`、没有 token，重跑只能靠 `git commit --allow-empty`，代价是一个假提交进历史。
这种「修不了根因、只能重跑」的抖动，比它省下的缓存时间贵得多。

根因有两条，都跟缓存有关：

1. `Dockerfile` 给 `/root/.npm` 挂了 `--mount=type=cache`，而 CI 用 `cache-to: type=gha,mode=max`
   把 BuildKit 的缓存（含这个挂载的内容）导出到 GitHub Actions 缓存。npm 缓存是内容寻址的
   tarball 库，其中一条损坏，`npm ci` 就会在解包阶段稳定失败（`EINTEGRITY`），而这个失败
   重试救不回来——它重试的是网络，不是本地文件。
2. npm 的默认重试是 `fetch-retries=2`、退避上限 1 分钟。registry 抖动或 429 时，两次之后就放弃。

## 决策

### 1. 去掉 npm 缓存挂载，Maven 本地仓库保留

`/root/.m2` 留着：它体积大、条目多，但 Maven 的失败信息明确（`Could not resolve` / 校验和
不匹配），不看缓存也能判断，而且重建一次要下几百兆。

`/root/.npm` 去掉。理由是这个缓存**寄生的层级最深**（BuildKit cache mount → gha 缓存 → 解包后的
tarball），坏了以后从日志里只能看到一个 `npm ci` 非零退出，看不出是缓存问题；而它的收益只有
几十秒（控制台依赖不到 200 个包）。用几十秒换掉一类「只能重跑」的失败，划算。

### 2. npm 放宽重试，并关掉 audit / fund

在 build 阶段设环境变量：

- `NPM_CONFIG_FETCH_RETRIES=5`
- `NPM_CONFIG_FETCH_RETRY_MINTIMEOUT=20000`、`NPM_CONFIG_FETCH_RETRY_MAXTIMEOUT=120000`
- `NPM_CONFIG_AUDIT=false`、`NPM_CONFIG_FUND=false`

audit 与 fund 各是一次额外的 registry 往返，在镜像构建里没有意义（漏洞扫描由 Trivy 与定时
Dependabot 负责，ADR 0085），关掉既少两个失败点也少两秒。

### 3. Maven 加重试参数

`-Dmaven.wagon.http.retryHandler.count=3`：默认 3 次是 Maven 自己的默认值，这里显式写出来是为了
让「我们会重试」这件事在 Dockerfile 里可读，改动周期内不依赖 wagon 的默认值。

### 4. 不改 CI 的缓存策略

`cache-from/cache-to: type=gha,mode=max` 保留：它缓存的是**构建层**（`COPY . .` 之后的
`RUN mvn package` 层），命中时整步跳过，收益是分钟级。真正的问题是挂在里面的 npm tarball，
去掉那个挂载就够了。

## 后果

- 每次构建多下几十秒的前端依赖；换来「npm 缓存损坏」这一类失败从流水线里消失。
- registry 抖动导致的 `ETIMEDOUT` / 429 现在会被 5 次指数退避重试吸收，不再一次就红。
- 仍然存在的失败模式：Maven 中央仓库整体不可用、`COPY . .` 之后源码编译失败。前者是真故障，
  该红就红；后者是代码问题，不该靠重试掩盖。
- 这一条不写进 CI 的 `paths-ignore`，也不加 `continue-on-error`——docker job 的结论必须可信，
  「镜像能构建」是发布的前置条件。

## 验证

- 本地 `docker build --no-cache -t yichen-pay:m69-0 .` 在干净缓存下构建成功（验证去掉 npm
  缓存挂载后不依赖任何本地残留）。
- 推送后观察 CI 的 docker job：`构建镜像` 步应恢复 100 秒以上（干净下载），不再出现 49 秒退出。
