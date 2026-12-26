#!/usr/bin/env python3
"""校验枚举列的值域：建表 CHECK、后端枚举、SQL 字面量三处一致（ADR 0175）。

M126（ADR 0174）只守了 `status` 一列。但迁移里以 `CHECK (col IN (...))` 上锁的列还有 9 个：
`kind`、`direction`、`period_unit`、`invoice_kind`、`diff_type`、`conclusion`、`role`、
`target_type`、`batch_status`。它们的值域同样有三份口径（建表约束 / 后端枚举或常量 / SQL 字面量），
同样各自演化，同样无人比对：

- 列名不是键。`direction` 在 `journal_line` 是 DEBIT/CREDIT、在 `settlement_month_statement_item`
  是 SETTLE/REVERSE；`target_type` 在 `manual_review` 是 PAYMENT/REFUND、在 `audit_log` 是任意
  资源名。M126 的映射键是表名，直接扩列会在这里错配；
- `recon_item.diff_type` 决定对账差异分类，CHECK 少一个取值就是「写不进去」，多一个就是
  「写进去但代码不认」，两条都会让差异静默落到兜底分支；
- `journal_line.direction` 40 处字面量，借贷写反编译期不报。

检查分三条：

1. R1 定义侧：按 Flyway 版本顺序解析每个 (表, 列) 的**有效域**（CREATE 内联 CHECK、ALTER ADD
   覆盖、ALTER DROP 按约束名反查清空、可空列的 `col IS NULL OR col IN (...)`）。有后端枚举的
   要求域与枚举常量双向相等；无枚举的进 NO_ENUM 白名单并写明理由；
2. R1b 缺约束侧：有枚举列但没有任何 CHECK 的表必须进 NO_CHECK 白名单，防止新表加列不写约束；
   白名单的值必须是 `domain:<域名>` 或 `free:<理由>`（R6），只写一句自由文本不算数；
3. R2 引用侧：主代码里 `alias.col = 'X'` 与 `alias.col IN (...)` 的每个取值必须落在该 (表, 列)
   的域内。别名解析不出即报错，不静默跳过（ADR 0165）；无法静态解析的三类边界（CTE 名、派生表
   别名、自由取值列）必须逐条登记，登记条目必须命中。
4. R6 白名单↔域闭环（ADR 0178）：NO_ENUM / NO_CHECK 的 `domain:` 必须指向存在、且绑定同一列的
   状态域（有 CHECK 时集合还要相等）；写成 `free:` 而该列其实有域承载的，说明域存在却没接上；
   反过来，状态域绑定的列必须被列守卫看见——域读了 CHECK、列守卫却说这列允许裸列，就是两边
   各说各话。
5. R7 列映射↔状态域（ADR 0179）：ENUM_BY_COLUMN 引用的每个枚举必须落到同名 enum 域、经
   DOMAIN_ALIAS 解析到域（取值还要相等）、或登记进 NO_DOMAIN（值 `free:<理由>`，取值不得等于
   任何 enum 域）。缺了这一段，同一份 `.java` 在两个脚本里可以各叫一个名字，而两边都不报。
6. R8 词表↔迁移（ADR 0180）：解析器返回迁移里**全部**带 CHECK 的 (表, 列)，CHECK_COLUMNS 只做
   关注范围；迁移里有带 CHECK 而词表没有的列、或词表里点了迁移中不存在的列，都报红。缺了这一段，
   新增一列带 CHECK 却不加词表，这一列在 `live` 与 `has_column` 里同时不存在，R1/R1b/R2 全不涉及。

退出码：0 全部通过；1 有缺口；2 脚本自身解析不出预期结构（守卫）。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

REPO = Path(__file__).resolve().parents[1]
MIGRATION_DIR = REPO / "yichen-pay-app/src/main/resources/db/migration"
APP_MAIN = REPO / "yichen-pay-app/src/main/java"
CORE_MAIN = REPO / "yichen-pay-core/src/main/java"

sys.path.insert(0, str(Path(__file__).resolve().parent))
import check_status_labels as status_labels  # noqa: E402  域表的单一来源（ADR 0178）

# 关注列：凡在建表/改表里以 `CHECK (col IN (...))` 上锁的枚举列。
# 这张表现在只是「关注范围」，不再是解析输入（ADR 0180）：parse_check_domains() 返回迁移里全部带
# CHECK 的列，R8 负责双向对账——漏收一列会立刻报红，而不是像 M131 之前那样让这一列在脚本里消失。
CHECK_COLUMNS = {
    "status",
    "kind",
    "direction",
    "period_unit",
    "invoice_kind",
    "diff_type",
    "conclusion",
    "role",
    "target_type",
    "batch_status",
}

# (表, 列) → 后端枚举短名。键必须是二元组，理由见模块 docstring 的「列名不是键」。
# 逐条写理由：表名与枚举名并不同形（recon_diff_ticket → ReconTicketStatus），
# 自动按名字配对在 ADR 0120 的实践里证明不可靠。
ENUM_BY_COLUMN = {
    # 支付单：PaymentStatus 八个态，V38 起有 ck_payment_status 上锁
    ("payment_order", "status"): "PaymentStatus",
    # 退款单：RefundStatus 四个态，V38 起有 ck_refund_status 上锁
    ("refund_order", "status"): "RefundStatus",
    # 订阅：五态（V26 从 V14 的四态扩入 PAUSED）
    ("subscription", "status"): "SubscriptionStatus",
    # 账单：DRAFT/OPEN/PAID/VOID
    ("invoice", "status"): "InvoiceStatus",
    # 订阅支付方式：ACTIVE/REVOKED
    ("subscription_payment_method", "status"): "PaymentMethodStatus",
    # 套餐：ACTIVE/ARCHIVED
    ("plan", "status"): "PlanStatus",
    # 套餐价目：ACTIVE/RETIRED
    ("plan_price", "status"): "PlanPriceStatus",
    # 结算批次：五态（V30 加 SETTLED、V31 加 REVERSED）
    ("settlement_batch", "status"): "SettlementStatus",
    # 对账差异工单：OPEN/RESOLVED
    ("recon_diff_ticket", "status"): "ReconTicketStatus",
    # 记账分录方向：DEBIT/CREDIT（LedgerPort.Direction，账本借贷平衡的基础）
    ("journal_line", "direction"): "Direction",
    # 对账差异分类：五个取值，决定工单是不是要开
    ("recon_item", "diff_type"): "ReconciliationDiffType",
    # 结算明细来源单据类型：PAYMENT/REFUND（SettlementBatch.ItemKind）
    ("recon_item", "kind"): "ItemKind",
    ("settlement_item", "kind"): "ItemKind",
    ("settlement_statement_item", "kind"): "ItemKind",
    # 套餐账期单位：DAY/MONTH（可空列，CHECK 写成 `col IS NULL OR col IN (...)`）
    ("plan", "period_unit"): "PeriodUnit",
    ("subscription", "period_unit"): "PeriodUnit",
    # 账单类型：PERIOD/PRORATION
    ("invoice", "invoice_kind"): "InvoiceKind",
    # 渠道流水类型：PAYMENT/REFUND（ChannelStatementPort.Kind，写入点只有 .name() 一处）
    ("channel_statement", "kind"): "Kind",
    # 差异工单的类型抄自对账明细，域必须与 recon_item.diff_type 完全相同
    ("recon_diff_ticket", "diff_type"): "ReconciliationDiffType",
}

# 有 CHECK 值域但没有后端枚举的 (表, 列)。值必须以两种前缀之一开头（ADR 0178）：
#   domain:Xxx —— 这一列的值域由 check_status_labels 的 Xxx 域承载，域必须绑定同一列、集合相等；
#   free:理由  —— 真的没有域承载，理由要写清「为什么不必建」，且一旦有人给这列建域，本行必须改 domain。
# 自由文本已经不算数：只写一句理由就放行的白名单，会把「校验」换成「一句话」（同 ADR 0177 的 contract）。
NO_ENUM = {
    ("app_user", "role"): "domain:UserRole",
    ("manual_review", "conclusion"): "domain:ManualReviewConclusion",
    ("manual_review", "target_type"): "domain:ManualReviewTargetType",
    ("settlement_month_statement_item", "direction"): "free:SETTLE/REVERSE 是月报行方向的投影，"
    "由 SettlementMonthlyQuery 的 union 直接产出，不落聚合、不建模迁移",
    ("settlement_statement", "batch_status"): "free:CONFIRMED/SETTLED/REVERSED 由结算批次状态抄写，"
    "MonthDriftStatus 之类是漂移结论而非本列值域，后端没有独立枚举",
    ("settlement_month_statement_item", "batch_status"): "free:值域是结算批次状态的运行时子集"
    "（月报只取 settled_at / reversed_at 落在当月内的批次，因此只会是 SETTLED/REVERSED），"
    "与 settlement_statement.batch_status 的三值域不同，没有共享枚举可对齐",
    ("recon_batch", "status"): "domain:ReconBatchStatus",
    ("outbox_event", "status"): "domain:OutboxStatus",
    ("merchant", "status"): "domain:MerchantStatus",
    ("merchant_api_key", "status"): "free:ACTIVE/REVOKED 与支付方式同形但语义独立（密钥生命周期），未建枚举",
}

# 有枚举列但没有任何 CHECK 约束的 (表, 列)。允许裸列的唯一情形是「值不是本地产生的」。
# 值同样必须以 domain: 或 free: 开头；domain: 时域必须真的绑定这一列（没有 CHECK 时域就是唯一来源）。
NO_CHECK: dict[tuple[str, str], str] = {
    ("channel_statement", "status"): "free:状态原样来自渠道账单（Stripe 的 charge/refund 口径），"
    "本地只落库与比对入账，不做迁移，也就不该用 CHECK 把渠道的新状态挡在门外",
    ("outbox_event", "aggregate_type"): "domain:OutboxAggregateType",
}

# 同一份 Java 枚举在两个脚本里的两个名字（ADR 0179）。列守卫按枚举类名写，域表按短名写；
# 两边读的是同一个 .java 文件，但没有任何东西保证这两个名字指的是同一份枚举。
DOMAIN_ALIAS = {
    "ReconTicketStatus": "TicketStatus",
    "ReconciliationDiffType": "DiffType",
}

# 被列映射引用、但不当状态域的枚举。值必须是 free:<理由>，理由是「为什么不必建域」而不是
# 「为什么可以跳过」：域的用途是驱动前端状态标签与契约枚举溯源，分类型取值（借贷方向、
# 明细来源、账期单位）在前端走局部映射（check_status_labels 的 frontend_blocks 守），
# 建成域会与真正的状态标签抢同一批键（ADR 0179）。
NO_DOMAIN = {
    "Direction": "free:借贷方向是账本内部口径，只有 LedgerIntegrityView 的分录行以三元显示，"
    "没有对外作为状态成对展示的接口",
    "ItemKind": "free:PAYMENT/REFUND 借用支付状态的中文标签渲染明细来源，"
    "建成域会与 PaymentStatus 抢同一批前端键",
    "Kind": "free:渠道流水类型是渠道侧口径，本地只用于比对入账，前端仅作筛选条件",
    "PeriodUnit": "free:账期单位只出现在套餐表单的单选按钮上，属于选项而非状态展示",
}

# 自由取值列：列名像枚举，但取值域由别的机制守，或本身就是开放的资源名。
FREE_DOMAIN = {
    ("audit_log", "target_type"): "资源名集合由 AuditAction 的动作-资源配对表决定（ADR 0171/0173 的 "
    "check_audit_actions 守），列本身没有 CHECK，也不该有——新增资源就会新增取值",
}

# 静态解析不到真实表的作用域：CTE 名、派生表别名、聚合投影出来的伪列。
# 别名不是表名，按它去 domains 里查会得到 None，而「查不到就跳过」正是静默失效。
# 逐条登记（文件相对路径, 作用域名, 列）并写清真实归属，登记条目必须命中，命中不到算失效。
NON_TABLE_SCOPE: dict[tuple[str, str, str], str] = {
    (
        "yichen-pay-app/src/main/java/io/github/rock/yichen/pay/app/console/ConsoleQueryRepository.java",
        "tagged",
        "direction",
    ): "商户余额 CTE，投影列取自 journal_line jl.direction，同上",
    (
        "yichen-pay-app/src/main/java/io/github/rock/yichen/pay/app/console/ConsoleQueryRepository.java",
        "tagged",
        "kind",
    ): "商户余额 CTE 的 kind 是 `CASE … END AS kind` 算出来的归类标签（SETTLE/UNSETTLE 等），"
    "不是任何表的 kind 列",
    (
        "yichen-pay-app/src/main/java/io/github/rock/yichen/pay/app/console/ConsoleQueryRepository.java",
        "attributed",
        "kind",
    ): "attributed CTE 的 kind 由 `CASE WHEN t.is_payment THEN 'PAYMENT' ELSE 'REFUND' END` 产出，"
    "同文件另有一处把人工凭证归成 MANUAL/MANUAL_REVERSAL/SETTLE/UNSETTLE，都不是表列",
    (
        "yichen-pay-app/src/main/java/io/github/rock/yichen/pay/app/settlement/SettlementMonthlyQuery.java",
        "e",
        "direction",
    ): "`FROM (<union>) e` 派生表别名，union 内部是 settlement_month_statement_item 的 SETTLE/REVERSE "
    "与 settlement_batch 的两条分支，本轮不解析派生表",
}

# 拼 SQL 片段的方法：别名由调用方作为 prefix 拼进来，静态解析不到。
# 键是（相对路径，方法名，列，字面量取值），必须逐条命中，命中不到算豁免失效。
SCOPELESS_EXEMPT: dict[tuple[str, str, str, str], str] = {
    (
        "yichen-pay-app/src/main/java/io/github/rock/yichen/pay/app/console/ConsoleQueryRepository.java",
        "appendStalled",
        "status",
        "PAYING",
    ): "appendStalled 只拼 WHERE 片段，前缀由调用方传入；三处调用（177 行 po.、258 行空串接 payment_order、"
    "2933 行 po.）都作用在 payment_order 的悬置单上，表名在调用方的 SQL 里",
}
hit_exemptions: set[tuple[str, str, str, str]] = set()
hit_unresolved: set[tuple[str, str, str]] = set()
# 防空真下限：解析到的域太少、字面量太少、枚举太少，都说明脚本读错了结构而不是仓库变干净了
MIN_DOMAINS = 22
MIN_DOMAIN_BOUND = 7
# 列映射引用的枚举里，落到状态域（同名或经别名）的条数下限：全进 NO_DOMAIN 也能通过，
# 下限让「把豁免当默认值」立刻暴露（ADR 0179）。实测 15 个里 11 个落域（9 同名 + 2 别名）。
MIN_DOMAIN_LINKED = 11
MIN_ENUM_DOMAINS = 14
MIN_LITERALS = 150
MIN_ENUM_TYPES = 8
# 迁移里解析出的「带 CHECK 值域的列名」数下限：词表漏收或解析器读空都会让 R1 变成空真（ADR 0180）。
MIN_CHECK_COLUMN_NAMES = 8

COLUMN_ALT = "|".join(sorted(CHECK_COLUMNS, key=len, reverse=True))

CREATE_TABLE = re.compile(r"CREATE\s+TABLE\s+(?:IF\s+NOT\s+EXISTS\s+)?([a-z_][a-z0-9_]*)\s*\(", re.I)
COLUMN_DEF = re.compile(rf"\b({COLUMN_ALT})\s+VARCHAR", re.I)
ALTER_ADD_COLUMN = re.compile(
    rf"ALTER\s+TABLE\s+([a-z_][a-z0-9_]*)\s+ADD\s+(?:COLUMN\s+)?({COLUMN_ALT})\s+VARCHAR", re.I
)
# 迁移里任意类型的列（不限于关注列）：R6 判「域绑定的列是否真存在」要用全列，
# 用 has_column 会把域自己新增的列判成「不存在」（ADR 0178）。
# 注意 statements() 会把整条语句压成一行，所以不能用行首锚点，必须按顶层逗号切段后逐段匹配。
COLUMN_HEAD = re.compile(
    r"\s*([a-z_][a-z0-9_]*)\s+"
    r"(?:VARCHAR|TEXT|CHAR|INT|INTEGER|BIGINT|SMALLINT|NUMERIC|BOOLEAN|TIMESTAMPTZ|DATE|JSONB)\b",
    re.I,
)
ALTER_ANY_COLUMN = re.compile(
    r"ALTER\s+TABLE\s+([a-z_][a-z0-9_]*)\s+ADD\s+(?:COLUMN\s+)?([a-z_][a-z0-9_]*)\s+"
    r"(?:VARCHAR|TEXT|CHAR|INT|INTEGER|BIGINT|SMALLINT|NUMERIC|BOOLEAN|TIMESTAMPTZ|DATE|JSONB)\b",
    re.I,
)
# 内联/独立 CHECK：`CHECK (col IN (...))` 与可空列的 `CHECK (col IS NULL OR col IN (...))`
CHECK_IN = re.compile(rf"CHECK\s*\(\s*(\w+)\s+IN\s*\(", re.I)
CHECK_NULLABLE = re.compile(rf"CHECK\s*\(\s*(\w+)\s+IS\s+NULL\s+OR\s+\1\s+IN\s*\(", re.I)
CONSTRAINT_NAME = re.compile(r"CONSTRAINT\s+(\w+)", re.I)
ALTER_DROP = re.compile(
    r"ALTER\s+TABLE\s+([a-z_][a-z0-9_]*)\s+DROP\s+CONSTRAINT\s+(?:IF\s+EXISTS\s+)?(\w+)", re.I
)
ALTER_ADD = re.compile(r"ALTER\s+TABLE\s+([a-z_][a-z0-9_]*)\s+ADD\s+CONSTRAINT\s+(\w+)", re.I)
SQL_VALUE = re.compile(r"'([A-Z][A-Z0-9_]*)'")

ENUM_DEF = re.compile(
    r"^\s*(?:public\s+|private\s+|protected\s+|static\s+|final\s+)*enum\s+([A-Z]\w*)\s*\{", re.M
)
# 常量行：整行只有一个大写标识符（可带一个逗号/分号）。不限缩进，因为嵌套枚举的常量缩进更深；
# 作用域限制在枚举体内，方法体里的代码行不会命中（有 `=`、`(`、`return` 等）。
ENUM_CONST = re.compile(r"^\s*([A-Z][A-Z0-9_]*)\s*[,;]?\s*$", re.M)

METHOD_HEAD = re.compile(
    r"^    (?:public|private|protected|static)\b[^;{()]*?\b(\w+)\s*\([^;{]*\)\s*\{", re.M
)
# 表定义：别名可有可无。`UPDATE outbox_event\n SET status = 'PENDING'` 这种无别名写法是主流，
# 早期只认「表名 + 别名」，导致 outbox_event 根本没被登记，无别名 status 于是错配到别处的表。
TABLE_REF = re.compile(r"(?<![\w:])(?:FROM|JOIN|UPDATE|INTO)\s+([a-z_][a-z0-9_]*)\b", re.I)
ALIAS_TAIL = re.compile(r"\s+(?:AS\s+)?([a-z][a-z0-9_]*)\b(?!\s*\()", re.I)
# 别名不能是 SQL 关键字：`... >= :from AND ...` 里的 `:from` 曾被当成 FROM 关键字（前面不是词字符，
# 词边界成立），把后面的 `AND` 读成别名。`(?<![\w:])` 挡住参数名，这张表再挡一遍兜底。
SQL_KEYWORDS = {
    "and", "or", "where", "on", "set", "values", "select", "from", "join", "left",
    "right", "inner", "outer", "order", "group", "by", "limit", "offset", "union",
    "as", "using", "when", "then", "else", "end", "case", "not", "in", "is", "null",
}
EQ_LITERAL = re.compile(rf"\b(\w+)\.({COLUMN_ALT})\s*=\s*'([A-Z][A-Z0-9_]*)'")
IN_LITERAL = re.compile(rf"\b(\w+)\.({COLUMN_ALT})\s+IN\s*\(([^)]{{0,300}})\)", re.I)
# 无别名写法：`UPDATE refund_order SET status = 'PROCESSING'`、`COUNT(*) FILTER (WHERE status = 'OPEN')`
# 前面是 `.` 的不算（那是 alias.col，走上一条路径）。
BARE_EQ = re.compile(rf"(?<![.\w])({COLUMN_ALT})\s*=\s*'([A-Z][A-Z0-9_]*)'")
BARE_IN = re.compile(rf"(?<![.\w])({COLUMN_ALT})\s+IN\s*\(([^)]{{0,300}})\)", re.I)

problems: list[str] = []


def fail(msg: str) -> None:
    problems.append(msg)


def migration_files() -> list[Path]:
    files = []
    for p in MIGRATION_DIR.glob("V*.sql"):
        m = re.match(r"V(\d+)__", p.name)
        if m:
            files.append((int(m.group(1)), p))
    return [p for _, p in sorted(files)]


def statements(text: str) -> list[str]:
    """去掉 `--` 注释行后按分号切语句。迁移都是纯 DDL，没有函数体，切法成立。"""
    kept = [ln for ln in text.splitlines() if not ln.strip().startswith("--")]
    return [s for s in " ".join(kept).split(";") if s.strip()]


def paren_values(text: str, open_paren: int) -> tuple[list[str], int]:
    """从 `(` 之后读到配对的 `)`，返回（引号里的取值，结束位置）。"""
    depth = 1
    i = open_paren
    while i < len(text) and depth:
        if text[i] == "(":
            depth += 1
        elif text[i] == ")":
            depth -= 1
        i += 1
    return SQL_VALUE.findall(text[open_paren:i]), i


def parse_check_domains() -> tuple[dict[tuple[str, str], set[str]], set[tuple[str, str]]]:
    """返回（**全部**带 IN/NULL-CHECK 的 (表, 列) 有效域，有该列定义但可能没约束的 (表, 列) 集合）。

    按版本顺序累积：CREATE 内联 CHECK 登记、ALTER ADD 覆盖、ALTER DROP 按约束名反查清空。
    DROP 必须按约束名反查列：`DROP CONSTRAINT ck_settlement_status` 只给约束名，
    不给列名，不知道它管的是哪一列就没法清空。

    这里不再按 CHECK_COLUMNS 过滤（ADR 0180）：此前两处 `if col not in CHECK_COLUMNS: continue`
    让「词表漏收一列」等于「这一列没人守」，而词表本身只靠 docstring 一句约定维护。现在解析器
    返回迁移里真实存在的全部 CHECK 列，词表退化为「关注范围」，由 R8 双向对账。
    """
    live: dict[tuple[str, str], set[str]] = {}
    owner: dict[tuple[str, str], tuple[str, str]] = {}
    has_column: set[tuple[str, str]] = set()

    for path in migration_files():
        for stmt in statements(path.read_text(encoding="utf-8")):
            created = CREATE_TABLE.search(stmt)
            if created:
                table = created.group(1).lower()
                body = stmt[created.end() :]
                for col in COLUMN_DEF.findall(body):
                    has_column.add((table, col.lower()))
                for pattern in (CHECK_IN, CHECK_NULLABLE):
                    for m in pattern.finditer(body):
                        col = m.group(1).lower()
                        values, _ = paren_values(body, m.end())
                        live[(table, col)] = set(values)
                        # 约束名取「这条 CHECK 之前最近的一个 CONSTRAINT」：body 里有多条约束，
                        # 用 search 会永远拿到第一条，DROP 时就清错了列（subscription.status 踩过）。
                        names = list(CONSTRAINT_NAME.finditer(body[: m.start()]))
                        if names:
                            owner[(table, names[-1].group(1).lower())] = (table, col)
                continue
            added_column = ALTER_ADD_COLUMN.search(stmt)
            if added_column:
                has_column.add((added_column.group(1).lower(), added_column.group(2).lower()))
            dropped = ALTER_DROP.search(stmt)
            if dropped:
                key = owner.get((dropped.group(1).lower(), dropped.group(2).lower()))
                if key:
                    live.pop(key, None)
                continue
            added = ALTER_ADD.search(stmt)
            if added:
                table = added.group(1).lower()
                constraint = added.group(2).lower()
                for pattern in (CHECK_IN, CHECK_NULLABLE):
                    m = pattern.search(stmt)
                    if not m:
                        continue
                    col = m.group(1).lower()
                    values, _ = paren_values(stmt, m.end())
                    key = (table, col)
                    if key in live and live[key] != set(values):
                        fail(
                            f"表 {table}.{col} 同时存在两个取值不同的 CHECK 约束（{constraint}），"
                            "有效域不唯一；请先 DROP 旧约束再 ADD"
                        )
                    live[key] = set(values)
                    owner[(table, constraint)] = key
                    break

    return live, has_column


def parse_enums() -> dict[str, set[str]]:
    """解析全部 Java 枚举（含嵌套、非 public）。

    短名必须唯一：`Direction` 与 `ItemKind` 都是嵌套枚举，靠短名映射到 (表, 列)，
    两个不同枚举同名会让映射悄悄指向错的那个。
    """
    enums: dict[str, set[str]] = {}
    dupes: dict[str, set[str]] = {}
    for root in (CORE_MAIN, APP_MAIN):
        for path in root.rglob("*.java"):
            text = path.read_text(encoding="utf-8")
            for m in ENUM_DEF.finditer(text):
                body = text[m.end() :]
                depth = 1
                end = len(body)
                for i, ch in enumerate(body):
                    if ch == "{":
                        depth += 1
                    elif ch == "}":
                        depth -= 1
                        if depth == 0:
                            end = i
                            break
                consts = set(ENUM_CONST.findall(body[:end]))
                if not consts:
                    continue
                name = m.group(1)
                if name in enums and enums[name] != consts:
                    dupes.setdefault(name, set()).add(path.name)
                enums.setdefault(name, set()).update(consts)
    referenced = set(ENUM_BY_COLUMN.values())
    for name, files in sorted(dupes.items()):
        # 只有被 (表, 列) 映射引用的短名才要求全局唯一：仓库里还有 Outcome 这种
        # 两个 Job 各自私有的内部枚举，它们不参与列值域，同名无妨。
        if name in referenced:
            fail(f"枚举短名 {name} 在多个文件里定义且取值不同（{sorted(files)}），(表, 列) 映射会错配")
    return enums


def method_bodies(text: str) -> list[tuple[int, int, str]]:
    spans = []
    for m in METHOD_HEAD.finditer(text):
        start = text.find("{", m.start())
        depth = 0
        for i in range(start, len(text)):
            if text[i] == "{":
                depth += 1
            elif text[i] == "}":
                depth -= 1
                if depth == 0:
                    spans.append((m.start(), i + 1, m.group(1)))
                    break
    return spans


def table_refs(scope: str) -> list[tuple[str, str | None, int]]:
    """(表名, 别名或 None, 位置)。别名位置再判一次 SQL 关键字，`SET` / `WHERE` 不算别名。"""
    refs = []
    for m in TABLE_REF.finditer(scope):
        table = m.group(1).lower()
        alias = None
        tail = ALIAS_TAIL.match(scope[m.end() : m.end() + 48])
        if tail and tail.group(1).lower() not in SQL_KEYWORDS:
            alias = tail.group(1).lower()
        refs.append((table, alias, m.start()))
    return refs


def alias_tables(scope: str) -> dict[str, set[str]]:
    found: dict[str, set[str]] = {}
    for table, alias, _ in table_refs(scope):
        if alias:
            found.setdefault(alias, set()).add(table)
    return found


def nearest_table(scope: str, offset: int) -> str | None:
    """无别名时按位置取最近的一次表定义。多表查询里「无别名的 status」本身就是 ambiguous SQL，
    实际写不出来，所以「最近」在这里不会撞歧义。"""
    best: tuple[int, str] | None = None
    for table, _, pos in table_refs(scope):
        dist = abs(offset - pos)
        if best is None or dist < best[0]:
            best = (dist, table)
    return best[1] if best else None


def string_spans(text: str) -> list[tuple[int, int]]:
    """所有 Java 双引号字符串（含 `\"\"\"` 文本块）的区间。

    SQL 只可能写在 Java 字符串里，所以「所在字符串」就是这条 SQL 的真实作用域：
    一个 jdbc.sql(...) 一个字符串，比按方法切准得多（一个方法常有多条 SQL）。
    """
    spans = []
    i, n = 0, len(text)
    while i < n:
        if text[i] != '"':
            i += 1
            continue
        if text.startswith('"""', i):
            end = text.find('"""', i + 3)
            if end < 0:
                break
            spans.append((i, end + 3))
            i = end + 3
            continue
        j = i + 1
        while j < n:
            if text[j] == "\\":
                j += 2
                continue
            if text[j] == '"':
                break
            j += 1
        spans.append((i, min(j + 1, n)))
        i = j + 1
    return spans


def check_references(
    domains: dict[tuple[str, str], set[str]], enums: dict[str, set[str]]
) -> tuple[int, int, int]:
    """R2：逐处校验 SQL 字面量。返回（字面量取值总处数，解析不出的处数，命中豁免的处数）。"""
    total = 0
    unresolved = 0
    exempted = 0

    for path in sorted(APP_MAIN.rglob("*.java")):
        text = path.read_text(encoding="utf-8")
        if not any(col in text for col in CHECK_COLUMNS):
            continue
        rel = str(path.relative_to(REPO))
        spans = method_bodies(text)
        literals = string_spans(text)
        whole = alias_tables(text)

        def method_at(pos: int) -> tuple[int, int, str, str] | None:
            for start, end, name in spans:
                if start <= pos < end:
                    return start, end, name, text[start:end]
            return None

        def literal_at(pos: int) -> tuple[int, int, str] | None:
            for start, end in literals:
                if start <= pos < end:
                    return start, end, text[start:end]
            return None

        def domain_of(table: str, column: str) -> set[str] | None:
            key = (table, column)
            if key in domains:
                return domains[key]
            enum_name = ENUM_BY_COLUMN.get(key)
            if enum_name and enum_name in enums:
                return enums[enum_name]
            return None

        def verify(pos: int, alias: str | None, column: str, value: str, snippet: str) -> None:
            nonlocal total, unresolved, exempted
            total += 1
            method = method_at(pos)
            if alias is None:
                # 作用域优先取所在字符串字面量：一个 jdbc.sql 对应一个 SQL，比「方法内最近表」准。
                # 方法里有好几条 SQL 时，方法级会把上一条的表错配给这一条。
                literal = literal_at(pos)
                scope, origin = (literal[2], literal[0]) if literal else (
                    (method[3], method[0]) if method else (text, 0)
                )
                table = nearest_table(scope, pos - origin)
                if table is None and literal is not None and method is not None:
                    table = nearest_table(method[3], pos - method[0])
                # 刻意不再往「全文件最近表」退：跨方法猜表会把 manual_review 之类错配给 payment_order，
                # 与其猜错，不如报出来要求加别名或进豁免清单。
                if table is None:
                    key = (rel, method[2] if method else "", column, value)
                    if key in SCOPELESS_EXEMPT:
                        exempted += 1
                        hit_exemptions.add(key)
                        return
                    unresolved += 1
                    fail(
                        f"{rel}: 无别名的 {column} = '{value}' 在方法内找不到所属表（{snippet}）；"
                        "请写成 alias.col 并把表定义放进同一方法，或在 SCOPELESS_EXEMPT 写明理由"
                    )
                    return
                scope_note = "无别名·字面量内最近表" if literal else "无别名·方法内最近表"
            else:
                tables: set[str] = set()
                if method:
                    tables = alias_tables(method[3]).get(alias.lower(), set())
                if not tables:
                    # 退回整文件：仅当该别名在全文件里唯一指向一张表时接受
                    tables = whole.get(alias.lower(), set())
                    if len(tables) != 1:
                        key = (rel, alias.lower(), column)
                        if key in NON_TABLE_SCOPE:
                            exempted += 1
                            hit_unresolved.add(key)
                            return
                        unresolved += 1
                        fail(
                            f"{rel}: 别名 {alias} 无法解析到表（{snippet}）；"
                            "请把表定义放进同一方法，或在 NON_TABLE_SCOPE 登记它是 CTE / 派生表"
                        )
                        return
                    scope_note = "文件级唯一"
                else:
                    scope_note = "方法级"
                if len(tables) > 1:
                    key = (rel, alias.lower(), column)
                    if key in NON_TABLE_SCOPE:
                        exempted += 1
                        hit_unresolved.add(key)
                        return
                    unresolved += 1
                    fail(f"{rel}: 别名 {alias} 在同一方法里同时指向 {sorted(tables)}（{snippet}）")
                    return
                table = next(iter(tables))

            if (table, column) in FREE_DOMAIN:
                return
            # CTE / 派生表的名字会被当成表名解析出来（`FROM tagged t` → 表 tagged），
            # 于是走到这里而不是「别名解析失败」分支；两处都要查同一张登记表。
            allowed = domain_of(table, column)
            if allowed is None:
                key = (rel, table, column)
                if key in NON_TABLE_SCOPE:
                    exempted += 1
                    hit_unresolved.add(key)
                    return
                fail(
                    f"{rel}: 表 {table} 的 {column} 既无 CHECK 约束也无后端枚举（{snippet}）；"
                    "请补 V 迁移的 ck_ 约束并登记映射，或在 NO_CHECK / FREE_DOMAIN / NON_TABLE_SCOPE 写明理由"
                )
                return
            if value not in allowed:
                fail(
                    f"{rel}: {table}.{column} = '{value}' 不在有效域内（{scope_note}，{snippet}）"
                    f"；合法取值 {sorted(allowed)}"
                )

        for m in EQ_LITERAL.finditer(text):
            verify(m.start(), m.group(1), m.group(2).lower(), m.group(3), f"{m.group(1)}.{m.group(2)} = '{m.group(3)}'")
        for m in IN_LITERAL.finditer(text):
            for value in SQL_VALUE.findall(m.group(3)):
                verify(
                    m.start(),
                    m.group(1),
                    m.group(2).lower(),
                    value,
                    f"{m.group(1)}.{m.group(2)} IN (… '{value}' …)",
                )
        for m in BARE_EQ.finditer(text):
            verify(m.start(), None, m.group(1).lower(), m.group(2), f"{m.group(1)} = '{m.group(2)}'")
        for m in BARE_IN.finditer(text):
            for value in SQL_VALUE.findall(m.group(2)):
                verify(m.start(), None, m.group(1).lower(), value, f"{m.group(1)} IN (… '{value}' …)")

    for key in SCOPELESS_EXEMPT:
        if key not in hit_exemptions:
            fail(f"豁免失效：{key[0]} 的 {key[1]}() 里已找不到 {key[2]} = '{key[3]}'，请删掉这条豁免")
    for key in NON_TABLE_SCOPE:
        if key not in hit_unresolved:
            fail(
                f"边界登记失效：{key[0]} 里已找不到作用域 {key[1]} 的 {key[2]} 引用，请删掉这条登记"
            )

    return total, unresolved, exempted


def split_top_level(body: str) -> list[str]:
    """按顶层逗号切段（括号里的逗号不切），用于从建表体里逐段取列名。"""
    parts: list[str] = []
    depth, start = 0, 0
    for i, ch in enumerate(body):
        if ch == "(":
            depth += 1
        elif ch == ")":
            depth -= 1
            if depth < 0:
                parts.append(body[start:i])
                return parts
        elif ch == "," and depth == 0:
            parts.append(body[start:i])
            start = i + 1
    parts.append(body[start:])
    return parts


def all_columns() -> set[tuple[str, str]]:
    """迁移里真实存在的全部 (表, 列)，不限关注列。

    `has_column` 只收 `CHECK_COLUMNS` / `ENUM_BY_COLUMN` 里登记过的列名，用它判
    「域绑定的列是否存在」会把域自己声明的新列判成不存在（ADR 0178 踩到的坑）。
    """
    cols: set[tuple[str, str]] = set()
    for path in migration_files():
        for stmt in statements(path.read_text(encoding="utf-8")):
            created = CREATE_TABLE.search(stmt)
            if created:
                table = created.group(1).lower()
                for seg in split_top_level(stmt[created.end() :]):
                    m = COLUMN_HEAD.match(seg)
                    if m:
                        cols.add((table, m.group(1).lower()))
            for m in ALTER_ANY_COLUMN.finditer(stmt):
                cols.add((m.group(1).lower(), m.group(2).lower()))
    return cols


def main() -> int:
    all_domains, has_column = parse_check_domains()

    # R8 词表与迁移双向对账（ADR 0180）：CHECK_COLUMNS 是关注范围，不是解析输入。
    # 漏收一列 = R1 静默跳过它；词表里点一个不存在的列 = 僵尸条目让人以为还有守卫。
    declared = {col for (_table, col) in all_domains}
    stray = sorted(declared - CHECK_COLUMNS)
    zombie = sorted(CHECK_COLUMNS - {col for (_table, col) in all_columns()})
    if stray or zombie:
        for col in stray:
            print(
                f"[FAIL] 迁移里有列 {col} 带 CHECK (… IN (…)) 值域，但不在 CHECK_COLUMNS 里："
                "R1 会静默跳过它（ADR 0180）"
            )
        for col in zombie:
            print(f"[FAIL] CHECK_COLUMNS 里的 {col} 在迁移里没有任何列定义，词表条目已失效，请删掉（ADR 0180）")
        print(f"\n共 {len(stray) + len(zombie)} 处缺口")
        return 1
    if len(declared) < MIN_CHECK_COLUMN_NAMES:
        print(f"[FAIL] 只解析出 {len(declared)} 个带 CHECK 的列名，少于 {MIN_CHECK_COLUMN_NAMES}，脚本读错了结构")
        return 2
    domains = {key: values for key, values in all_domains.items() if key[1] in CHECK_COLUMNS}
    enums = parse_enums()

    if len(domains) < MIN_DOMAINS:
        print(f"[FAIL] 只解析出 {len(domains)} 组 (表, 列) 值域，少于 {MIN_DOMAINS}，脚本读错了结构")
        return 2
    enum_domains = sum(1 for key in domains if key in ENUM_BY_COLUMN)
    if enum_domains < MIN_ENUM_DOMAINS:
        print(f"[FAIL] 有枚举的值域只有 {enum_domains} 组，少于 {MIN_ENUM_DOMAINS}，脚本读错了结构")
        return 2
    if len(enums) < MIN_ENUM_TYPES:
        print(f"[FAIL] 只解析出 {len(enums)} 个枚举，少于 {MIN_ENUM_TYPES}，脚本读错了结构")
        return 2

    # R1 定义侧：CHECK 域 ↔ 后端枚举双向相等；无枚举的进白名单
    matched = 0
    for key in sorted(domains):
        table, column = key
        enum_name = ENUM_BY_COLUMN.get(key)
        if enum_name is None:
            if key not in NO_ENUM:
                fail(
                    f"表 {table}.{column} 有 CHECK 值域，但没有枚举映射也不在 NO_ENUM 白名单里（ADR 0175）"
                )
            continue
        if enum_name not in enums:
            fail(f"表 {table}.{column} 映射到枚举 {enum_name}，但仓库里找不到该枚举")
            continue
        allowed, declared = domains[key], enums[enum_name]
        if allowed != declared:
            missing = sorted(declared - allowed)
            extra = sorted(allowed - declared)
            if missing:
                fail(f"表 {table}.{column} 的 CHECK 缺枚举里的取值 {missing}，写不进去（{enum_name}）")
            if extra:
                fail(f"表 {table}.{column} 的 CHECK 多了枚举里没有的取值 {extra}，能写进去但代码不认")
        else:
            matched += 1

    for key in sorted(NO_ENUM):
        if key not in domains:
            fail(f"NO_ENUM 白名单里的 {key[0]}.{key[1]} 在迁移里找不到 CHECK 约束，豁免已失效，请删掉这一行")
    for key in sorted(ENUM_BY_COLUMN):
        if key not in domains:
            fail(
                f"表 {key[0]}.{key[1]} 登记了枚举 {ENUM_BY_COLUMN[key]}，但迁移里没有对应的 CHECK (… IN (…)) 约束"
            )

    # R1b 缺约束侧：有枚举列却没有任何 CHECK 的表必须显式允许
    for key in sorted(has_column):
        if key in domains or key in NO_CHECK or key in FREE_DOMAIN:
            continue
        fail(
            f"表 {key[0]}.{key[1]} 有列定义但没有任何 CHECK 值域约束；"
            "请补 ck_ 约束，或在 NO_CHECK 写明为什么允许裸列"
        )
    exists = all_columns()
    for key in sorted(NO_CHECK):
        if key not in exists:
            fail(f"NO_CHECK 白名单里的 {key[0]}.{key[1]} 在迁移里找不到这一列，豁免已失效，请删掉这一行")

    for key in sorted(FREE_DOMAIN):
        if key not in exists:
            fail(f"FREE_DOMAIN 登记里的 {key[0]}.{key[1]} 在迁移里找不到这一列，登记已失效，请删掉这一行")
        if key in domains:
            fail(f"{key[0]}.{key[1]} 已有 CHECK 值域，不该再登记为自由取值列")

    total, unresolved, exempted = check_references(domains, enums)

    # R6 白名单必须写明取值域来源（ADR 0178）：自由文本只是「一句话」，不构成校验
    status_domains, _coverage, domain_errors = status_labels.load_domains()
    for e in domain_errors:
        fail(f"状态域加载失败：{e}")
    bound = status_labels.domain_columns()
    column_to_domain = {col: name for name, col in bound.items()}
    domain_bound = 0
    for book, name in ((NO_ENUM, "NO_ENUM"), (NO_CHECK, "NO_CHECK")):
        for key in sorted(book):
            note = book[key]
            table, column = key
            if not note.startswith(("domain:", "free:")):
                fail(
                    f"{name} 里 {table}.{column} 的理由没有写取值域来源：必须以 domain:<域名> 或 free:<理由> 开头"
                )
                continue
            kind, _, target = note.partition(":")
            if kind == "domain":
                domain_bound += 1
                if target not in status_domains:
                    fail(f"{name} 里 {table}.{column} 指向的状态域 {target} 不存在")
                    continue
                if bound.get(target) != (table, column):
                    where = bound.get(target)
                    got = f"{where[0]}.{where[1]}" if where else "没有绑定任何列"
                    fail(
                        f"{name} 里 {table}.{column} 指向状态域 {target}，但该域绑定的是 {got}；"
                        "域与列必须一一对应（ADR 0178）"
                    )
                    continue
                if key in domains and domains[key] != status_domains[target]:
                    missing = sorted(domains[key] - status_domains[target])
                    extra = sorted(status_domains[target] - domains[key])
                    fail(
                        f"{table}.{column} 的 CHECK 与状态域 {target} 不一致："
                        f"CHECK 多 {extra}、域多 {missing}"
                    )
                continue
            # free: 只有「这一列真的没有域承载」才成立，否则说明域存在却没接上
            owner = column_to_domain.get((table, column))
            if owner:
                fail(
                    f"{name} 里 {table}.{column} 写成 free，但状态域 {owner} 已经绑定了这一列："
                    f"应改成 domain:{owner}（ADR 0178）"
                )

    # 域的列绑定必须被列守卫看得见：域读了 CHECK，列守卫却说这列允许裸列，两边各说各话
    for name, (table, column) in sorted(bound.items()):
        if (table, column) in domains or (table, column) in exists:
            continue
        fail(
            f"状态域 {name} 绑定 {table}.{column}，但迁移里找不到这一列；"
            "绑定必须指向真实列（ADR 0178）"
        )
    visible = set(domains) | set(ENUM_BY_COLUMN) | set(NO_ENUM) | set(NO_CHECK) | set(FREE_DOMAIN)
    for name, key in sorted(bound.items()):
        if key not in visible:
            fail(
                f"状态域 {name} 绑定 {key[0]}.{key[1]}，但列守卫完全看不到这一列"
                f"（不在 VALUES / ENUM_BY_COLUMN / NO_ENUM / NO_CHECK / FREE_DOMAIN 任何一本里）："
                "域守着它，列守卫却不认它（ADR 0178）"
            )
    if domain_bound < MIN_DOMAIN_BOUND:
        fail(f"只有 {domain_bound} 处白名单指向状态域，低于守卫下限 {MIN_DOMAIN_BOUND}")

    # R7 列映射的枚举必须能对上状态域（ADR 0179）：R6 守的是「域 → 列」，这里守「列 → 域」。
    # 两份登记各自完整但名字可能对不上，缺了这一段，域读的枚举与列守的枚举就会各自漂移。
    enum_domain_names = {d["name"] for d in status_labels.DOMAINS if d["rule"] == "enum"}
    for name, target in sorted(DOMAIN_ALIAS.items()):
        if name == target:
            fail(f"DOMAIN_ALIAS 里 {name} 指向了自己，别名没有意义")
        if name in NO_DOMAIN:
            fail(f"{name} 同时出现在 DOMAIN_ALIAS 与 NO_DOMAIN 里：要么它有域（写别名），要么没有（写豁免）")
        if target not in enum_domain_names:
            fail(f"DOMAIN_ALIAS 把 {name} 指向 {target}，但域表里没有名为 {target} 的枚举域")
            continue
        values = enums.get(name)
        if values is None:
            fail(f"DOMAIN_ALIAS 里的 {name} 在仓库里找不到该枚举")
        elif values != status_domains.get(target):
            missing = sorted((status_domains.get(target) or set()) - values)
            extra = sorted(values - (status_domains.get(target) or set()))
            fail(
                f"DOMAIN_ALIAS 说 {name} 就是 {target}，但取值不同："
                f"{name} 多 {extra}、域多 {missing}（ADR 0179）"
            )
    used_enums = set(ENUM_BY_COLUMN.values())
    for name in sorted(NO_DOMAIN):
        note = NO_DOMAIN[name]
        if name not in used_enums:
            fail(f"NO_DOMAIN 豁免的枚举 {name} 没有被任何列映射引用，豁免已失效，请删掉这一行")
            continue
        if name in DOMAIN_ALIAS:
            continue  # 互斥已在上面的别名循环里报过
        if name in enum_domain_names:
            fail(f"NO_DOMAIN 里的 {name} 本身就是状态域的名字：有域的枚举不该豁免")
            continue
        if not note.startswith("free:"):
            fail(f"NO_DOMAIN 里 {name} 的理由必须以 free: 开头：豁免的是「不当状态域」，不是「不用管」")
            continue
        if len(note.partition(":")[2].strip()) < 10:
            fail(f"NO_DOMAIN 里 {name} 的豁免理由太短，写清为什么不必建域")
        values = enums.get(name)
        if values is None:
            fail(f"NO_DOMAIN 里的 {name} 在仓库里找不到该枚举")
            continue
        # 取值等于某个 enum 域，说明它就是该域的另一名字，应该写别名而不是豁免。
        # 只比 enum 域：explicit 域里有 PAYMENT/REFUND 这类同值不同义的登记（ADR 0177）。
        for domain_name in sorted(enum_domain_names):
            if status_domains.get(domain_name) == values:
                fail(
                    f"{name} 的取值与状态域 {domain_name} 完全相同，说明它就是该域的另一名字："
                    f"应写进 DOMAIN_ALIAS 指向 {domain_name}（ADR 0179）"
                )
    linked = 0
    alias_hits = 0
    for name in sorted(used_enums):
        if name in enum_domain_names:
            linked += 1
        elif name in DOMAIN_ALIAS:
            linked += 1
            alias_hits += 1
        elif name not in NO_DOMAIN:
            fail(
                f"列映射引用的枚举 {name} 既没有同名状态域、也没有 DOMAIN_ALIAS、也没进 NO_DOMAIN："
                "新增枚举列时必须二者选一（ADR 0179）"
            )
    if linked < MIN_DOMAIN_LINKED:
        fail(f"只有 {linked} 个列映射枚举落到状态域，低于守卫下限 {MIN_DOMAIN_LINKED}")

    if total < MIN_LITERALS:
        print(f"[FAIL] 只解析出 {total} 处枚举列字面量，少于 {MIN_LITERALS}，脚本读错了结构")
        return 2

    if problems:
        for p in problems:
            print(f"[FAIL] {p}")
        print(f"\n共 {len(problems)} 处缺口")
        return 1

    print(
        f"[OK] {len(domains)} 组 (表, 列) 有 CHECK 值域：{matched} 组与后端枚举相等"
        f"（{len(ENUM_BY_COLUMN)} 条映射），{len(NO_ENUM)} 组无枚举进白名单，"
        f"{len(NO_CHECK)} 列允许裸列、{len(FREE_DOMAIN)} 列自由取值，白名单全部命中；"
        f"其中 {domain_bound} 处白名单指向状态域、{len(bound)} 个状态域绑定到真实列且被列守卫看见；"
        f"{len(used_enums)} 个列映射枚举里 {linked} 个落到状态域（{alias_hits} 个经别名）、"
        f"{len(NO_DOMAIN)} 个显式豁免；"
        f"主代码 {total} 处枚举列字面量全部落在所属列的有效域内"
        f"（{exempted} 处拼接片段与 CTE/派生表别名按登记核对，未解析 {unresolved} 处）"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
