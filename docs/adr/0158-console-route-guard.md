# ADR 0158：控制台菜单入口、路由门禁与后端角色必须三方一致

- 状态：已采纳
- 日期：2026-12-25
- 相关：ADR 0073（批量处理工单单独锁管理员）、ADR 0123（补账凭证只给平台管理员）、
  ADR 0124（红冲与补账同档）、ADR 0151（前端类型与契约字段名）、ADR 0157（契约必填与前端可选性）

## 背景

同一个「这个页面/这个动作只给平台管理员」的判断，写在三个互不相识的地方：

| 位置 | 声明 | 失效后的表现 |
|---|---|---|
| `router/index.ts` | `meta: { admin: true }` | `beforeEach` 把非管理员**静默重定向**到 `/payments` |
| `ConsoleLayout.vue` | `tradeNav` / `accessNav`（商户可见）、`adminNav`（仅管理员） | 菜单里出现或缺失某个入口 |
| `ConsoleSecurityConfig` | `authorizeHttpRequests` 的规则序列 | 接口返回 401 / 403 |

三处任意一处挪动而另两处不动，构建全绿、线上失效，且失效方式都很难被发现：

- **菜单把管理员页面放进商户可见组**：商户点菜单，地址栏闪一下又回到支付单列表，
  页面没有任何提示。用户感知是「这个按钮是坏的」，脚本与单测全绿。
- **页面挂在商户可见路由上，却调用管理员专属接口**：商户能打开页面、能填表单，
  点提交才收到「无权访问」。这一次动作已经白做，而且只有真去点的人才知道。

第二类不是假想。本次扫描就在差异工单页找到一处：整页对商户开放（商户确实该看自己商户的
差异），但页头的「批量处理」按钮没有按 `isAdmin` 收起，后端
`POST /api/console/reconciliation/tickets/resolve` 只给 `PLATFORM_ADMIN`（ADR 0073）。
商户勾几行、填完处理说明、点确认，得到 403 —— 而这一页从 M53 起就是这么写的。

## 决策

新增 `scripts/check_console_route_guard.py`，把三处声明放在一起比对，分三段判定。

### 一、R1：商户可见菜单项不能指向带门禁的路由

`tradeNav` + `accessNav` 里的每个 `path`，必须命中一条路由，且该路由不得标 `meta.admin`。
命中不到也是问题（点了会落到 404 重定向），避免菜单里写错一个字母就静默失效。

### 二、R2：管理员菜单项与门禁双向对齐

- `adminNav` 里的每个 `path` 指向的路由必须标 `meta.admin`：菜单只给管理员看，路由却没门禁，
  商户直接敲 URL 就能进。
- 反向：每条 `meta.admin` 路由必须挂在某个 `adminNav` 项的路径下（允许 `父项/子路径` 形式，
  容纳详情页这类不进菜单的子路由）：否则管理员自己也找不到入口，页面变孤儿。

### 三、R3：商户可见页面的管理员专属调用必须有前端守卫

对每条非 `meta.admin` 路由，取它组件的 `import { ... } from '@/api/console'`，
把每个接口函数反查成 `方法 + 路径`，再喂给安全配置的规则序列，**取第一条命中的规则**
（与运行时一致）。命中的规则是 `hasRole("PLATFORM_ADMIN")` 时，就要求这个调用在前端真的被挡住：

- **函数体内 `isAdmin`**：调用所在的包裹函数体里出现 `isAdmin`（`if (!auth.isAdmin) return`）；
- 或 **模板按钮 `isAdmin`**：触发该函数的模板元素（`@click="函数名"`）带 `isAdmin`。

两者都没有就是缺口。

### 关键技术点

- **必须按顺序取第一条命中的规则，不能只看「路径出现在某个 hasRole 列表里」。**
  `ConsoleSecurityConfig` 末尾有 `/api/console/**` → `authenticated()` 兜底，
  只要「出现过」就判开放，等于把每条接口都判成对商户开放，脚本彻底失效。
  `HttpMethod` 限定同样参与匹配：订阅列表 GET 对商户开放，同一个前缀下的 POST 却只给管理员。
- **路径匹配要自己实现 Spring 的 `*` / `**` 语义**（按路径段：`*` 匹配一段、`**` 匹配任意多段）。
  用 `fnmatch` 或字符串包含都会把 `/api/console/settlements/*/void` 与
  `/api/console/settlements/*/void-extra` 混为一谈。
- **守卫只认 `isAdmin` 这个标识符。** 页面若改用别的名字（`isPlatformAdmin` 之类）会被判缺口——
  这是有意的：宁可报红让人确认，也不要「找不到守卫 = 没有守卫」时静默放行。
- **不追模板事件链。** 「点入口按钮 → `openX()` 打开对话框 → 点确认 → `submitY()` 发请求」
  是两层以上跳转，静态追踪容易误判成有守卫。因此本脚本宁可要求 `submitY` 体内有硬守卫
  这种更笨但更稳的写法 —— 它顺带挡住了「绕过按钮直接触发」。

### 守卫下限

`MIN_ROUTES=20`、`MIN_NAV_ITEMS=15`、`MIN_RULES=20`、`MIN_API_FUNCS=90`、
`MIN_ADMIN_ONLY_CALLS=10`。任何一项掉到下限以下就判失败，避免正则对不上源码后
「解析不到 = 没有不一致」这种最坏的假绿。

## 首跑结果与修复

R1、R2 全绿；R3 报 8 处缺口，落在 5 个页面的 8 个函数上：

| 页面 | 函数 | 接口 |
|---|---|---|
| `ReconciliationTicketView` | `submitResolve` | `POST /api/console/reconciliation/tickets/resolve` |
| `SettlementListView` | `submitGenerate` | `POST /api/console/settlements` |
| `SettlementListView` | `submitBatch` | `POST /api/console/settlements/monthly/statements/batch` |
| `SettlementListView` | `repairCoverageRow` | 同上（出单覆盖里的单户补发） |
| `ManualReviewLogView` | `postEntry` | `POST /api/console/manual-reviews/*/ledger-entry` |
| `ManualReviewLogView` | `reverseEntry` | `POST /api/console/ledger/entries/*/reverse` |
| `ReconciliationListView` | `submitTrigger` | `POST /api/console/reconciliation/batches` |
| `ReconciliationDetailView` | `resolveTicketRow` | `POST /api/console/reconciliation/tickets/*/resolve` |

只有第一处是「商户真的能点到」；其余七处入口按钮已经按 `isAdmin` 藏起，缺的是提交函数本身那一层。
两类统一按同一标准补：**函数体首行 `if (!auth.isAdmin) return`**。理由是纵深防御 ——
按钮藏起只挡住鼠标，挡不住「对话框已打开后状态变化」或后续改动把入口守卫挪走。

差异工单页另外给入口按钮加 `v-if="isAdmin"`：批量处理是替商户认可差异，商户本来就不该看到入口
（ADR 0073 的原意），这一页以前漏了。

## 影响

- 十五条既有校验脚本变十六条，CI 的 `console` job 与 `docs` job 都要跑它。
- 前端新增 2 例 spec：商户挂载时看不到批量处理入口；即使直接调 `submitResolve` 也不发请求。
  `ReconciliationTicketView.spec.ts` 的挂载函数补 `platformAdmin` 参数（默认管理员），
  既有 14 例沿用管理员视角。
- 后端零改动：本次所有判定都以 `ConsoleSecurityConfig` 为唯一事实来源，不做任何收紧或放宽。

## 已知限制

- 只覆盖「`meta.admin` ↔ `PLATFORM_ADMIN`」这一档。`authenticated` 与商户内部更细的切片
  （「只能看自己商户」）不在本脚本范围 —— 那类越权由用例层的 `BillingMerchantScope` /
  `ConsoleSupport.tenantScope` 按 404 语义兜底，静态脚本比不动。
- 守卫判定到「函数体」与「触发按钮」两层，不做多层事件链追踪（见上）。
- 反向：某个接口只给管理员、但压根没有任何页面调用它，本脚本不会报（孤儿接口是另一类问题）。
