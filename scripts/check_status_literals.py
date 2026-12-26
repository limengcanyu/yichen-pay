#!/usr/bin/env python3
"""校验状态列的值域：建表 CHECK、后端枚举、SQL 字面量三处一致（ADR 0174）。

为什么需要这个检查：状态取值在本仓有三份口径——建表的 `CHECK (status IN (...))`、
后端状态枚举、查询统计 SQL 里的 `'SUCCEEDED'` 之类字面量。只有第二份被守（ADR 0164 守文档、
0155 守前端标签、0156/0168 守契约）。另外两份各自演化，谁都不看谁：

- 最核心的 `payment_order` / `refund_order` 是 V1 元老表，状态列原本裸着没有 CHECK；
- SQL 里 40 处字面量，枚举常量改名后它们编译期不报、运行期恒 0 或恒空；
- `DROP CONSTRAINT` 后同名 `ADD` 的重建式演进（V26/V30/V31）让"最后一次 ADD 才是有效域"
  成为隐式约定，没人按版本顺序读对过。

检查分两条：

1. R1 定义侧：按 Flyway 版本顺序解析每张表 status 列的**有效域**，有后端枚举的表要求域与
   枚举常量集合双向相等；无枚举的表必须进 NO_ENUM 白名单并写明理由；
2. R2 引用侧：主代码里 `alias.status = 'X'` 与 `alias.status IN ('A','B')` 的每个取值，
   必须落在该表域内。别名按方法级作用域解析，解析不出即报错——不静默跳过（ADR 0165）。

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

# 表 → 状态枚举。逐条写理由：表名与枚举名并不同形（recon_diff_ticket 对 ReconTicketStatus），
# 自动按名字配对在 ADR 0120 的实践里证明不可靠，这里显式列出。新增带 status 列的表必须补一行，
# 否则 R1 会因为"有 status 列但既无枚举映射也不在白名单"报错。
ENUM_BY_TABLE = {
    # 支付单：PaymentStatus 八个态，V38 起有 ck_payment_status 上锁
    "payment_order": "PaymentStatus",
    # 退款单：RefundStatus 四个态，V38 起有 ck_refund_status 上锁
    "refund_order": "RefundStatus",
    # 订阅：五态（V26 从 V14 的四态扩入 PAUSED）
    "subscription": "SubscriptionStatus",
    # 账单：DRAFT/OPEN/PAID/VOID
    "invoice": "InvoiceStatus",
    # 订阅支付方式：ACTIVE/REVOKED
    "subscription_payment_method": "PaymentMethodStatus",
    # 套餐：ACTIVE/ARCHIVED
    "plan": "PlanStatus",
    # 套餐价目：ACTIVE/RETIRED
    "plan_price": "PlanPriceStatus",
    # 结算批次：五态（V30 加 SETTLED、V31 加 REVERSED）
    "settlement_batch": "SettlementStatus",
    # 对账差异工单：OPEN/RESOLVED
    "recon_diff_ticket": "ReconTicketStatus",
}

# 有 status 列但没有后端枚举的表。理由必须写清"为什么不建枚举"，不是"懒得建"：
# 建空枚举只增加维护面，而这些表的状态写入点很少。
NO_ENUM = {
    "recon_batch": "COMPLETED/FAILED 只由 ReconciliationService 收尾时写入，无聚合与状态迁移",
    "outbox_event": "PENDING/SENDING/SENT/DEAD 以字符串常量散在投递器与仓储里，四态无迁移表",
    "merchant": "ACTIVE/SUSPENDED 在控制台控制器里以字面量出现，停用/恢复不建模迁移",
    "merchant_api_key": "ACTIVE/REVOKED 与支付方式同形但语义独立（密钥生命周期），未建枚举",
    "channel_statement": "状态原样来自渠道账单（Stripe 的 charge/refund 口径），本地只落库与比对入账，不做迁移",
}

# 防空真下限：解析到的表太少、字面量太少、枚举太少，都说明脚本读错了结构而不是仓库变干净了
MIN_TABLES = 12
MIN_LITERALS = 80
MIN_ENUMS = 8

CREATE_TABLE = re.compile(r"CREATE\s+TABLE\s+(?:IF\s+NOT\s+EXISTS\s+)?([a-z_][a-z0-9_]*)\s*\(", re.I)
STATUS_COLUMN = re.compile(r"\bstatus\s+VARCHAR", re.I)
INLINE_CHECK = re.compile(
    r"CONSTRAINT\s+(\w+)\s+CHECK\s*\(\s*status\s+IN\s*\(([^)]*)\)\s*\)", re.I
)
ALTER_DROP = re.compile(
    r"ALTER\s+TABLE\s+([a-z_][a-z0-9_]*)\s+DROP\s+CONSTRAINT\s+(?:IF\s+EXISTS\s+)?(\w+)", re.I
)
ALTER_ADD = re.compile(
    r"ALTER\s+TABLE\s+([a-z_][a-z0-9_]*)\s+ADD\s+CONSTRAINT\s+(\w+)\s+"
    r"CHECK\s*\(\s*status\s+IN\s*\(([^)]*)\)\s*\)",
    re.I,
)
SQL_VALUE = re.compile(r"'([A-Z][A-Z0-9_]*)'")

ENUM_DEF = re.compile(r"public\s+enum\s+([A-Z]\w*)")
ENUM_CONST = re.compile(r"^\s{4}([A-Z][A-Z0-9_]*)\s*[,;]?\s*$", re.M)

METHOD_HEAD = re.compile(
    r"^    (?:public|private|protected|static)\b[^;{()]*?\b(\w+)\s*\([^;{]*\)\s*\{", re.M
)
# 表定义：别名可有可无。`UPDATE outbox_event\n SET status = 'PENDING'` 这种无别名写法是主流，
# 早期只认"表名 + 别名"，导致 outbox_event 根本没被登记，无别名 status 于是错配到别处的表。
TABLE_REF = re.compile(r"(?<![\w:])(?:FROM|JOIN|UPDATE|INTO)\s+([a-z_][a-z0-9_]*)\b", re.I)
ALIAS_TAIL = re.compile(r"\s+(?:AS\s+)?([a-z][a-z0-9_]*)\b(?!\s*\()", re.I)
# 别名不能是 SQL 关键字：`... >= :from AND ...` 里的 `:from` 曾被当成 FROM 关键字（前面不是词字符，
# 词边界成立），把后面的 `AND` 读成别名。`(?<![\w:])` 挡住参数名，这张表再挡一遍兜底。
SQL_KEYWORDS = {
    "and", "or", "where", "on", "set", "values", "select", "from", "join", "left",
    "right", "inner", "outer", "order", "group", "by", "limit", "offset", "union",
    "as", "using", "when", "then", "else", "end", "case", "not", "in", "is", "null",
}
EQ_LITERAL = re.compile(r"\b(\w+)\.status\s*=\s*'([A-Z][A-Z0-9_]*)'")
IN_LITERAL = re.compile(r"\b(\w+)\.status\s+IN\s*\(([^)]{0,200})\)", re.I)
# 无别名写法：`UPDATE refund_order SET status = 'PROCESSING'`、`COUNT(*) FILTER (WHERE status = 'OPEN')`
# 这类 51 处，所属表只能从同方法内的 FROM/UPDATE 推。前面是 `.` 的不算（那是 alias.status，走上一条路径）。
BARE_EQ = re.compile(r"(?<![.\w])status\s*=\s*'([A-Z][A-Z0-9_]*)'")
BARE_IN = re.compile(r"(?<![.\w])status\s+IN\s*\(([^)]{0,200})\)", re.I)

# 拼 SQL 片段的方法：别名由调用方作为 prefix 拼进来，静态解析不到。
# 键是（相对路径，方法名，字面量取值），必须逐条命中，命中不到算豁免失效。
SCOPELESS_EXEMPT: dict[tuple[str, str, str], str] = {
    (
        "yichen-pay-app/src/main/java/io/github/rock/yichen/pay/app/console/ConsoleQueryRepository.java",
        "appendStalled",
        "PAYING",
    ): "appendStalled 只拼 WHERE 片段，前缀由调用方传入；三处调用（177 行 po.、258 行空串接 payment_order、"
    "2933 行 po.）都作用在 payment_order 的悬置单上，表名在调用方的 SQL 里",
}
hit_exemptions: set[tuple[str, str, str]] = set()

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


def parse_status_columns() -> tuple[set[str], dict[str, set[str]]]:
    """返回（有 status 列的表集合，表 → 有效域）。按版本顺序累积：DROP 清空、ADD 覆盖。"""
    has_column: set[str] = set()
    live: dict[tuple[str, str], set[str]] = {}

    for path in migration_files():
        for stmt in statements(path.read_text(encoding="utf-8")):
            created = CREATE_TABLE.search(stmt)
            if created:
                table = created.group(1)
                body = stmt[created.end() :]
                if STATUS_COLUMN.search(body):
                    has_column.add(table)
                for name, values in INLINE_CHECK.findall(body):
                    live[(table, name)] = set(SQL_VALUE.findall(values))
                continue
            dropped = ALTER_DROP.search(stmt)
            if dropped:
                live.pop((dropped.group(1), dropped.group(2)), None)
                continue
            added = ALTER_ADD.search(stmt)
            if added:
                live[(added.group(1), added.group(2))] = set(SQL_VALUE.findall(added.group(3)))

    domains: dict[str, set[str]] = {}
    for (table, name), values in live.items():
        if table in domains and domains[table] != values:
            fail(
                f"表 {table} 同时存在两个取值不同的 status CHECK 约束（{name}），"
                "有效域不唯一；请先 DROP 旧约束再 ADD"
            )
        domains[table] = values
    return has_column, domains


def parse_enums() -> dict[str, set[str]]:
    enums: dict[str, set[str]] = {}
    for root in (CORE_MAIN, APP_MAIN):
        for path in root.rglob("*Status.java"):
            text = path.read_text(encoding="utf-8")
            m = ENUM_DEF.search(text)
            if not m:
                continue
            body = text[m.end() :]
            start = body.find("{")
            if start < 0:
                continue
            depth = 0
            end = start
            for i in range(start, len(body)):
                if body[i] == "{":
                    depth += 1
                elif body[i] == "}":
                    depth -= 1
                    if depth == 0:
                        end = i
                        break
            enums[m.group(1)] = set(ENUM_CONST.findall(body[start + 1 : end]))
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
    """无别名时按位置取最近的一次表定义。多表查询里"无别名的 status"本身就是 ambiguous SQL，
    实际写不出来，所以"最近"在这里不会撞歧义。"""
    best: tuple[int, str] | None = None
    for table, _, pos in table_refs(scope):
        dist = abs(offset - pos)
        if best is None or dist < best[0]:
            best = (dist, table)
    return best[1] if best else None


def string_spans(text: str) -> list[tuple[int, int]]:
    """所有 Java 双引号字符串（含 `\"\"\"` 文本块）的区间。

    SQL 只可能写在 Java 字符串里，所以"所在字符串"就是这条 SQL 的真实作用域：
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


def check_references(domains: dict[str, set[str]], enums: dict[str, set[str]]) -> tuple[int, int, int]:
    """R2：逐处校验 SQL 字面量。返回（字面量取值总处数，解析不出的处数，命中豁免的处数）。"""
    total = 0
    unresolved = 0
    exempted = 0

    for path in sorted(APP_MAIN.rglob("*.java")):
        text = path.read_text(encoding="utf-8")
        if "status" not in text:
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

        def domain_of(table: str) -> set[str] | None:
            if table in domains:
                return domains[table]
            enum_name = ENUM_BY_TABLE.get(table)
            if enum_name and enum_name in enums:
                return enums[enum_name]
            return None

        def verify(pos: int, alias: str | None, value: str, snippet: str) -> None:
            nonlocal total, unresolved, exempted
            total += 1
            if alias is None:
                # 作用域优先取所在字符串字面量：一个 jdbc.sql 对应一个 SQL，比"方法内最近表"准。
                # 方法里有好几条 SQL 时，方法级会把上一条的表错配给这一条。
                method = method_at(pos)
                literal = literal_at(pos)
                scope, origin = (literal[2], literal[0]) if literal else (
                    (method[3], method[0]) if method else (text, 0)
                )
                table = nearest_table(scope, pos - origin)
                if table is None and literal is not None and method is not None:
                    table = nearest_table(method[3], pos - method[0])
                # 刻意不再往"全文件最近表"退：跨方法猜表会把 manual_review 之类错配给 payment_order，
                # 与其猜错，不如报出来要求加别名或进豁免清单。
                if table is None:
                    key = (rel, method[2] if method else "", value)
                    if key in SCOPELESS_EXEMPT:
                        exempted += 1
                        hit_exemptions.add(key)
                        return
                    unresolved += 1
                    fail(
                        f"{rel}: 无别名的 status = '{value}' 在方法内找不到所属表（{snippet}）；"
                        "请写成 alias.status 并把表定义放进同一方法，或在 SCOPELESS_EXEMPT 写明理由"
                    )
                    return
                scope_note = "无别名·字面量内最近表" if literal else "无别名·方法内最近表"
            else:
                tables = {}
                scope = method_at(pos)
                if scope:
                    tables = alias_tables(scope[3]).get(alias.lower(), set())
                if not tables:
                    # 退回整文件：仅当该别名在全文件里唯一指向一张表时接受
                    tables = whole.get(alias.lower(), set())
                    if len(tables) != 1:
                        unresolved += 1
                        fail(f"{rel}: 别名 {alias} 无法解析到表（{snippet}），请把表定义放进同一方法")
                        return
                    scope_note = "文件级唯一"
                else:
                    scope_note = "方法级"
                if len(tables) > 1:
                    unresolved += 1
                    fail(f"{rel}: 别名 {alias} 在同一方法里同时指向 {sorted(tables)}（{snippet}）")
                    return
                table = next(iter(tables))

            allowed = domain_of(table)
            if allowed is None:
                fail(
                    f"{rel}: 表 {table} 的 status 既无 CHECK 约束也无后端枚举（{snippet}）；"
                    "请补 V 迁移的 ck_ 约束并在 ENUM_BY_TABLE 登记"
                )
                return
            if value not in allowed:
                fail(
                    f"{rel}: {table}.status = '{value}' 不在有效域内（{scope_note}，{snippet}）"
                    f"；合法取值 {sorted(allowed)}"
                )

        for m in EQ_LITERAL.finditer(text):
            verify(m.start(), m.group(1), m.group(2), f"{m.group(1)}.status = '{m.group(2)}'")
        for m in IN_LITERAL.finditer(text):
            for value in SQL_VALUE.findall(m.group(2)):
                verify(m.start(), m.group(1), value, f"{m.group(1)}.status IN (… '{value}' …)")
        for m in BARE_EQ.finditer(text):
            verify(m.start(), None, m.group(1), f"status = '{m.group(1)}'")
        for m in BARE_IN.finditer(text):
            for value in SQL_VALUE.findall(m.group(1)):
                verify(m.start(), None, value, f"status IN (… '{value}' …)")

    for key in SCOPELESS_EXEMPT:
        if key not in hit_exemptions:
            fail(f"豁免失效：{key[0]} 的 {key[1]}() 里已找不到 status = '{key[2]}'，请删掉这条豁免")

    return total, unresolved, exempted


def main() -> int:
    has_column, domains = parse_status_columns()
    enums = parse_enums()

    if len(has_column) < MIN_TABLES:
        print(f"[FAIL] 只解析出 {len(has_column)} 张有 status 列的表，少于 {MIN_TABLES}，脚本读错了结构")
        return 2
    if len(enums) < MIN_ENUMS:
        print(f"[FAIL] 只解析出 {len(enums)} 个状态枚举，少于 {MIN_ENUMS}，脚本读错了结构")
        return 2

    # R1 定义侧：CHECK 域 ↔ 后端枚举双向相等；无枚举的表必须在白名单
    matched = 0
    for table in sorted(has_column):
        enum_name = ENUM_BY_TABLE.get(table)
        if enum_name is None:
            if table not in NO_ENUM:
                fail(f"表 {table} 有 status 列，但没有枚举映射也不在 NO_ENUM 白名单里（ADR 0174）")
            continue
        if enum_name not in enums:
            fail(f"表 {table} 映射到枚举 {enum_name}，但仓库里找不到该枚举")
            continue
        if table not in domains:
            fail(f"表 {table} 有后端枚举 {enum_name}，但没有 CHECK (status IN (...)) 约束")
            continue
        allowed, declared = domains[table], enums[enum_name]
        if allowed != declared:
            missing = sorted(declared - allowed)
            extra = sorted(allowed - declared)
            if missing:
                fail(f"表 {table} 的 CHECK 缺枚举里的取值 {missing}，写不进去（{enum_name}）")
            if extra:
                fail(f"表 {table} 的 CHECK 多了枚举里没有的取值 {extra}，能写进去但代码不认")
        else:
            matched += 1

    for table in sorted(NO_ENUM):
        if table not in has_column:
            fail(f"NO_ENUM 白名单里的表 {table} 在迁移里找不到，豁免已失效，请删掉这一行")

    for table in sorted(domains):
        if table not in has_column:
            fail(f"表 {table} 解析出 status CHECK 约束，但建表语句里没有 status 列")

    total, unresolved, exempted = check_references(domains, enums)

    if total < MIN_LITERALS:
        print(f"[FAIL] 只解析出 {total} 处 status 字面量，少于 {MIN_LITERALS}，脚本读错了结构")
        return 2

    if problems:
        for p in problems:
            print(f"[FAIL] {p}")
        print(f"\n共 {len(problems)} 处缺口")
        return 1

    print(
        f"[OK] {len(has_column)} 张表有 status 列：{matched} 张的 CHECK 域与后端枚举相等"
        f"（{len(ENUM_BY_TABLE)} 条映射），{len(NO_ENUM)} 张无枚举进白名单且全部命中；"
        f"主代码 {total} 处 status 字面量全部落在所属表的有效域内"
        f"（{exempted} 处拼接片段按豁免清单核对，未解析 {unresolved} 处）"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
