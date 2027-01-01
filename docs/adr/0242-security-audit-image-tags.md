# ADR 0242：安全审计报告的镜像 tag 复述必须跟部署坐标同步

## 背景

ADR 0232 的 `scripts/check_image_coordinates.py` 把 PostgreSQL digest、Prometheus tag 与
Dockerfile / compose 固定 digest 收敛到单一来源，但在「已知限制」里明确记下：
`docs/security-audit.md` 里复述的镜像 tag 文案未纳入守卫，仍靠人工同步。

`docs/security-audit.md` 的 L-3 写的是现行安全审计结论：

```
`Dockerfile` 的 `maven:3.9-eclipse-temurin-21`、`eclipse-temurin:21-jre` 与
`docker-compose.yml` 的 `postgres:16-alpine` 均已固定到 digest，保证构建与部署可重复。
```

升级任一基础镜像时，开发者会改 `Dockerfile` / `docker-compose.yml` / `scripts/smoke.sh`，
`check_image_coordinates.py` 也能通过（只要 digest 固定且互相一致），但安全审计报告里仍写着旧
tag——CI 全绿、构建通过，审计报告却与真实镜像脱节（静默失效）。同样地，如果报告里出现旧 tag
残留或同一 tag 重复，没有人会对账。

## 决策

**在既有第 75 个脚本 `scripts/check_image_coordinates.py` 增加 R5，不新增脚本。**
继续用 R1–R3 已经读到的单一来源，不改任何工件内容：

- R5 从 `Dockerfile` 的每个 `FROM` 取出去掉 digest 后的镜像 tag，并从
  `docker-compose.yml` 的 `postgres.image` 取出 tag，组成「当前部署坐标 tag 集合」；
- 扫描 `docs/security-audit.md` 里形如 `maven:<tag>`、`eclipse-temurin:<tag>`、`postgres:<tag>`
  的镜像 tag（使用负向 lookbehind 避免命中更长的路径片段；纯数字后缀视为 `host:port` 跳过，
  不算镜像 tag）；
- 当前坐标集合里的每个 tag 在报告中必须恰好出现 1 次；报告中不得出现不在当前坐标集合里的
  同仓库旧 tag（例如升级后残留的 `postgres:15-alpine`）；缺少文档时按读取退化退出码 2；
- 自证下限（ADR 0165）新增 `MIN_DOC_IMAGE_TAGS = 3`，纳入 R4 的 degraded 判定（退出码 2）；
- 脚本 docstring 由「判定四段」改为「判定五段」并补 R5 说明；脚本总数仍 79。

**1. 为什么不扫全部文档里的镜像 tag。** `README.md` / `docs/operations.md` 里也有
`eclipse-temurin:21-jre` 的背景叙述（例如 ADR 0200 时区章节和 M152 的路线图条目），但它们属于
历史说明，不是安全审计报告的现行结论；把历史叙述当第二事实会在升级 Java 时连带改写历史里程碑，
不符合此前「历史记录不追改」的口径。

**2. 为什么检查旧 tag 残留而不只查预期 tag 存在。** 只检查「预期 new tag 恰好 1 次」时，报告在
更新新 tag 的同时保留旧 tag 仍会通过；R5 同时检查报告里所有同仓库镜像 tag 都属于当前坐标集合，
避免两套 tag 并存。

**3. 文档与索引同步。** 新增 ADR 0242 与索引行；`docs/operations.md` 的 ADR 0232 章节更新为
ADR 0232 / ADR 0242，补 R5 行与首跑实测；AGENTS 里程碑表、进度 bullet、README Roadmap 与
CHANGELOG `Unreleased` 各加 M194 一条。

## 首跑实测

首跑零既有漂移（安全审计报告的 3 个 tag 与部署坐标逐字相同）：

```
[OK] 镜像坐标单一来源：PostgreSQL postgres:16-alpine@sha256:f2f98726820d0342055351c6e9d36e705f5bfffb3dd53ff556325114b08afb6d（smoke 同 digest）；Prometheus prom/prometheus:v3.17.0（CI 2 + 运维文档 2 + 告警测试注释 1 + compose 1 = 6 处一致）；Dockerfile 2 个基镜像 + compose 3 个外部镜像（共 5 个）均固定合法 sha256 digest；安全审计报告复述 3 处镜像 tag 与部署坐标一致
```

## 反向验证

`/tmp/m194_rev.py`，15 段检查全部通过（V0 基线 + V1–V13 变异 / 正对照 + V14 复位）：

| 组 | 变异 / 正对照 | 期望 |
|---|---|---|
| V0 | 基线 | exit 0 `[OK]` |
| V1–V3 | 分别把 `docs/security-audit.md` 的 `maven` / `eclipse-temurin` / `postgres` tag 改成旧值 | 各自 exit 1：预期 tag 命中 0 次 + 残留旧 tag |
| V4 | 只升级 `Dockerfile` 构建镜像 tag，审计报告不改 | exit 1：新 tag 在报告中应恰好出现 1 次（实际 0 次）+ 残留旧 tag |
| V5 | 只升级 `Dockerfile` 运行镜像 tag | 同上 |
| V6 | compose 与 smoke 同步升级 PostgreSQL tag，审计报告不改 | exit 1：报告缺失 `postgres:17-alpine`（0 次）+ 残留 `postgres:16-alpine` |
| V7 | 在报告正文追加旧 tag `postgres:15-alpine` | exit 1：`残留不在部署坐标里的镜像 tag` |
| V8 | 报告中对当前 `maven` tag 再写一遍 | exit 1：`应恰好出现 1 次，实际 2 次` |
| V9 | 报告里三个镜像 tag 全部去掉（只留仓库名） | exit 1：三个预期 tag 各命中 0 次 |
| V10 | 删除 `docs/security-audit.md` | exit 2：`文件不存在`（读取退化） |
| V11 | 正对照：报告正文追加 `postgres:5432` 连接示例 | exit 0（纯数字后缀按 host:port 跳过，不误报为镜像 tag） |
| V12 | 正对照：同步升级三个 tag（Dockerfile 构建 / 运行、compose + smoke PostgreSQL、审计报告） | exit 0 `[OK]` |
| V13 | 把 `MIN_DOC_IMAGE_TAGS` 抬到 999 | exit 2（自证下限生效） |
| V14 | 全部还原 | exit 0 `[OK]` |

## 关键取舍

- **复用既有脚本而不新增第 80 个脚本**：R5 依赖 R1–R3 已经解析出的 Dockerfile / compose 镜像
  坐标，新增独立脚本只会重复一套解析器并可能与既有 digest / tag 校验各自漂移；
- **按 tag 白名单扫描并拒绝旧 tag，而不是只做字符串替换校验**：只检查预期 tag 出现次数无法发现
  「新 tag 已写、旧 tag 还在」的残留，也无法发现同一 tag 重复出现；扫描报告里所有同仓库镜像 tag
  并做集合对账更完整；
- **纯数字后缀跳过**：安全审计可能写到 `postgres:5432` 这类连接示例，`host:port` 不是镜像 tag，
  不跳过会把正常文档判红；当前报告实测只有 3 个真实镜像 tag；
- **只识别三个仓库前缀（`maven` / `eclipse-temurin` / `postgres`）**：它们正是 L-3 当前承诺固定
  digest 的部署镜像；`prom/prometheus` / `grafana/grafana` 已由 R2 等守卫覆盖其文档引用，不在
  L-3 里复述。

## 已知限制

- 只覆盖 `docs/security-audit.md` 报告的现行 L-3 镜像 tag；`README.md` 与 `docs/operations.md`
  里作为历史背景复述的 `eclipse-temurin:21-jre` 未纳入（避免追改历史里程碑），若未来升级 Java
  主版本后这两处需要人工同步；
- `AUDIT_IMAGE_TOKEN` 只匹配 `maven` / `eclipse-temurin` / `postgres` 三个仓库前缀，报告里若新增
  其他镜像仓库（如 `grafana/grafana`、`redis`）需扩展正则与预期 tag 集合；
- 只校验 tag 文本一致，不验证报告里的 digest 值（L-3 文案只写「固定到 digest」不写具体 digest）；
- 纯数字后缀跳过规则把 `postgres:16` 这类「纯数字 tag」也当作 host:port 忽略，当前部署 tag 都带
  字母后缀（`16-alpine`），若未来使用纯数字 tag 需要调整判定。
