# ADR 0146：compose 与 application.yml 的默认值必须一致

## 状态

已采纳（M98），收口 ADR 0145「不做什么」第 1 条

## 背景

ADR 0145 守住了「compose 设的变量能被 yml 读到」，但明确留了一件事没做：**两边默认值是否一致**。

同一条配置在两处各写一遍默认值，是这份仓库的现实：

```yaml
# application.yml
requests-per-minute: ${YICHEN_RATE_LIMIT_REQUESTS_PER_MINUTE:120}

# docker-compose.yml
YICHEN_RATE_LIMIT_REQUESTS_PER_MINUTE: ${YICHEN_RATE_LIMIT_REQUESTS_PER_MINUTE:-120}
```

两处不一致的后果是**环境之间行为不同**：开发者 `./mvnw spring-boot:run` 拿到 121、运维
`docker compose up` 拿到 120，两边的测试都是绿的，问题只在「本地复现不出来、线上才出现」时暴露。
它与 M92–M97 是同一族的第六种形态：**两处该一致的地方没有人检查**。

首跑统计：`app` 服务的 18 个变量里 15 个是 `${同一变量:-默认值}` 形态（可比），3 个是字面量
（`DB_URL` / `DB_USER` / `DB_PASSWORD`，容器内主机名与 yml 的 `localhost` 本就不同，不与 yml 同源）。
15 个里 14 个一致，1 个不一致且是**故意的**：`YICHEN_DEV_ENDPOINTS_ENABLED`（yml 默认 `false`，
compose 默认 `true`，本地演示需要 `/api/dev` 模拟渠道回调）。

## 决策

### 1. 只比较「引用同名变量且两处都写了默认值」的形态

可比的形态只有一种：compose 行是 `${NAME:-默认值}` / `${NAME-默认值}`（`:-` 与 `-` 是同一语法的
两种写法），且 `NAME` 与左键相同，同时 yml 里有 `${NAME:默认值}`。

其余跳过、只计数，不判失败：

- **字面量**（`DB_USER: yichen`）：容器里看到的最终值就是它，但它不与 yml 的默认值同源——
  `DB_URL` 必须是 `postgres:5432` 而不是 `localhost:5432`，强行要求一致会逼出错误配置。
- **`${OTHER:-x}`**（左键与引用名不同）：这是「容器里叫 A、从 B 取值」，两处默认值不必相同。
- **`${NAME}`**（compose 侧没写默认值）：变量没设时 compose 给空串，yml 给默认值，语义不同，
  无法比较（这类通常 accompanies 「必填变量」的用法，当前 0 处）。

### 2. 嵌套默认值先展开再比较

`YICHEN_GATEWAYS: ${YICHEN_GATEWAYS:${YICHEN_GATEWAY:fake}}` 的真实默认值是 `fake`，不是
`${YICHEN_GATEWAY:fake}`。首版用正则 `\$\{([A-Z_]+):([^}]*)\}` 抓默认值，会在第一个 `}` 处截断，
把 `YICHEN_GATEWAYS` 误报成漂移——**这类「解析器第一版总漏东西」的坑在 ADR 0142（`>>` 回溯）、
0143（引号二次提取）已经踩过两次**，所以这里直接用括号配对扫描 + 递归展开，内层裸占位符展开成
哨兵 `<裸>`（那种情况由 ADR 0144 负责，这里只要两边写法一致就算一致）。

### 3. 故意的差异必须在行上写豁免，理由不能空

```yaml
      # compose-default-ok: 本地演示需要 /api/dev 模拟渠道回调，生产部署必须设 false
      YICHEN_DEV_ENDPOINTS_ENABLED: ${YICHEN_DEV_ENDPOINTS_ENABLED:-true}
```

- 标记必须在该行**上一行**（读文件时紧邻，不跨空行）；
- 理由为空视为没有豁免（`# compose-default-ok:` 后面什么都没有 → 照样报漂移）；
- **豁免必须是「物有所值」**：标了豁免但两边其实一致 → 报「多余的标记」。这一条是刻意的：
  代码里最危险的东西不是错误，而是「看起来还有效」的旧豁免——参数已经改成一致了，标记还留着，
  下次真漂移时它替新问题挡住门禁。

### 4. 与 ADR 0145 共用一个脚本、一条 CI 步骤

两段检查读同一份 `docker-compose.yml` 与同一批 `application*.yml`，拆开要多解析一遍。
输出分两段（第一段「能不能读到」，第二段「默认值一致」），修法不同。

## 不做什么

1. **不校验 `DB_URL` 这类字面量**（理由见决策 1）。
2. 不校验**类型的合法性**（`"3000"` 写成 `"3"` 秒）：那是单位问题，需要知道每个键的单位，
   与 ADR 0143 的取舍一致。
3. 不支持把豁免写成独立清单文件（`compose-default-allowlist.txt`）。豁免必须贴着被豁免的那一行，
   否则读代码的人看不到「为什么这里不一样」。
4. 不检查 `docker-compose.yml` 之外的分发形态（k8s manifest、Helm），同 ADR 0145。
5. 不校验 compose 里 `${...}` 的**shell 展开结果**（依赖运行时的 shell 环境），只看字面默认值。

## 已知限制

1. 只比 yml 与 compose 两边。第三个可能出现默认值的地方（`README` 的示例命令、`docs/quickstart.md`
   的环境变量表）不比对——那需要解析 Markdown 代码块，误报风险高。
2. yml 里同名变量出现多次时取**第一次出现的默认值**（当前每个变量只出现一次；这是「已定义」而非
   「全部一致」的口径）。
3. 归一化只处理：去引号、去首尾空格、`TRUE/True/FALSE/False` 转小写。`30m` 与 `30` 这种等价写法
   抓不出来（也正因此不会被误报）。
4. 豁免注释只认上一行；在这行与上一行之间插一个空行，豁免就失效（这是有意的，避免远离上下文）。

## 验证

- 首跑（未加豁免）：
  `[FAIL] 1 个变量的默认值两边不一致（spring-boot:run 与 compose up 行为会不同）：
  docker-compose.yml:30  YICHEN_DEV_ENDPOINTS_ENABLED：yml='false' compose='true'`。
  即**真实存在的那一处**故意差异，脚本第一次跑就把唯一的不一致抓了出来。
- 加豁免后：`[OK] 比较了 15 个变量：14 个两边默认值一致，1 处已申明差异，3 个是字面量或非同引用形态不比较`。
- 反向验证五处，全红：
  1. yml 的 `YICHEN_RATE_LIMIT_REQUESTS_PER_MINUTE` 默认 120 → 121（无豁免）→ 报 `yml='121' compose='120'`；
  2. 删掉豁免注释 → 报 `YICHEN_DEV_ENDPOINTS_ENABLED` 漂移；
  3. 把豁免写成 `# compose-default-ok:`（理由空）→ 仍报漂移；
  4. 给其实一致的 `YICHEN_API_KEY` 加豁免 → 报「1 处豁免标记是多余的」；
  5. 把 `YICHEN_GATEWAYS` 的 compose 默认值改成 `prod` → 报 `yml='fake' compose='prod'`
     （同时证明嵌套默认值确实展开了，不是靠 `<裸>` 蒙过去）。
- 五处改动都已回滚。`docker-compose.yml` 的唯一实质改动是那一行豁免注释。
