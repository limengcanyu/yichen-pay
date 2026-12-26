# ADR 0179：列守卫的枚举名必须能对上状态域，对不上的要显式豁免

- 状态：已采纳
- 日期：2026-12-26
- 里程碑：M131
- 相关：ADR 0178（白名单必须给出取值域来源、域绑定的列必须被列守卫看见）、ADR 0177（契约枚举
  溯源到状态域）、ADR 0175（枚举列的值域从 status 扩到全部带 CHECK 的列）、ADR 0169（差异类型
  收敛成枚举）、ADR 0165（校验脚本的空真）

## 背景

M130 把「域绑定的列必须被列守卫看见」补上了，方向是 **域 → 列**：域声明了哪一列，列守卫就得认
这一列。反方向 **列 → 域** 仍然是空白：

`check_column_domains.ENUM_BY_COLUMN` 有 19 条「列 → 后缀枚举短名」的映射，
`check_status_labels.DOMAINS` 有 12 个以 Java 枚举为来源的状态域。两份登记各自完整，但没有一处
要求它们**说得上是同一件事**。实测差集：

- 15 个被列映射引用的枚举里，**6 个在域表里找不到同名域**：
  `ReconTicketStatus`、`ReconciliationDiffType` 是「同一份 Java 枚举、两个脚本各写一个名字」——
  域表叫 `TicketStatus` / `DiffType`，列守卫用类名；
  `Direction`、`ItemKind`、`Kind`、`PeriodUnit` 则是**根本没有域**。
- 域表里 `AuditAction`、`DiffType`、`TicketStatus` 三个域没有任何列引用它们。

后果分两类，都是静默的：

1. **名字分叉**。域表读的是 `ReconTicketStatus.java` 的取值、列守卫读的是同一文件的 CHECK，
   两边取值恰好相等所以谁都不报；一旦有人只改一侧的枚举名（或给域换个 source 文件），
   「域的取值」与「列的取值」就会各自漂移，而 R1 只比对 CHECK 与 `parse_enums()` 的结果，
   看不到域表那一侧。
2. **列有枚举却没有域**。`journal_line.direction` 的值域被 CHECK 与 `LedgerPort.Direction`
   双重上锁，但域表不知道有这一列，于是前端标签、契约枚举溯源都不会覆盖它——这正是 ADR 0169
   给 `diff_type` 建域时要解决的问题，却在 `direction`、`kind`、`period_unit` 上重演。

## 决策

### 一、列映射的枚举名必须落到状态域，落不到的显式登记豁免

`ENUM_BY_COLUMN` 的每个取值（15 个枚举名）必须满足下面之一，否则红：

- 域表里**有同名 enum 域**；
- 经 `DOMAIN_ALIAS` 解析到某个 enum 域，且源枚举的取值集合与该域相等；
- 登记在 `NO_DOMAIN` 里，值为 `free:<理由>`。

`DOMAIN_ALIAS` 专门记录「同一份 Java 枚举在两个脚本里的两个名字」：

```python
DOMAIN_ALIAS = {
    # 列守卫按枚举类名写，域表按短名写（ADR 0174 建域时的命名）
    "ReconTicketStatus": "TicketStatus",
    "ReconciliationDiffType": "DiffType",
}
```

不把域表改名去迁就类名，因为域名已被 `check_contract_enums`、契约的 `domain:Xxx` 与多篇 ADR
引用；改名是零收益的重命名，别名表把「两个名字指同一份枚举」这件事显式记下来更诚实。

### 二、四个「不是状态」的枚举进 NO_DOMAIN，理由必须成立

`NO_DOMAIN` 不是放行条，它要回答一个问题：**为什么这个枚举不该成为状态域**。
四个枚举的共同点是「取值有限的分类，没有状态机语义，前端用局部映射渲染」：

| 枚举 | 列 | 前端现状 | 不建域的理由 |
|---|---|---|---|
| `Direction` | `journal_line.direction` | `LedgerIntegrityView.vue` 内联三元 `'借' / '贷'` | 借贷方向是账本内部口径，不对外成对展示 |
| `ItemKind` | `recon_item.kind` 等三列 | `SettlementListView.vue` 的 `itemKindLabel()` 局部映射 | 与 `PAYMENT/REFUND` 状态标签共用文案，建域会与 `PaymentStatus` 抢同一批键 |
| `Kind` | `channel_statement.kind` | 渠道流水页只用 `kind` 做筛选 | 渠道侧口径，本地只做比对 |
| `PeriodUnit` | `plan/subscription.period_unit` | `PlanListView.vue` 的表单单选按钮 | 表单选项而非状态展示 |

### 三、豁免必须能被反证

`NO_DOMAIN` 每条的守卫：

- 键必须真被 `ENUM_BY_COLUMN` 用到（僵尸豁免算失效）；
- 值必须是 `free:` 前缀，且理由不少于 10 个字符；
- 该枚举的**取值集合不得等于任何状态域的取值集合**——相等说明它就是某个状态域的另一个名字，
  应该写 `DOMAIN_ALIAS` 而不是豁免（同 ADR 0177 的 R5）。

`DOMAIN_ALIAS` 每条的守卫：目标必须是存在的 enum 域、源与目标不同名、源不得同时出现在
`NO_DOMAIN` 里（同一枚举不能既说「有域」又说「没域」）。

### 四、防空真下限

`MIN_DOMAIN_LINKED = 11`：15 个被引用的枚举里 11 个（9 个同名 + 2 个经别名）必须真正落到域上。
全进 `NO_DOMAIN` 也能让脚本通过，下限让「把豁免当默认值」立刻暴露。

## 实现

`scripts/check_column_domains.py`：

- 新增 `DOMAIN_ALIAS`、`NO_DOMAIN`、`MIN_DOMAIN_LINKED`；
- 新增 `status_enum_domains()`：从 `check_status_labels.DOMAINS` 取 `rule == "enum"` 的域名集合
  （域表是单一来源，不在这里重抄）；
- R7 段（`main()` 里 `check_enum_domain_links()`）：四条规则 + 下限 + 命中统计；
- 输出追加一段：`15 个列映射枚举：13 个落到状态域（2 个经别名），4 个显式豁免`。

`docs/adr/index.md` 追加 0179 行。

## 取舍

**为什么不直接把这四个枚举建成域。** 域表不是「枚举登记处」，它驱动的是前端状态标签（
`check_status_labels` 的 98 个标签键）与契约枚举溯源（`check_enum_sources`、`check_contract_enums`）。
给 `Direction` 建域，就要在契约里给它补 `x-enum-source`、在前端建标签表——而借贷方向从未以
「状态」出现在任何一个接口响应里（只在账本视图的分录行内），照搬成域是把一套口径套到不适用
的对象上，随后必然靠 `coverage: advisory` 之类的开关再绕过去。

**为什么用别名而不是统一命名。** 两个脚本读的是同一个 `.java` 文件，改名不改变任何事实，只制造
一次跨 5 个文件的机械改动，且必须在 ADR 里解释「为什么历史叫 DiffType」。别名表用两行代码把
「这两个名字指同一份枚举」变成可执行的断言，并顺带校验取值集合相等。

**已知限制。** 别名只覆盖 `ENUM_BY_COLUMN` 单向引用的枚举；`check_status_labels` 里以 `check:` 读
建表 CHECK 的 6 个域与列守卫的对应关系由 ADR 0178 的 R6 守，两条链在「列」上汇合，但还没有
统一的「一张表管全部」——本 ADR 没有把两张表合并，因为合并会牵动 `check_contract_enums` 的
`load_domains` 委托链，收益不抵风险。

## 反向验证

七段，每段改一处、跑一次脚本、确认红且报错文案指向该处，恢复后回绿：

1. 把 `("recon_diff_ticket", "status")` 的枚举名改成 `TicketStatusX`（无域、无别名、无豁免）；
2. 删掉 `DOMAIN_ALIAS` 里的 `ReconTicketStatus` 一条；
3. 把 `DOMAIN_ALIAS` 的 `TicketStatus` 改成不存在的域 `TicketState`；
4. 把 `Direction` 从 `NO_DOMAIN` 删掉；
5. 给 `NO_DOMAIN` 加一个没被引用的键 `RefundStatus`；
6. 把 `NO_DOMAIN` 的 `ItemKind` 理由改成 `free:` 后不足 10 字符；
7. 把 `Direction` 的豁免理由换成「取值等于 `InvoiceKind` 的集合」的场景（把 `Direction` 改登记成
   `DOMAIN_ALIAS: "InvoiceKind"` 会因集合不等而红）。
