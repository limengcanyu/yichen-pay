# ADR 0198：开放 API 的路径清单必须单一来源，四处消费者不得各列一遍

- 状态：已采纳
- 日期：2026-12-29
- 里程碑：M150
- 相关：ADR 0197（开放 API 的商户范围口径）、ADR 0043（套餐主数据，`/api/plans` 的由来）、
  ADR 0038（订阅子树的商户级隔离）、ADR 0190（契约鉴权逐操作显式）、ADR 0165（校验脚本的空真）

## 背景

一条开放 API 路径要在四个地方同时生效，而这四处此前各自维护一份字面量清单：

| 消费者 | 这份清单决定 | 改动前 |
|---|---|---|
| `ApiKeyFilter.PROTECTED_PREFIXES` | 要不要验 API Key | 7 条 |
| `RateLimitFilter.LIMITED_PREFIXES` | 要不要按来源 IP 限流 | 7 条 |
| `MerchantRateLimitFilter.LIMITED_PREFIXES` | 要不要计入商户配额 | **6 条** |
| `ConsoleSecurityConfig` 的 `ignoringRequestMatchers` | 要不要放行 CSRF | 8 条（7 + `/api/notifications` + `/actuator`） |

`/api/plans` 是 M37-1（ADR 0043）加的：前三处里的三处抄到了，唯独 `MerchantRateLimitFilter` 漏了。
于是**商户密钥打 `/api/plans**`（列表、建套餐、建价目、归档）完全不受商户配额约束**，而同样一个请求
打到 `/api/subscriptions` 会被 429。默认 `merchant-requests-per-minute=0`（关闭）所以线上无感，
配置一开就是可被单个商户打穿的缺口。

这类漏抄不会自己暴露：新增端点的功能测试用的是平台全局密钥（`isMerchantAllowed` 压根不参与），
限流测试只打 `/api/payments`，CSRF 由控制器安全链兜着——构建全绿。

## 决策

清单只放一处，四个消费者都从它派生。

```java
public final class ApiPaths {
    static final List<String> PROTECTED        = List.of(7 条);
    static final List<String> MERCHANT_ALLOWED = List.of(5 条);  // ⊂ PROTECTED
    static final List<String> PUBLIC           = List.of("/api/notifications");
    static boolean matches(List<String> prefixes, String path);  // 按路径段匹配
}
```

四个消费者逐一改引用：

- `ApiKeyFilter`：`shouldNotFilter` 用 `!ApiPaths.matches(PROTECTED, path)`，`isMerchantAllowed` 用
  `ApiPaths.matches(MERCHANT_ALLOWED, path)`；两份私有清单删除。
- `RateLimitFilter`：`shouldNotFilter` 用 `PROTECTED`（IP 限流与鉴权同集合）。
- `MerchantRateLimitFilter`：用 `MERCHANT_ALLOWED`——**这一处补回了 `/api/plans`**。
- `ConsoleSecurityConfig`：CSRF 放行由 `csrfFreePaths()` 从 `PROTECTED + PUBLIC + "/actuator"` 派生；
  另外把 `authorizeHttpRequests` 里那条 `requestMatchers("/api/notifications/**").permitAll()` 也换成
  `publicPaths()`——同一个「匿名可达」知识此前在这条安全链里其实已有两处，一并收口。

`matches` 按路径段匹配（`path.equals(prefix) || path.startsWith(prefix + "/")`），不是裸 `startsWith`：
`/api/plans-archive` 不能被 `/api/plans` 命中。

## 取舍

- **不按「前缀 → 策略表」做成 Map。** 四处的策略本来不同（鉴权／IP 限流／商户配额／CSRF），硬合成
  一张表就会需要 `if (kind == ...)` 分支，读代码的人反而看不出 `MerchantRateLimitFilter` 用的是
  哪一档。保持三个语义不同的常量、各自引用，比一张万能表更可读，也更容易被脚本逐条检查。
- **`PUBLIC` 只放「故意匿名」的前缀**，不放 `/actuator`。Actuator 由 `ActuatorSecurityFilter`
  单独用运维密钥保护（ADR 0006），它不是开放 API 的一部分；它出现在 CSRF 放行里是这个文件独有的例外，
  所以在 `csrfFreePaths()` 里显式 `Stream.of("/actuator")`，不进 `ApiPaths`。
- **`MERCHANT_ALLOWED` 不允许「差一条」的近似。** 它必须是 `PROTECTED` 的真子集：对账与调试接口
  只给平台密钥。差一条就是 R2 的红色（下节）。
- **不动契约与端点本身。** 本期零端点变更、零契约变更，纯粹是「同一份知识只能写一遍」。
- **两个既有脚本的清单来源一并迁到 `ApiPaths`。** `check_contract_security.py` 原先直接解析
  `ApiKeyFilter.PROTECTED_PREFIXES`、`check_api_merchant_scope.py` 原先解析
  `ApiKeyFilter.MERCHANT_ALLOWED_PREFIXES`——清单搬走后它们当场扫到 0 条（各自报「解析不出」），
  这本身就是「两处真相」的又一次现形：清单搬到哪，解析器就得跟到哪。两处改为解析
  `ApiPaths.PROTECTED` / `ApiPaths.MERCHANT_ALLOWED`。

## 已知限制

- 清单管得住**前缀**，管不住**方法级**策略：`GET /api/plans` 与 `POST /api/plans` 共用一条前缀，
  谁对商户开放仍是控制器里的事（ADR 0197 的 `ApiMerchantScope`）。
- 控制台自己的 `/api/console/**` 清单不归本 ADR 管：那是 `ConsoleSecurityConfig` 的另一套按角色
  的 matcher，已在 ADR 0158 / 0196 里各自有守卫（菜单与路由、读接口切片）。
- 新增 `/api/*` 前缀仍需人工往 `ApiPaths` 里加一条；脚本只能保证「加了之后四处一致」，
  不能替你判断「这个前缀该不该受鉴权保护」。

## 守卫

新增 `scripts/check_api_prefix_lists.py`（第 41 个校验脚本，进 CI 的 console job——原文误记为
`test` job，M161 按实测修正，见 ADR 0209），六段：

| 段 | 判什么 | 反例 |
|---|---|---|
| R1 单一来源 | 四个消费者里不得再出现受管前缀的字面量，且必须引用 `ApiPaths` | 谁再抄一遍 `"/api/plans"` |
| R2 集合关系 | `MERCHANT_ALLOWED ⊆ PROTECTED`；`PUBLIC ∩ PROTECTED = ∅`；每条至少两段 | 把 `/api/plans` 从 `PROTECTED` 删了留下商户侧 |
| R3 端点覆盖 | `app/api` 每个端点必须落在 `PROTECTED` 或 `PUBLIC` | 新控制器写了 `@RequestMapping("/api/webhooks")` 没登记 → 匿名可调 |
| R4 死前缀 | 三条清单每条都必须命中真实端点 | 前缀改名后残留的旧条目 |
| R5 公开端点验签 | `PUBLIC` 下端点委派的方法体必须含 `verify` | 把 `/api/notifications` 直接落库不验签 |
| R6 自证计数 | 端点 ≥ 24、`PROTECTED` ≥ 7、`MERCHANT_ALLOWED` ≥ 5、`PUBLIC` ≥ 1 | 解析器退化到 0 条仍报 OK（ADR 0165） |

另有运行时证据：`MerchantRateLimitIntegrationTest` 增两例——用商户密钥连打 `/api/plans?limit=1`
四次，第 4 次必须是 429（该测试类 `merchant-requests-per-minute=3`）；同一把商户密钥打
`/api/reconciliation/batches` 仍是 403「该 API Key 无权访问此接口」。**第一例在改动前是失败的**
（第 4 次仍是 200，因为配额那处根本没看见 `/api/plans`）。

## 反向验证

`/tmp/m150_rev.py` 逐段 mutate 后跑脚本、跑完恢复；基线绿，八段全部按预期红：

| 段 | mutate | 期望 |
|---|---|---|
| 基线 | 不动 | 绿（32 个端点 / 7 / 5 / 1） |
| R1a | `MerchantRateLimitFilter` 里加回 `"/api/plans"` 字面量 | 红：R1 又列了开放 API 字面量 |
| R1b | `ApiKeyFilter` 的 `shouldNotFilter` 换回内联 `List.of(...)` | 红：R1 且不再引用 `ApiPaths` |
| R2 | `PROTECTED` 删掉 `/api/plans`（商户侧留着） | 红：R2 子集破裂 |
| R3 | `PROTECTED` 删掉 `/api/dev` | 红：R3 `/api/dev` 端点对匿名开放 |
| R4 | `PROTECTED` 加一条 `/api/ghost` | 红：R4 死前缀 |
| R5 | 把 `verifyAndParseNotification` 改名去掉 `verify` 字样 | 红：R5 公开端点没有验签 |
| R6a | `PUBLIC` 常量改名 `PUBLIC_PATHS` | 红：解析不出 PUBLIC，不许报 OK |
| R6b | `ConsoleSecurityConfig` 的 `publicPaths()` 换回 `"/api/notifications/**"` 字面量 | 红：R1 第二处回流 |
