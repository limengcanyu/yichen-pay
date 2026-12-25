# ADR 0145：docker-compose.yml 给 app 设的每个环境变量都必须在 application.yml 里被读到

## 状态

已采纳（M97），承接 ADR 0143 / ADR 0144 的第三跳

## 背景

一条配置真正生效要穿过三跳：

```
application.yml 里的 ${NAME:默认值}  →  docker-compose.yml 的 environment  →  容器里的进程环境
```

前两跳已经各自有了门禁：ADR 0143 守「yml 里写的键有代码读它」，ADR 0144 守「没写默认值的占位符在
yml 里有定义」。**中间这一跳没有人守。**

它静默失败的方式比前两跳更难看：compose 里把

```yaml
YICHEN_API_KEY: ${YICHEN_API_KEY:-}
```

拼成 `YICHEN_API_KYE` 之后——

- 容器照常启动，`/actuator/health` 照常 `UP`；
- yml 的 `${YICHEN_API_KEY:}` 取到空默认值，`ApiKeyFilter` 判定密钥为空 → **API 鉴权被静默关闭**；
- `docker compose config` 不报错，compose 不校验变量名；`YICHEN_API_KYE` 这个名字在 compose 里完全合法，
  只是没人读它；
- 单测、集成测试、前端、mkdocs、Trivy 一个都不会红。

运维视角下这是最坏的一种：他「设了密钥」，也「确认容器起来了」，然后发现接口谁都能调。

当前 `docker-compose.yml` 的 `app` 服务设了 18 个变量（`DB_URL` / `DB_USER` / `DB_PASSWORD`、
`STRIPE_SECRET_KEY` / `STRIPE_WEBHOOK_SECRET`、14 个 `YICHEN_*`），`application.yml` 里有 68 个
`${NAME}` 占位符，18 个全部命中——**零既存问题**，这条是给未来加变量时留的门禁。

## 决策

### 1. 方向固定为 compose → yml

判据：`app` 服务 `environment` 里的每个变量名，必须作为 `${NAME}` / `${NAME:…}` / `${NAME:-…}`
出现在 `application*.yml` 里。

反向不查（yml 声明了 `${NAME:默认值}` 而 compose 没设）：本地直接 `./mvnw spring-boot:run`、
`docker run`、Kubernetes 里都不经过这份 compose，这些变量本来就该靠默认值活着。这与 ADR 0143
「只做 yml → 代码」是同一套取舍，两边对称。

### 2. 只看 `app` 服务，只看 `environment`

- 只看 `app`：`postgres` 的 `POSTGRES_*` 是给数据库容器的，`prometheus` / `grafana`（`observability`
  profile）的变量是给观测栈的，都不进 Spring 的环境，要求它们能在 yml 找到只会产生误报。
- 只看 `environment`：仓库里没有 `env_file`，也没打算加。若将来加 `env_file`，脚本需要跟着扩——
  这种情况脚本会漏检（不是误报），见已知限制。
- 不读 `Dockerfile` 的 `ENV`：目前只有 `NPM_CONFIG_FETCH_RETRIES`，是构建期 npm 用的，与应用配置无关。

### 3. 解析用缩进，不引 YAML 解析器

与 ADR 0140–0144 一致：仓库只依赖 Python 标准库，CI 里 `setup-python` 之后直接跑。
`environment:` 的两种合法写法都支持——映射（`NAME: value`）与列表（`- NAME=value`），
后者已实测（见验证 3）。

### 4. 两条空集守卫

`app` 服务找不到（服务改名）、`environment` 里 0 个变量、yml 里 0 个占位符，三种情况都直接 FAIL。
前两跳的教训很一致：**解析器第一版总是漏东西，而且漏得安静**——ADR 0142 的 `>>` 回溯失败、
ADR 0143 的引号二次提取，都是「输出仍是 `[OK]`，只是扫到的少了一半」。

## 不做什么

1. **不校验默认值是否与 compose 的默认值一致**。`application.yml` 写 `120`、compose 写
   `${X:-120}` 是重复；两处不一致时「本地 `spring-boot:run` 与 `compose up` 行为不同」，这是真实
   风险，但判据要求解析两边的默认值字面量并处理类型（`"true"` vs `true`、`30m` vs `30`），
   误报概率高，留作后续。
2. 不校验变量名的**前缀规范**（是否都以 `YICHEN_` 开头）。`DB_URL` / `STRIPE_*` 就是反例，规范本身
   也不成立。
3. 不校验 compose 里**没有**某个 yml 声明的变量（即不做反向）。
4. 不检查 `docker-compose.yml` 之外的分发渠道（Kubernetes manifest、Helm chart、systemd unit）。
   当前仓库没有这些文件；将来加了要各自补检查。
5. 不校验 compose 的语法（`docker compose config` 已经在 `scripts/e2e.sh` 与人的习惯里），
   本脚本只关心变量名集合。

## 已知限制

1. 只覆盖 `app` 服务的 `environment`。新增服务若也注入应用配置（比如拆出的 worker），需要改
   `APP_SERVICE` 为列表。
2. 不支持 `env_file`。加了之后里面的变量不会被检查到，也不会报错。
3. 不支持 compose 的 `environment` 里引用其他变量的间接写法（`A: ${B}` 只取左键 `A`）——
   这正好是想要的：容器里看到的名字是 `A`。
4. 变量名大小写敏感。`yichen_api_key` 在 Linux 容器里与 `YICHEN_API_KEY` 是两个变量，脚本会当成
   「yml 里没有」而报错——这是对的，别指望 relaxed binding 救它（环境变量名不做 kebab 归一化）。
5. 只认 `application*.yml`。若某个变量只在 `application-prod.yml` 里用到，而仓库里还没有这个文件，
   会被判成孤儿。

## 验证

- 首跑：`python3 scripts/check_compose_env.py` →
  ``[OK] `app` 服务的 18 个环境变量全部被 application*.yml 读到：yml 共 68 个 ${NAME} 占位符``。
- 反向验证四处，三红一绿：
  1. 把 `YICHEN_API_KEY` 拼成 `YICHEN_API_KYE` → 报 `docker-compose.yml:31  YICHEN_API_KYE`，
     这正是「鉴权被静默关掉」的那一处，行号直接指向要改的行；
  2. 新增一个 yml 里没有的 `YICHEN_GHOST_ENABLED` → 报该变量；
  3. 把 `DB_USER: yichen` 改成列表写法 `- DB_USER=yichen` → 仍 `[OK]`（映射/列表两种写法都认）；
  4. 把服务名 `app` 改成 `app-svc` →
     ``[FAIL] docker-compose.yml 里找不到服务 `app`（服务改名了？）``。
- 四处改动都已回滚，`docker-compose.yml` 提交前与 HEAD 一致。
