#!/usr/bin/env python3
"""校验审计动作名在「后端 / 前端 / 契约」三处说的是同一套名字。

背景（ADR 0162，收敛见 ADR 0171）：审计日志是这套系统里唯一「事后追责」的凭据，动作名在三处
各自独立地被提到：

  * 后端：`ConsoleAuditRecorder.record(auth, AuditAction.X, targetType, targetId, merchantId, detail)`
    的第 2 个参数，44 个调用点、42 个不同动作，取自 `app.console.AuditAction`（M123 前是裸字符串）。
  * 前端 `AuditLogView.vue`：`ACTION_OPTIONS` 同时当筛选下拉与表格中文标签。
  * 契约 `AuditLogRow.action` / `ReconTicketTimelineEntry.action`：`enum: AuditAction`。

任一处漂移都不报错，但后果都是静默的：

  * 后端有、前端没有 → 审计页显示原始串（`SUBSCRIPTION_CANCEL`），运营看不懂；
    更实质的是 `el-select` 是固定选项，**下拉里没有的动作根本筛不出来**。
  * 前端有、后端没有 → 死选项，选了永远返回空列表，用的人以为「这段时间没人做过」。
  * 契约不给枚举 → SDK 使用者只能照抄字符串，抄错也没人拦。

判定分六段：

  R1 后端 → 前端：后端每个动作都必须有中文标签。
  R2 前端 → 后端：前端标签表里不许有后端没有的动作（死选项）。
  R3 契约 ↔ 后端：`AuditLogRow.action` 的 enum 必须与后端动作集合相等。
  R4 形状：动作名必须 `^[A-Z][A-Z0-9_]*$`。
  R5 枚举无死动作（ADR 0171）：`AuditAction` 里每个常量都必须被至少一个调用点用到。
  R6 动作不跨资源（ADR 0171）：一个动作只对应一个 `targetType`，两条白名单写明理由且必须命中
     （`MANUAL_REVIEW_MARK` 按单据类型分叉、`MANUAL_REVIEW_REVOKE` 的资源运行期取自被撤销的记录）。

只读脚本，不修改任何文件。CI 在 console job 里运行。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

import yaml

ROOT = Path(__file__).resolve().parent.parent
SPEC = ROOT / "docs/openapi.yaml"
JAVA_ROOT = ROOT / "yichen-pay-app/src/main/java"
ENUM_FILE = JAVA_ROOT / "io/github/rock/yichen/pay/app/console/AuditAction.java"
RECORDER_FILE = JAVA_ROOT / "io/github/rock/yichen/pay/app/console/ConsoleAuditRecorder.java"
MIGRATIONS = ROOT / "yichen-pay-app/src/main/resources/db/migration"
CONSOLE_VIEW = ROOT / "yichen-pay-console/src/views/AuditLogView.vue"

# 解析退化的下限：动作名一少就说明正则没咬住，宁可红也不静默通过。
# 只对后端设下限：前端数量少是「真缺口」，交给 R1 逐个报出来才是准确的错误信息
# （下限设得比真实值高，会把「缺 35 个标签」误报成「解析没咬住」）。
MIN_ACTIONS = 30
MIN_OPTIONS = 1

ACTION_SHAPE = re.compile(r"^[A-Z][A-Z0-9_]*$")
RECORD_CALL = re.compile(r"auditRecorder\s*\.\s*record\s*\(")
# 第 2 个参数的两种合法写法（ADR 0171）：AuditAction.X 与 AuditAction.X.name()
ENUM_REF = re.compile(r"^AuditAction\s*\.\s*([A-Z][A-Z0-9_]*)")
# AuditAction 枚举里的常量行：缩进 + 全大写名 [+ 逗号]
ENUM_CONST = re.compile(r"^[ \t]{2,}([A-Z][A-Z0-9_]*)[ \t]*(?:,)?[ \t]*$", re.M)
# 动作与资源允许配不上一对一的例外；每条都要写明理由，命不中同样报错
RESOURCE_EXEMPTIONS = {
    "MANUAL_REVIEW_MARK": "同一动作按单据类型分叉资源（PAYMENT_ORDER / REFUND_ORDER）",
    "MANUAL_REVIEW_REVOKE": "资源运行期取自被撤销的记录（revoked.targetType() 加 _ORDER 后缀），静态不可知",
}
# 前端标签表的一条：{ value: 'X', label: '中文' }
OPTION_ITEM = re.compile(r"\{\s*value:\s*'([A-Z][A-Z0-9_]*)'\s*,\s*label:\s*'([^']*)'\s*\}")
# SQL 里以字面量引用动作名（ADR 0173）：`a.action = 'PAYMENT_RECOVER'`
SQL_ACTION_LITERAL = re.compile(r"action\s*=\s*'([A-Z][A-Z0-9_]*)'")


def split_top_level(args: str) -> list[str]:
    """按顶层逗号切参数：括号/方括号/花括号里的逗号不算。"""
    parts: list[str] = []
    depth = 0
    cur = ""
    for ch in args:
        if ch in "([{":
            depth += 1
        elif ch in ")]}":
            depth -= 1
        if ch == "," and depth == 0:
            parts.append(cur.strip())
            cur = ""
        else:
            cur += ch
    parts.append(cur.strip())
    return parts


def backend_actions() -> dict[str, set[str]]:
    """动作 → 出现的文件名集合。"""
    actions: dict[str, set[str]] = {}
    for java in sorted(JAVA_ROOT.rglob("*.java")):
        src = java.read_text()
        for m in RECORD_CALL.finditer(src):
            i = m.end()
            depth = 1
            start = i
            while i < len(src) and depth:
                if src[i] == "(":
                    depth += 1
                elif src[i] == ")":
                    depth -= 1
                i += 1
            args = split_top_level(src[start : i - 1])
            if len(args) < 2:
                continue
            raw = args[1]
            lit = re.fullmatch(r'"([^"]*)"', raw.strip())
            if lit:
                actions.setdefault(lit.group(1), set()).add(java.name)
                continue
            # ADR 0171 的写法：AuditAction.X 或 AuditAction.X.name()，取常量名
            ref = ENUM_REF.match(raw.strip())
            if ref:
                actions.setdefault(ref.group(1), set()).add(java.name)
                continue
            # 不是字面量也不是枚举引用（常量/变量）时无法静态判定，记成特殊标记让 R4 报出来
            actions.setdefault("<非字面量:%s>" % raw.strip(), set()).add(java.name)
    return actions


def action_resources() -> dict[str, set[str]]:
    """动作 → 第 3 个参数（targetType）集合；表达式记成 <动态>。"""
    pairs: dict[str, set[str]] = {}
    for java in sorted(JAVA_ROOT.rglob("*.java")):
        src = java.read_text()
        for m in RECORD_CALL.finditer(src):
            i = m.end()
            depth = 1
            start = i
            while i < len(src) and depth:
                if src[i] == "(":
                    depth += 1
                elif src[i] == ")":
                    depth -= 1
                i += 1
            args = split_top_level(src[start : i - 1])
            if len(args) < 3:
                continue
            raw = args[1].strip()
            lit = re.fullmatch(r'"([^"]*)"', raw)
            ref = ENUM_REF.match(raw)
            action = lit.group(1) if lit else (ref.group(1) if ref else "")
            if not action or not ACTION_SHAPE.match(action):
                continue
            target = args[2].strip()
            tl = re.fullmatch(r'"([^"]*)"', target)
            pairs.setdefault(action, set()).add(tl.group(1) if tl else "<动态>")
    return pairs


def enum_constants() -> set[str]:
    """AuditAction 枚举里声明的常量名。"""
    if not ENUM_FILE.exists():
        return set()
    text = ENUM_FILE.read_text()
    body = text.split("public enum AuditAction {", 1)
    if len(body) < 2:
        return set()
    # 去掉 javadoc 与行注释，避免注释里的全大写词被当成常量
    clean = re.sub(r"/\*.*?\*/", "", body[1], flags=re.S)
    clean = re.sub(r"//[^\n]*", "", clean)
    return set(ENUM_CONST.findall(clean))


CREATE_AUDIT_LOG = re.compile(r"CREATE TABLE audit_log\s*\((.*?)\n\);", re.S)
COLUMN_DEF = re.compile(r"^\s*(\w+)\s+VARCHAR\((\d+)\)", re.I | re.M)
ALTER_WIDEN = re.compile(
    r"ALTER TABLE audit_log\s+ALTER COLUMN\s+(\w+)\s+TYPE\s+VARCHAR\((\d+)\)", re.I
)


def audit_log_widths() -> dict[str, int]:
    """从 Flyway 迁移里解析 audit_log 的列宽（ADR 0172：列宽的唯一来源是建表语句）。"""
    widths: dict[str, int] = {}
    for sql in sorted(MIGRATIONS.glob("*.sql")):
        text = sql.read_text()
        create = CREATE_AUDIT_LOG.search(text)
        if create and not widths:
            for name, width in COLUMN_DEF.findall(create.group(1)):
                widths[name.lower()] = int(width)
        for name, width in ALTER_WIDEN.findall(text):
            widths[name.lower()] = int(width)
    return widths


RECORDER_CONST = re.compile(r"static final int ([A-Z_]+) = (\d+);")


def recorder_widths() -> dict[str, int]:
    """ConsoleAuditRecorder 里声明的列宽常量。"""
    if not RECORDER_FILE.exists():
        return {}
    return {name: int(value) for name, value in RECORDER_CONST.findall(RECORDER_FILE.read_text())}


# recorder 常量 → audit_log 列名（R8 校验两处相等）
RECORDER_COLUMN = {
    "ACTION_MAX": "action",
    "TARGET_TYPE_MAX": "target_type",
    "ACTOR_MAX": "actor",
    "TARGET_ID_MAX": "target_id",
    "MERCHANT_ID_MAX": "merchant_id",
    "DETAIL_MAX": "detail",
}


def frontend_options() -> dict[str, str]:
    """动作 → 中文标签。"""
    text = CONSOLE_VIEW.read_text()
    return {m.group(1): m.group(2) for m in OPTION_ITEM.finditer(text)}


def contract_enum() -> list[str]:
    spec = yaml.safe_load(SPEC.read_text())
    row = spec["components"]["schemas"]["AuditLogRow"]
    enum = row["properties"]["action"].get("enum")
    return list(enum) if enum else []


def contract_query_enum() -> tuple[list[str], str]:
    """`GET /api/console/audit-logs` 的 action query 参数：返回 (enum 值, x-enum-source)。

    ADR 0173：同一个动作枚举在契约里出现两次（响应字段 `AuditLogRow.action` 与这个查询参数），
    此前只有前者被 R3 守着，后者停在 M14 时代的 13 个值，另外 29 个动作在契约里「不允许筛选」。
    """
    spec = yaml.safe_load(SPEC.read_text())
    params = spec["paths"]["/api/console/audit-logs"]["get"]["parameters"]
    for param in params:
        if param.get("name") == "action" and param.get("in") == "query":
            schema = param.get("schema") or {}
            return list(schema.get("enum") or []), str(schema.get("x-enum-source") or "")
    return [], ""


def java_action_literals() -> list[tuple[Path, int, str]]:
    """主代码里 `action = 'X'` 形式的裸字面量（ADR 0173）：必须走枚举绑定。"""
    hits: list[tuple[Path, int, str]] = []
    for java in sorted(JAVA_ROOT.rglob("*.java")):
        src = java.read_text()
        for m in SQL_ACTION_LITERAL.finditer(src):
            hits.append((java, src[: m.start()].count("\n") + 1, m.group(1)))
    return hits


def migration_action_literals() -> list[tuple[Path, int, str]]:
    """迁移脚本里的 `action = 'X'` 字面量：已执行、改不了，但引用的名字必须仍被声明。"""
    hits: list[tuple[Path, int, str]] = []
    for sql in sorted(MIGRATIONS.glob("*.sql")):
        src = sql.read_text()
        for m in SQL_ACTION_LITERAL.finditer(src):
            hits.append((sql, src[: m.start()].count("\n") + 1, m.group(1)))
    return hits


def main() -> int:
    backend = backend_actions()
    options = frontend_options()
    enum = contract_enum()
    constants = enum_constants()
    resources = action_resources()

    if len(backend) < MIN_ACTIONS:
        raise SystemExit(f"[FAIL] 后端只解析出 {len(backend)} 个审计动作（下限 {MIN_ACTIONS}），正则可能没咬住")
    if len(options) < MIN_OPTIONS:
        raise SystemExit(f"[FAIL] 前端只解析出 {len(options)} 个动作标签（下限 {MIN_OPTIONS}），解析可能没咬住")
    if not constants:
        raise SystemExit(
            f"[FAIL] 没能从 {ENUM_FILE.relative_to(ROOT)} 解析出任何枚举常量（ADR 0171）："
            f"文件被改名或结构变了，R5 会静默失去意义"
        )
    if len(constants) < MIN_ACTIONS:
        raise SystemExit(
            f"[FAIL] AuditAction 只解析出 {len(constants)} 个常量（下限 {MIN_ACTIONS}），解析可能没咬住"
        )

    problems: list[str] = []

    # R4：形状（先判，非字面量也在这里暴露）
    for action, files in backend.items():
        if not ACTION_SHAPE.match(action):
            problems.append(
                f"R4 后端动作 {action!r} 不符合 ^[A-Z][A-Z0-9_]*$（{', '.join(sorted(files))}）："
                f"形状是命名一致性的下限，请改成大写常量写法"
            )

    literal_backend = {a for a in backend if ACTION_SHAPE.match(a)}

    # R1：后端 → 前端
    for action in sorted(literal_backend - set(options)):
        where = ", ".join(sorted(backend[action]))
        problems.append(
            f"R1 后端有动作 {action}（{where}）但前端 ACTION_OPTIONS 没有标签："
            f"审计页会显示原始串，且筛选下拉里没有它、这条动作筛不出来"
        )

    # R2：前端 → 后端
    for action, label in sorted(options.items()):
        if action not in literal_backend:
            problems.append(
                f"R2 前端标签 {action}（「{label}」）在后端没有任何登记点："
                f"死选项，选中后永远返回空列表而页面不报错"
            )

    # R3：契约 ↔ 后端
    if not enum:
        problems.append(
            "R3 契约 AuditLogRow.action 没有 enum（ADR 0162）：SDK 使用者只能照抄字符串，抄错没人拦"
        )
    else:
        missing = sorted(literal_backend - set(enum))
        extra = sorted(set(enum) - literal_backend)
        for a in missing:
            problems.append(f"R3 后端动作 {a} 没写进契约 AuditLogRow.action 的 enum")
        for a in extra:
            problems.append(f"R3 契约 enum 里的 {a} 在后端没有任何登记点")

    # R5：枚举里不许有死动作（声明了却没人用，多半是改调用点时漏改或动作被废弃）
    for name in sorted(constants - set(backend)):
        problems.append(
            f"R5 AuditAction.{name} 没有任何调用点用到（ADR 0171）："
            f"死动作会让契约 enum 与前端下拉都比真实动作多一项"
        )
    # R5 反向：调用点引用的常量必须在枚举里声明（编译期也会红，但脚本要能独立判断）
    for name in sorted(set(backend) - constants):
        where = ", ".join(sorted(backend[name]))
        problems.append(
            f"R5 调用点引用的 AuditAction.{name}（{where}）在枚举里没有声明（ADR 0171）："
            f"要么漏加常量，要么调用点写错了名字"
        )

    # R6：动作不跨资源（两条白名单除外，且白名单必须命中）
    # 边界：这条只守「同一动作在不同调用点写了不同 targetType」。单调用点动作把资源写成另一个
    # 合法类型，静态看不出来（没有「动作→应然资源」的映射，也刻意不建——两者不是一对一关系），
    # 那种错误靠审计后按资源过滤的集成测试守。
    for action, targets in sorted(resources.items()):
        if action in RESOURCE_EXEMPTIONS:
            continue
        named = {t for t in targets if not t.startswith("<")}
        if len(named) > 1:
            problems.append(
                f"R6 动作 {action} 对应了多个 targetType {sorted(named)}（ADR 0171）："
                f"target_type 是审计查询的主维度，写入方分叉会让按资源过滤时漏掉一部分记录"
            )
    for action, reason in RESOURCE_EXEMPTIONS.items():
        targets = resources.get(action, set())
        # 豁免成立的判据：确实分叉（多个具名资源）或确实不可静态判定（含表达式）
        named = {t for t in targets if not t.startswith("<")}
        if not (len(named) >= 2 or "<动态>" in targets):
            problems.append(
                f"R6 白名单 {action}（{reason}）已不成立：实际只对应 {sorted(targets) or '无调用点'}，"
                f"请从 RESOURCE_EXEMPTIONS 删掉"
            )

    # R7：取值长度必须放得进列宽（ADR 0172）。列宽来自建表迁移，超长会让数据库抛
    # value too long，而 recorder 的 catch 会把整条审计吞掉——审计静默丢失。
    widths = audit_log_widths()
    for column in ("action", "target_type"):
        if column not in widths:
            problems.append(
                f"R7 没能从 {MIGRATIONS.relative_to(ROOT)} 解析出 audit_log.{column} 的列宽（ADR 0172）："
                f"建表语句被改名或结构变了，列宽守卫会静默失效"
            )
    if "action" in widths:
        over = sorted(c for c in constants if len(c) > widths["action"])
        for name in over:
            problems.append(
                f"R7 AuditAction.{name} 长度 {len(name)} 超过 audit_log.action 列宽 {widths['action']}"
                f"（ADR 0172）：上线后这个动作的审计会全部落库失败"
            )
    if "target_type" in widths:
        for action, targets in sorted(resources.items()):
            for target in sorted(targets):
                if target.startswith("<"):
                    continue
                if len(target) > widths["target_type"]:
                    problems.append(
                        f"R7 动作 {action} 的资源类型 {target} 长度 {len(target)} 超过 "
                        f"audit_log.target_type 列宽 {widths['target_type']}（ADR 0172）"
                    )

    # R8：recorder 里的列宽常量必须与建表语句相等，否则根据代码读出来的列宽与真实表结构分叉
    declared = recorder_widths()
    for const, column in RECORDER_COLUMN.items():
        if const not in declared:
            problems.append(
                f"R8 ConsoleAuditRecorder 缺少列宽常量 {const}（ADR 0172）：写前收敛会退化成裸插入"
            )
            continue
        if column in widths and declared[const] != widths[column]:
            problems.append(
                f"R8 ConsoleAuditRecorder.{const} = {declared[const]} 与 audit_log.{column} 列宽 "
                f"{widths[column]} 不一致（ADR 0172）"
            )

    # R9：契约里同一枚举的第二处——查询参数。ADR 0173。
    query_enum, query_source = contract_query_enum()
    if not query_enum:
        problems.append(
            "R9 没能从契约 GET /api/console/audit-logs 的 action query 参数解析出 enum（ADR 0173）："
            "参数改名或 schema 结构变了，这条守卫会静默失效"
        )
    else:
        for a in sorted(literal_backend - set(query_enum)):
            problems.append(
                f"R9 后端动作 {a} 不在契约查询参数 action 的 enum 里（ADR 0173）："
                f"按契约校验的调用方永远筛不出这个动作，而页面不报错"
            )
        for a in sorted(set(query_enum) - literal_backend):
            problems.append(
                f"R9 契约查询参数 action 的 enum 里有 {a}，后端没有这个动作（ADR 0173）："
                f"选中它永远返回空列表"
            )
        if query_source != "enum:AuditAction":
            problems.append(
                f"R9 契约查询参数 action 的 x-enum-source 是 {query_source!r}，应为 'enum:AuditAction'"
                f"（ADR 0173）：没有溯源就无法自动发现两处 enum 已经分叉"
            )

    # R10：SQL 里的动作名。主代码一律绑参数，迁移脚本里的历史字面量必须仍被声明。ADR 0173。
    java_hits = java_action_literals()
    for path, line, name in java_hits:
        problems.append(
            f"R10 {path.relative_to(ROOT)}:{line} 用字面量 {name!r} 引用动作名（ADR 0173）："
            f"改成参数绑定 AuditAction.{name}.name()，否则枚举改名后这条统计会恒 0"
        )
    migrations = migration_action_literals()
    for path, line, name in migrations:
        if name not in constants:
            problems.append(
                f"R10 迁移 {path.name}:{line} 引用的动作 {name} 在 AuditAction 里没有声明（ADR 0173）："
                f"迁移已执行改不了，改名会让这条历史回填/统计在新库上静默失效"
            )

    if problems:
        print(f"[FAIL] 审计动作名三处对不上，共 {len(problems)} 处：")
        for p in problems:
            print(f"  - {p}")
        return 1

    print(
        f"[OK] 审计动作名三方一致：后端 {len(literal_backend)} 个动作全部有前端中文标签与契约 enum 值；"
        f"前端 {len(options)} 项无死选项；契约 enum {len(enum)} 值与后端相等；形状均符合 ^[A-Z][A-Z0-9_]*$；"
        f"AuditAction 枚举 {len(constants)} 个常量全部有调用点、调用点引用的常量全部已声明；"
        f"无跨资源写入的动作 {len(literal_backend) - len(RESOURCE_EXEMPTIONS)} 个"
        f"（{len(RESOURCE_EXEMPTIONS)} 条分叉/动态白名单命中）；"
        f"列宽 action={widths.get('action', '?')} / target_type={widths.get('target_type', '?')}，"
        f"{len(constants)} 个动作名与 {len(resources)} 个动作的资源类型都放得进，"
        f"recorder 的 {len(RECORDER_COLUMN)} 个列宽常量与建表语句一致；"
        f"引用侧：契约查询参数 enum {len(query_enum)} 值（{query_source}）与后端相等，"
        f"主代码 {len(java_hits)} 处字面量引用（应为 0），"
        f"迁移脚本 {len(migrations)} 处字面量全部命中枚举"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
