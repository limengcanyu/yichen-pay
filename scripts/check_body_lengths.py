#!/usr/bin/env python3
"""校验请求体文本的长度上限「显式拒绝」，且契约、后端常量表与建表列宽三方对齐。

背景（ADR 0192）：聚合里的 `requireText` 只判「非空」，长度上限的唯一执行者是数据库
`VARCHAR(n)`。`DataIntegrityViolationException` 没有处理器，超长请求体会一路冒到
`/error` 变成 500——调用方看到的是「服务端故障」，可真实原因是「订单号多了一个字符」，
重试永远不会成功。契约侧也一样：79 个请求体 `string` 属性里只有 5 个写了 `maxLength`，
调用方无从知道上限在哪。

判定分六段：

  R1 DDL → 登记表：脚本自带一份「列 → 宽度」登记表，每个宽度必须与 Flyway 建表语句里的
     `VARCHAR(n)` 字面相等。列宽改小却没改登记表，本地 400 会把合法的老数据挡在门外；
     改大却没改登记表，本地会拒掉数据库允许的值。
  R2 契约 → 登记表：登记表里每个「操作 + 属性」在契约请求体里必须有 `maxLength`，且字面
     等于登记值；同时 `maxLength` 不得超过列宽（契约比列宽松，等于又把 500 放回来了）。
  R3 登记表 → 代码：登记表里每一列都必须在 main 代码里被真正调用一次——有 `ColumnWidths`
     常量的走 `ColumnWidths.<常量>`；没有常量、由别的命名上限承担的（工单说明 200 字）走
     `OVERRIDES` 里指定的常量，且该常量必须存在、必须被引用、必须等于契约的 `maxLength`。
  R4 反向：`ColumnWidths.java` 里的每个常量都必须在登记表里有条目，反向未使用即失败——
     常量加了却没接任何入口，是「看起来防住了」的假象。
  R5 请求体 `limit`：带 `minimum` / `maximum` 的请求体上限必须显式拒绝，不许 `Math.min`
     静默钳制（存 0 当默认、存 5000 截成 1000，都是 200 却改掉了调用方的意图）。
  R6 自证计数（ADR 0165）：登记表条目、DDL 命中、契约命中属性、代码调用点、limit 条目
     五处计数都必须达标。任何一侧扫到 0 条，解析器不认识某种写法时就会静默跳过，只看
     「有没有报错」无法区分「全都对」与「一个都没看见」。

只读脚本，不修改任何文件。CI 在 test job 里紧跟 `check_error_responses` 之后运行。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

import yaml

ROOT = Path(__file__).resolve().parents[1]
SPEC = ROOT / "docs" / "openapi.yaml"
JAVA_ROOT = ROOT / "yichen-pay-app" / "src" / "main" / "java"
APP = JAVA_ROOT / "io" / "github" / "rock" / "yichen" / "pay" / "app"
MIGRATIONS = ROOT / "yichen-pay-app" / "src" / "main" / "resources" / "db" / "migration"
WIDTHS_JAVA = APP / "support" / "ColumnWidths.java"
RECON_IFACE = APP / "reconciliation" / "ReconciliationService.java"
RECON_IMPL = APP / "reconciliation" / "ReconciliationServiceImpl.java"
MIGRATION_IMPL = APP / "billing" / "PlanPriceMigrationServiceImpl.java"

# 列 → (列宽, [(操作, 请求体属性, 契约 maxLength)])
REGISTRY: list[tuple[str, int, list[tuple[str, str, int]]]] = [
    (
        "payment_order.merchant_order_no",
        64,
        [("POST /api/payments", "merchantOrderNo", 64)],
    ),
    (
        "payment_order.idempotency_key",
        128,
        [("POST /api/payments", "idempotencyKey", 128)],
    ),
    (
        "refund_order.idempotency_key",
        128,
        [("POST /api/payments/{orderNo}/refunds", "idempotencyKey", 128)],
    ),
    (
        "channel_statement.biz_no",
        128,
        [
            ("POST /api/reconciliation/statements", "bizNo", 128),
            ("POST /api/console/reconciliation/statements", "bizNo", 128),
        ],
    ),
    (
        "subscription.customer_id",
        64,
        [
            ("POST /api/subscriptions", "customerId", 64),
            ("POST /api/subscriptions/from-plan", "customerId", 64),
        ],
    ),
    (
        "subscription.plan_code",
        64,
        [
            ("POST /api/subscriptions", "planCode", 64),
            ("POST /api/subscriptions/from-plan", "planCode", 64),
        ],
    ),
    (
        "plan.code",
        64,
        [
            ("POST /api/plans", "code", 64),
            ("POST /api/console/plans", "code", 64),
        ],
    ),
    (
        "plan.name",
        128,
        [
            ("POST /api/plans", "name", 128),
            ("POST /api/console/plans", "name", 128),
        ],
    ),
    (
        "subscription_payment_method.token",
        255,
        [
            ("POST /api/subscriptions/{subscriptionId}/payment-methods", "token", 255),
            ("POST /api/console/billing/subscriptions/{subscriptionId}/payment-method", "token", 255),
        ],
    ),
    (
        "subscription_payment_method.brand",
        32,
        [
            ("POST /api/subscriptions/{subscriptionId}/payment-methods", "brand", 32),
            ("POST /api/console/billing/subscriptions/{subscriptionId}/payment-method", "brand", 32),
        ],
    ),
    ("merchant.code", 64, [("POST /api/console/merchants", "code", 64)]),
    ("merchant.name", 128, [("POST /api/console/merchants", "name", 128)]),
    ("merchant_api_key.name", 128, [("POST /api/console/merchants/{merchantId}/api-keys", "name", 128)]),
    (
        "merchant_webhook_config.endpoint",
        512,
        [("PUT /api/console/merchants/{merchantId}/webhook", "endpoint", 512)],
    ),
    (
        "merchant_webhook_config.secret",
        256,
        [("PUT /api/console/merchants/{merchantId}/webhook", "secret", 256)],
    ),
    ("app_user.username", 64, [("POST /api/console/users", "username", 64)]),
]

# 没有 `ColumnWidths` 常量、由业务命名上限承担的行：列 → (列宽, 契约 maxLength, 常量全名)
OVERRIDES: dict[str, tuple[int, int, str, Path, Path]] = {
    "recon_diff_ticket.remark": (
        512,
        200,
        "REMARK_MAX_LENGTH",
        RECON_IFACE,
        RECON_IMPL,
    ),
}

# 请求体里带数值区间的 `limit`：(操作, 属性名, 后端实现文件, 必须出现的显式拒绝调用)。
# 只查请求体这条路：GET query 的 list 上限由 ADR 0189 / check_query_ranges.py 负责，两者不重叠。
LIMIT_BODIES: list[tuple[str, str, Path, str]] = [
    (
        "POST /api/console/plans/{planId}/price-migrations",
        "limit",
        MIGRATION_IMPL,
        "requireLimit(command.limit())",
    ),
]

MIN_REGISTRY = 16
MIN_DDL = 16
MIN_CONTRACT = 18
MIN_CALL_SITES = 16
MIN_LIMIT = 1

MIGRATION_FILE = re.compile(r"^V(\d+)__")
CREATE_TABLE = re.compile(r"^CREATE TABLE\s+([a-z_][a-z0-9_]*)", re.M)
TABLE_COLUMN = re.compile(r"^\s+([a-z_][a-z0-9_]*)\s+[A-Z]*VARCHAR\((\d+)\)", re.M)
ADD_COLUMN = re.compile(
    r"ALTER TABLE\s+([a-z_][a-z0-9_]*)\s+ADD\s+COLUMN\s+([a-z_][a-z0-9_]*)\s+VARCHAR\((\d+)\)",
    re.I,
)
WIDEN_COLUMN = re.compile(
    r"ALTER TABLE\s+([a-z_][a-z0-9_]*)\s+ALTER\s+COLUMN\s+([a-z_][a-z0-9_]*)\s+TYPE\s+VARCHAR\((\d+)\)",
    re.I,
)
JAVA_CONST = re.compile(r"static final String ([A-Z][A-Z0-9_]*) = \"([^\"]+)\";")
JAVA_WIDTH = re.compile(r"Map\.entry\(([A-Z][A-Z0-9_]*)\s*,\s*(\d+)\)")
INT_CONST = re.compile(r"int ([A-Z][A-Z0-9_]*) = (\d+)")
CLAMP = re.compile(r"Math\.(?:min|max)\([^;]*\blimit")


def migration_files() -> list[Path]:
    files = [p for p in MIGRATIONS.glob("V*.sql") if MIGRATION_FILE.match(p.name)]
    return sorted(files, key=lambda p: int(MIGRATION_FILE.match(p.name).group(1)))


def ddl_widths() -> tuple[dict[str, int], dict[str, str]]:
    """返回 ({`表.列`: 宽度}, {`表.列`: 出处})，按版本顺序覆写，ALTER 覆盖 CREATE。"""
    widths: dict[str, int] = {}
    origin: dict[str, str] = {}
    for path in migration_files():
        sql = "\n".join(
            line.split("--", 1)[0] for line in path.read_text(encoding="utf-8").splitlines()
        )
        for match in CREATE_TABLE.finditer(sql):
            table = match.group(1)
            rest = sql[match.end() :]
            # 建表块到行首的 `);` 结束
            end = re.search(r"^\);", rest, re.M)
            body = rest[: end.start()] if end else rest
            for col in TABLE_COLUMN.finditer(body):
                key = f"{table}.{col.group(1)}"
                widths[key] = int(col.group(2))
                origin[key] = path.name
        for match in ADD_COLUMN.finditer(sql):
            key = f"{match.group(1)}.{match.group(2)}"
            widths[key] = int(match.group(3))
            origin[key] = path.name
        for match in WIDEN_COLUMN.finditer(sql):
            key = f"{match.group(1)}.{match.group(2)}"
            widths[key] = int(match.group(3))
            origin[key] = path.name
    return widths, origin


def resolve(node, schemas: dict, depth: int = 0):
    """跟随 `$ref` 与数组 `items`，返回真正带 `properties` 的节点。"""
    if depth > 8 or not isinstance(node, dict):
        return node
    if "$ref" in node:
        name = node["$ref"].rsplit("/", 1)[-1]
        return resolve(schemas.get(name, {}), schemas, depth + 1)
    if node.get("type") == "array":
        return resolve(node.get("items", {}), schemas, depth + 1)
    return node


def body_props(spec: dict, schemas: dict, where: str) -> dict[str, dict] | None:
    method, path = where.split(" ", 1)
    op = (spec.get("paths", {}).get(path) or {}).get(method.lower())
    if op is None:
        return None
    body = op.get("requestBody") or {}
    for node in (body.get("content") or {}).values():
        schema = resolve(node.get("schema", {}), schemas)
        if isinstance(schema.get("properties"), dict):
            return {k: resolve(v, schemas, 1) for k, v in schema["properties"].items()}
    return None


def main() -> int:
    problems: list[str] = []

    spec = yaml.safe_load(SPEC.read_text(encoding="utf-8"))
    schemas = (spec.get("components") or {}).get("schemas") or {}
    widths, origin = ddl_widths()

    # ---------- R1 DDL ↔ 登记表
    ddl_hits = 0
    for column, width, _ in REGISTRY:
        actual = widths.get(column)
        if actual is None:
            problems.append(f"R1 登记表列 `{column}` 在 Flyway 建表语句里找不到 VARCHAR 定义")
            continue
        ddl_hits += 1
        if actual != width:
            problems.append(
                f"R1 `{column}` 列宽不一致：建表 {actual}（{origin.get(column)}），登记表 {width}"
            )
    for column, (width, _, _, _, _) in OVERRIDES.items():
        actual = widths.get(column)
        if actual is None:
            problems.append(f"R1 登记表列 `{column}` 在 Flyway 建表语句里找不到 VARCHAR 定义")
            continue
        ddl_hits += 1
        if actual != width:
            problems.append(
                f"R1 `{column}` 列宽不一致：建表 {actual}（{origin.get(column)}），登记表 {width}"
            )

    # ---------- R2 契约 ↔ 登记表
    contract_hits = 0
    entries: list[tuple[str, str, int, int]] = []
    for column, width, targets in REGISTRY:
        entries.extend((where, prop, api_max, width) for where, prop, api_max in targets)
    for column, (width, api_max, _, _, _) in OVERRIDES.items():
        for where in (
            "POST /api/reconciliation/tickets/{ticketId}/resolve",
            "POST /api/console/reconciliation/tickets/resolve",
            "POST /api/console/reconciliation/tickets/{ticketId}/resolve",
        ):
            entries.append((where, "remark", api_max, width))

    for where, prop, api_max, width in entries:
        props = body_props(spec, schemas, where)
        if props is None:
            problems.append(f"R2 {where} 在契约里没有 JSON 请求体")
            continue
        node = props.get(prop)
        if node is None:
            problems.append(f"R2 {where} 请求体里没有 `{prop}`")
            continue
        declared = node.get("maxLength")
        if declared is None:
            problems.append(f"R2 {where}.{prop} 契约没声明 maxLength，调用方不知道上限")
            continue
        contract_hits += 1
        if declared != api_max:
            problems.append(
                f"R2 {where}.{prop} maxLength={declared}，登记表写的是 {api_max}"
            )
        if declared > width:
            problems.append(
                f"R2 {where}.{prop} maxLength={declared} 超过列宽 {width}，超出的部分仍会落 500"
            )

    # ---------- R3 登记表 → 代码
    width_java = WIDTHS_JAVA.read_text(encoding="utf-8")
    const_by_column = {
        column: name for name, column in JAVA_CONST.findall(width_java)
    }
    java_width = {name: int(value) for name, value in JAVA_WIDTH.findall(width_java)}
    sources = [
        (p, p.read_text(encoding="utf-8"))
        for p in JAVA_ROOT.rglob("*.java")
        if p.name != "ColumnWidths.java"
    ]
    call_sites = 0
    for column, width, _ in REGISTRY:
        name = const_by_column.get(column)
        if name is None:
            problems.append(f"R3 `ColumnWidths` 缺少 `{column}` 的常量，入口没有可引用的宽度")
            continue
        runtime = java_width.get(name)
        if runtime is None:
            problems.append(f"R3 `ColumnWidths.{name}` 没有宽度条目")
            continue
        if runtime != width:
            problems.append(
                f"R3 `{column}` 的运行时宽度 {runtime} 与登记表 {width} 不一致，本地会拒掉数据库允许的值"
            )
            continue
        token = f"ColumnWidths.{name}"
        hits = sum(src.count(token) for _, src in sources)
        if hits == 0:
            problems.append(f"R3 `{column}` 有常量却没有调用点，上限没被真正执行")
            continue
        call_sites += 1
    for column, (_, api_max, const, iface, impl) in OVERRIDES.items():
        iface_src = iface.read_text(encoding="utf-8")
        decl = [int(v) for n, v in INT_CONST.findall(iface_src) if n == const]
        if not decl:
            problems.append(f"R3 `{column}` 的命名上限 `{const}` 在 {iface.name} 里没有声明")
            continue
        if decl[0] != api_max:
            problems.append(f"R3 `{const}` = {decl[0]}，契约 maxLength 是 {api_max}")
            continue
        if const not in impl.read_text(encoding="utf-8"):
            problems.append(f"R3 `{const}` 在 {impl.name} 里没有被引用，上限没被执行")
            continue
        call_sites += 1

    # ---------- R4 反向：常量表里不许有未登记的列
    for name, column in JAVA_CONST.findall(width_java):
        if column not in widths:
            problems.append(f"R4 `ColumnWidths.{name}` = `{column}` 在建表语句里不存在")
        elif column not in [c for c, _, _ in REGISTRY] and column not in OVERRIDES:
            problems.append(f"R4 `ColumnWidths.{name}` = `{column}` 没有登记到本脚本的 REGISTRY")

    # ---------- R5 请求体 limit 显式拒绝、不许钳制
    limit_hits = 0
    for where, prop, impl, marker in LIMIT_BODIES:
        props = body_props(spec, schemas, where)
        if props is None or prop not in props:
            problems.append(f"R5 {where} 请求体里没有 `{prop}`")
            continue
        node = props[prop]
        if "minimum" not in node or "maximum" not in node:
            problems.append(f"R5 {where}.{prop} 契约没写全上下界")
            continue
        limit_hits += 1
        impl_src = impl.read_text(encoding="utf-8")
        if marker not in impl_src:
            problems.append(f"R5 {impl.name} 没有显式区间校验（缺 `{marker}`）")
        if CLAMP.search(impl_src):
            problems.append(f"R5 {impl.name} 仍在用 Math.min / Math.max 钳制 limit")

    # ---------- R6 自证计数
    if len(REGISTRY) < MIN_REGISTRY:
        problems.append(f"R6 登记表只有 {len(REGISTRY)} 行，少于 {MIN_REGISTRY}")
    if ddl_hits < MIN_DDL:
        problems.append(f"R6 DDL 只命中 {ddl_hits} 个登记列，少于 {MIN_DDL}")
    if contract_hits < MIN_CONTRACT:
        problems.append(f"R6 契约只命中 {contract_hits} 个属性，少于 {MIN_CONTRACT}")
    if call_sites < MIN_CALL_SITES:
        problems.append(f"R6 代码只命中 {call_sites} 个调用点，少于 {MIN_CALL_SITES}")
    if limit_hits < MIN_LIMIT:
        problems.append(f"R6 请求体 limit 条目只命中 {limit_hits} 个，少于 {MIN_LIMIT}")

    if problems:
        print(f"[FAIL] 请求体长度上限在契约 / 后端 / 建表三方对不上，共 {len(problems)} 处：")
        for problem in problems:
            print(f"  - {problem}")
        return 1

    print(
        f"[OK] {len(REGISTRY) + len(OVERRIDES)} 个请求体文本列三方对齐："
        f"DDL {ddl_hits} 列宽度与登记表逐字相等，契约 {contract_hits} 个属性都声明了 maxLength "
        f"且一律不超过列宽，代码侧 {call_sites} 列都有真实调用点；"
        f"请求体 {limit_hits} 个数值上限显式拒绝，无一处在用 Math.min 静默钳制"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
