# ADR 0086：集成测试共享一个 PostgreSQL 容器

## 状态

已采纳（M59-2）。

## 背景

73 个集成测试类各自复制了同一段样板：`@Testcontainers` + `static final PostgreSQLContainer` +
`@DynamicPropertySource`。也就是**一个类一个容器**，整个 `mvn verify` 会串行拉起 73 个
`postgres:16-alpine`，每个容器都要从头跑一遍全部 Flyway 迁移（`V1`…`V28`）。

在开发机与 GitHub runner 上这都成了抖动源：`c0ec21c` 之后的 `031d7b2` 那次 CI，`test` 任务
在 `DailyStatsIntegrationTest` 上 5 例全错，本地复现后单类复跑又全绿——报错是
`Connection to localhost:<port> refused`，容器还没来得及接受连接就轮到它了。容器数量 × 迁移次数
决定了抖动的概率，而在受限环境里这个概率不低。

## 决策

### 1. 一个 JVM 一个容器，生命周期交给 Ryuk

新增 `AbstractPostgresIntegrationTest`（`io.github.rock.yichen.pay.app` 下的 public 抽象类）：
容器是 `protected static final`，在 static 初始化块里 `start()`，`@DynamicPropertySource`
放在基类。它**不**用 `@Container` / `@Testcontainers`——那两个注解的语义是「随测试类启停」，
正是要摆脱的东西；容器由 Testcontainers 的 Ryuk 在 JVM 退出后回收。

73 个类删掉各自的样板，改为 `extends AbstractPostgresIntegrationTest`。

### 2. 每个测试方法前 truncate 全部业务表

共享容器意味着类之间不再天然隔离。用 `@BeforeEach` 在父类里做一次：

```sql
SELECT table_name FROM information_schema.tables
 WHERE table_schema = current_schema() AND table_type = 'BASE TABLE'
   AND table_name <> 'flyway_schema_history';
TRUNCATE TABLE ... RESTART IDENTITY CASCADE;
```

表清单从 `information_schema` **动态取**，不写死：以后加表（加 Flyway 迁移）自动纳入，
不需要有人记得回来改这里。`RESTART IDENTITY` 让自增列回到初始值，与「全新库」一致。

JUnit 5 保证父类 `@BeforeEach` 先于子类执行，因此每个方法开始时的数据库状态，与改造前
「新容器 + 全量迁移跑完」的状态等价。

### 3. 不共享 Spring 上下文，只共享容器

每个类仍然自己声明 `@SpringBootTest(properties = ...)`。容器共享与上下文缓存是两件事：
前者是资源，后者是配置。混在一起会变成「某个类删了一行 `properties`，别的类的行为跟着变」。

代价是不同属性组合仍会各自建上下文（与改造前一致），但 Flyway 只在第一个上下文里跑一次，
后面的上下文直接连上已迁移好的库。

### 4. 不用 `testcontainers.reuse.enable`，也不加重试

- 不启用 Testcontainers 的 reuse：它依赖开发机 `~/.testcontainers.properties`，CI 上不生效，
  而且会复用上一次残留的脏容器，等于把「状态不确定」引进测试。
- 不给 surefire 配 `rerunFailingTestsCount`：重试能把抖动藏起来，但也同样会把真实的偶发缺陷
  藏起来。根因是容器数量，就该在数量上解决。

## 不做

- **不做「每类一个 schema」隔离**：要改 Flyway `defaultSchema` 与连接池的 `search_path`，
  73 个类的配置都得跟着变，而连接池缓存的 `search_path` 还会带来新的偶发问题；truncate 是一条 SQL。
- **不开测试并行**：surefire 并行会和共享容器里的 truncate 抢同一批表，收益有限、风险更大。
- **不引入嵌入式数据库替代**：项目的前提就是「跑在真 PostgreSQL 上」，H2 之类的兼容层
  在 `ON CONFLICT`、部分索引、`FILTER` 聚合上都会给出错误结论。
- **不验证「全新库首启」**：Flyway from scratch 现在只在一个 JVM 里跑一次。这条路径由
  `docker compose up` 的 e2e 与 CI 的 `docker` 任务（真实启动服务）覆盖。

## 后果

- 容器启动次数从 73 降到 1，全量迁移从 73 遍降到 1 遍；CI 的 `test` 任务时间显著下降，
  本次这种「容器来不及接受连接」的抖动消失。
- 测试隔离依赖 truncate 的正确性：它据 `information_schema` 动态取表，新表自动纳入；
  但如果哪天有人建了「不在 `public` schema 的表」，需要同步调整这里的判据。
- 新增集成测试不再需要容器样板，只写 `extends AbstractPostgresIntegrationTest` 与业务断言，
  测试类里少 10 行重复代码。
