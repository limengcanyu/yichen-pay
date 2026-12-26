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
2. R1b 缺约束侧：有枚举列但没有任何 CHECK 的表必须进 NO_CHECK 白名单（理由要写「为什么允许裸列」），
   防止新表加列不写约束；
3. R2 引用侧：主代码里 `alias.col = 'X'` 与 `alias.col IN (...)` 的每个取值必须落在该 (表, 列)
   的域内。别名解析不出即报错，不静默跳过（ADR 0165）；无法静态解析的三类边界（CTE 名、派生表
   别名、自由取值列）必须逐条登记，登记条目必须命中。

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

# 关注列：凡在建表/改表里以 `CHECK (col IN (...))` 上锁的枚举列。新增带 IN 约束的列必须加进来，
# 否则 R1 看不到它，也就不会要求它与枚举对齐。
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

# 有 CHECK 值域但没有后端枚举的 (表, 列)。理由必须写清「为什么不建枚举」，不是「懒得建」。
NO_ENUM = {
    ("app_user", "role"): "PLATFORM_ADMIN/MERCHANT_USER 是 Spring Security 的角色字符串，"
    "鉴权按前缀判断，没有聚合会做迁移",
    ("manual_review", "conclusion"): "四个结论以 ManualReviewConclusions 常量类的字符串常量出现，"
    "不是枚举；常量类已被 check_status_labels 的 advisory 域引用",
    ("manual_review", "target_type"): "PAYMENT/REFUND 只用于区分人工结案对象，"
    "与 audit_log.target_type 同名但语义完全不同（这里是单据类型，那里是资源名）",
    ("settlement_month_statement_item", "direction"): "SETTLE/REVERSE 是月报行方向的投影，"
    "由 SettlementMonthlyQuery 的 union 直接产出，不落聚合、不建模迁移",
    ("settlement_statement", "batch_status"): "CONFIRMED/SETTLED/REVERSED 由结算批次状态抄写，"
    "MonthStatementStatus 只是前端标签域的 literals，后端没有对应枚举",
    ("settlement_month_statement_item", "batch_status"): "值域是结算批次状态的运行时子集"
    "（月报只取 settled_at / reversed_at 落在当月内的批次，因此只会是 SETTLED/REVERSED），"
    "与 settlement_statement.batch_status 的三值域不同，没有共享枚举可对齐",
    ("recon_batch", "status"): "COMPLETED/FAILED 只由 ReconciliationService 收尾时写入，无聚合与状态迁移",
    ("outbox_event", "status"): "PENDING/SENDING/SENT/DEAD 以字符串常量散在投递器与仓储里，四态无迁移表",
    ("merchant", "status"): "ACTIVE/SUSPENDED 在控制台控制器里以字面量出现，停用/恢复不建模迁移",
    ("merchant_api_key", "status"): "ACTIVE/REVOKED 与支付方式同形但语义独立（密钥生命周期），未建枚举",
}

# 有枚举列但没有任何 CHECK 约束的 (表, 列)。允许裸列的唯一情形是「值不是本地产生的」。
NO_CHECK: dict[tuple[str, str], str] = {
    ("channel_statement", "status"): "状态原样来自渠道账单（Stripe 的 charge/refund 口径），"
    "本地只落库与比对入账，不做迁移，也就不该用 CHECK 把渠道的新状态挡在门外",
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
MIN_ENUM_DOMAINS = 14
MIN_LITERALS = 150
MIN_ENUM_TYPES = 8

COLUMN_ALT = "|".join(sorted(CHECK_COLUMNS, key=len, reverse=True))

CREATE_TABLE = re.compile(r"CREATE\s+TABLE\s+(?:IF\s+NOT\s+EXISTS\s+)?([a-z_][a-z0-9_]*)\s*\(", re.I)
COLUMN_DEF = re.compile(rf"\b({COLUMN_ALT})\s+VARCHAR", re.I)
ALTER_ADD_COLUMN = re.compile(
    rf"ALTER\s+TABLE\s+([a-z_][a-z0-9_]*)\s+ADD\s+(?:COLUMN\s+)?({COLUMN_ALT})\s+VARCHAR", re.I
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
    """返回（每个 (表, 列) 的有效域，有该列定义但可能没约束的 (表, 列) 集合）。

    按版本顺序累积：CREATE 内联 CHECK 登记、ALTER ADD 覆盖、ALTER DROP 按约束名反查清空。
    DROP 必须按约束名反查列：`DROP CONSTRAINT ck_settlement_status` 只给约束名，
    不给列名，不知道它管的是哪一列就没法清空。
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
                        if col not in CHECK_COLUMNS:
                            continue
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
                    if col not in CHECK_COLUMNS:
                        continue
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


def main() -> int:
    domains, has_column = parse_check_domains()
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
    for key in sorted(NO_CHECK):
        if key not in has_column:
            fail(f"NO_CHECK 白名单里的 {key[0]}.{key[1]} 在迁移里找不到这一列，豁免已失效，请删掉这一行")

    for key in sorted(FREE_DOMAIN):
        if key not in has_column:
            fail(f"FREE_DOMAIN 登记里的 {key[0]}.{key[1]} 在迁移里找不到这一列，登记已失效，请删掉这一行")
        if key in domains:
            fail(f"{key[0]}.{key[1]} 已有 CHECK 值域，不该再登记为自由取值列")

    total, unresolved, exempted = check_references(domains, enums)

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
        f"主代码 {total} 处枚举列字面量全部落在所属列的有效域内"
        f"（{exempted} 处拼接片段与 CTE/派生表别名按登记核对，未解析 {unresolved} 处）"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
