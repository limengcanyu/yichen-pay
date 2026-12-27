#!/usr/bin/env python3
"""校验契约枚举能溯源到取值域（ADR 0168）。

契约里给字段写 `enum` 就是在承诺「只有这些值」。状态字段由 ADR 0156 的
`check_contract_enums.py` 守着（状态域全集 / 子集豁免 / required 覆盖），但 61 个带 `enum`
的字段里有 38 个不是状态字段——ADR 0156 明确写着「交给别的检查」，而那个检查此前并不存在。
本期实例：`LedgerIntegrityIssue` 后端七个常量（`DUPLICATE_ENTRY` 来自 ADR 0130 决策 5，
前端联合与标签表也都有），契约的 `issue` 停在六个值；`ChargeRecoverResult.outcome` 描述点名
`SettlementOutcome` 却没声明 `enum`。构建全绿，第三方按契约写 `switch` 落到 `default`。

四条：

1. 每个非状态 `enum` 字段必须有 `x-enum-source`（数组字段标在 `items` 上）；
2. `enum:<类型>`：后端该枚举（含嵌套、包私有）的常量集合必须与契约值集合相等；
3. `sql:<列名>`：后端 SQL 里该别名下的字符串字面量集合必须与契约值集合相等；
4. `domain:<域名>`：契约值集合必须等于 `check_status_labels` 里那个状态域（ADR 0177）；
5. `contract`：必须在 `REASONS` 里逐条写明「为什么没有 Java 类型承载」与「谁在守」，
   命不中报豁免失效。**`contract` 只能用给「取值不属于任何已知域」的字段**——若某条白名单的
   取值恰好等于某个域，说明它其实有单一来源、白名单只是借口，必须改成 `domain:`。

另有四个下限防空真（ADR 0165）：字段数、真溯源处数、白名单条数、后端正则解析出的枚举数。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

REPO = Path(__file__).resolve().parents[1]
CONTRACT = REPO / "docs/openapi.yaml"
MAIN_DIRS = ("yichen-pay-core/src/main", "yichen-pay-app/src/main")

# 域表只此一份：enum / check（建表 CHECK）/ explicit 三种规则，取值都已精确（ADR 0176 / 0177）
sys.path.insert(0, str(Path(__file__).resolve().parent))
from check_status_labels import load_domains as load_status_domains  # noqa: E402

# 状态字段归 ADR 0156，这里不设双头
STATE_FIELD = re.compile(r"(?i)status")

# `contract` 白名单：键是「结构.字段」，值是「为什么后端没有单一类型承载 + 谁在守」。
# 只能用给「取值不属于任何已知域」的字段：取值恰好等于某域时由 R5 报出来，必须改 domain:（ADR 0177）。
REASONS = {
    "SettlementMonthStatementDriftField.field": "月报漂移体检的字段名（eventCount / netMinor 等），是体检 SQL 的列别名集合，不是业务枚举",
    "PlanChangeQuote.effective": "生效时机三值来自订阅变更的计价分支（NEXT_PERIOD / NOW / NOW_REFUND），后端以 EFFECTIVE_ 前缀常量表达，名称与契约不同形",
}

# 防空真下限（ADR 0165）。M139 起属性有两种写法（block / flow，ADR 0187），
# 两种都必须被看见，所以下限把 4 处 flow 写法的 periodUnit 算进来：43 + 4 = 47。
MIN_FIELDS = 47
MIN_SOURCED = 15
# `contract` 白名单：M139 起从 3 条降到 2 条——原来的 `InvoiceDetail.kind` 是被旧解析器
# 污染出来的假口径（把紧随其后的 flow 写法 status 的 4 个值吞进了 kind），
# 真实取值域就是 InvoiceKind 两值，已改为 enum 溯源（ADR 0187）。
MIN_CONTRACT = 2
MIN_ENUMS = 15
# `domain:` 溯源下限：白名单里原来那 9 条其实都有单一来源（ADR 0177）
MIN_DOMAIN_SOURCED = 8
# 真子集下限：差异类型四处（工单两处、闸门、重跑前值）
MIN_SUBSET = 3

SCHEMA_KEY = re.compile(r"^    ([A-Za-z][A-Za-z0-9_]*):\s*$")
# 辖区边界（ADR 0186 的同一教训）：本脚本只管 components.schemas 之下的属性级 enum。
# `paths` 下 query 参数的内联 schema（`schema:` + `enum:`）也带 enum，但不归这里，
# 它们由 check_contract_enums 全文覆盖、由 check_contract_query_params 守参数。
TOP_KEY = re.compile(r"^([A-Za-z][A-Za-z0-9_\-]*):\s*$")
SECTION_KEY = re.compile(r"^  ([A-Za-z][A-Za-z0-9_\-]*):\s*$")
# 属性边界按「名字 + 冒号」切，形态再按冒号后的内容判（ADR 0187）：
# 冒号后为空是 block 写法，冒号后是 `{` 是 flow mapping 写法，两者都必须成为属性边界。
PROP_HEAD = re.compile(r"^        ([A-Za-z][A-Za-z0-9_]*):(.*)$")
ITEMS_FLOW = re.compile(r"^          items:\s*\{(.*)$")
SRC_LINE = re.compile(r"^\s+x-enum-source:\s*(\S+)\s*$")
# flow mapping 里的溯源：`x-enum-source` 是属性 schema 的扩展字段，写在 `{…}` 内部
# 是 flow 写法下**唯一合法**的位置——写在 properties 下会变成一个名为 x-enum-source 的属性，
# 由 OpenApiContractTest 校验告警拦住（ADR 0187 修订）。
SRC_IN_FLOW = re.compile(r"x-enum-source:\s*([A-Za-z][A-Za-z0-9_]*:[A-Za-z][A-Za-z0-9_]*)\s*(?:[,}]|$)")
SUBSET_LINE = re.compile(r"^\s+x-enum-subset:\s*(\S.*)$")
INLINE_ENUM = re.compile(r"enum:\s*\[(.*?)\]")
BLOCK_ENUM_OPEN = re.compile(r"enum:\s*$")
# 自证不漏（ADR 0165 / 0187）：任何缩进 ≥ 8 的 `enum:` 行都必须是属性级枚举声明，
# `x-enum-source` / `x-enum-subset` 里的 `enum:` 是溯源值不是声明，排除掉。
ENUM_DECL = re.compile(r"^ {8,}enum:")
EXEMPT_DECL = re.compile(r"^\s*x-enum-(?:source|subset):")
CONST_NAME = re.compile(r"^[ \t]{2,}([A-Z][A-Z0-9_]*)[ \t]*(?:[,;]|\()?[ \t]*$", re.M)
JAVA_ENUM = re.compile(r"^[ \t]*(?:public |private |protected )?enum (\w+)\s*\{(.*?)^[ \t]*\}", re.S | re.M)
JAVA_CONST = re.compile(r'static final String (\w+)\s*=\s*"([^"]+)"')
SQL_ALIAS = re.compile(r"AS\s+([a-z][a-z0-9_]*)\s*(?=[,)`\"]|\s*$)", re.M)
LITERAL = re.compile(r"'([A-Z][A-Z0-9_]{1,})'")


def parse_contract() -> tuple[list[dict], list[str]]:
    """切出契约里带 enum 的字段，跳过状态字段。

    返回 (字段列表, 形态问题)。形态问题是解析器**自己**发现的可疑行——跨行 flow mapping、
    认不出的 enum 声明、归属不到任何属性的 enum 行——调用方必须当失败处理（ADR 0187）。
    """
    lines = CONTRACT.read_text(encoding="utf-8").splitlines()
    fields: list[dict] = []
    shape_problems: list[str] = []
    schema = prop = None
    in_items = False
    state = None
    in_components = False
    in_schemas = False
    for lineno, line in enumerate(lines, 1):
        stripped = line.strip()
        m = TOP_KEY.match(line)
        if m:
            in_components = m.group(1) == "components"
            in_schemas = False
            schema, prop, in_items, state = None, None, False, None
            continue
        if in_components:
            m = SECTION_KEY.match(line)
            if m:
                in_schemas = m.group(1) == "schemas"
                schema, prop, in_items, state = None, None, False, None
                continue
        m = SCHEMA_KEY.match(line)
        if m and in_schemas:
            schema, prop, in_items, state = m.group(1), None, False, None
            continue
        # 属性边界：block 写法（冒号后为空）与 flow mapping 写法（冒号后是 `{`）。
        # 其他冒号后内容（`description: |`、`name: [a, b]`）不是属性边界，不改变当前属性。
        m = PROP_HEAD.match(line)
        if m and schema:
            rest = m.group(2).strip()
            if rest == "" or rest.startswith("{"):
                prop, in_items, state = m.group(1), False, None
                if rest.startswith("{") and not rest.endswith("}"):
                    shape_problems.append(
                        f"契约第 {lineno} 行的 flow mapping 跨行未闭合（`{prop}: {{…`）："
                        f"解析器只支持单行 flow 写法，跨行会让该属性的 enum 静默丢失（ADR 0187）")
                if rest.startswith("{"):
                    # flow 写法：整行即该属性的全部内容，行内 enum 与溯源都归它
                    inner = INLINE_ENUM.search(rest)
                    if inner:
                        target = _target(fields, schema, prop, False)
                        target["values"] |= {v.strip().strip("'\"") for v in inner.group(1).split(",") if v.strip()}
                    elif "enum:" in rest:
                        shape_problems.append(
                            f"契约第 {lineno} 行的 flow 属性 `{prop}` 里 enum 解析不出取值："
                            f"写法不在解析器覆盖范围内（ADR 0187）")
                    src_in_flow = SRC_IN_FLOW.search(rest)
                    if src_in_flow:
                        _target(fields, schema, prop, False)["source"] = src_in_flow.group(1)
                    continue
            continue
        m = ITEMS_FLOW.match(line)
        if m and schema and prop:
            in_items, state = True, None
            rest = m.group(1).strip()
            if not rest.endswith("}"):
                shape_problems.append(
                    f"契约第 {lineno} 行的 items flow mapping 跨行未闭合：解析器只支持单行写法（ADR 0187）")
            inner = INLINE_ENUM.search(rest)
            if inner:
                target = _target(fields, schema, prop, True)
                target["values"] |= {v.strip().strip("'\"") for v in inner.group(1).split(",") if v.strip()}
            elif "enum:" in rest:
                shape_problems.append(
                    f"契约第 {lineno} 行的 items flow 里 enum 解析不出取值：写法不在解析器覆盖范围内（ADR 0187）")
            continue
        is_decl = in_schemas and bool(ENUM_DECL.match(line)) and not EXEMPT_DECL.match(line)
        if is_decl and not (schema and prop):
            shape_problems.append(
                f"契约第 {lineno} 行的 enum 归属不到任何属性（所在结构不在 components.schemas 下，"
                f"或属性名形态未被识别）：枚举就此逃出溯源校验（ADR 0187）")
            continue
        if not (schema and prop):
            continue
        if re.match(r"^          items:\s*$", line):
            in_items = True
            continue
        if re.match(r"^          \S", line) and not re.match(r"^            ", line):
            in_items = False
        m = SRC_LINE.match(line)
        if m:
            _target(fields, schema, prop, in_items)["source"] = m.group(1)
            continue
        m = SUBSET_LINE.match(line)
        if m:
            _target(fields, schema, prop, in_items)["subset"] = m.group(1)
            continue
        m = INLINE_ENUM.search(line)
        if m:
            target = _target(fields, schema, prop, in_items)
            target["values"] |= {v.strip().strip("'\"") for v in m.group(1).split(",") if v.strip()}
            state = None
            continue
        if BLOCK_ENUM_OPEN.search(line):
            _target(fields, schema, prop, in_items)
            state = "enum"
            continue
        if is_decl:
            # `enum: DAY` 之类：是关键字的声明形态却解析不出取值，不能当没看见
            shape_problems.append(
                f"契约第 {lineno} 行的 enum 声明解析不出取值（既不是 `[...]` 也不是块列表）："
                f"写法不在解析器覆盖范围内（ADR 0187）")
            continue
        if state == "enum":
            if stripped.startswith("- "):
                _target(fields, schema, prop, in_items)["values"].add(stripped[2:].strip().strip("'\""))
            else:
                state = None
    out = [f for f in fields if f["values"] and not STATE_FIELD.search(f["field"])]
    for f in out:
        f["values"].discard("null")
    return [f for f in out if f["values"]], shape_problems


def _target(fields: list[dict], schema: str, prop: str, items: bool) -> dict:
    """取当前 (schema, 属性, 是否 items) 对应的累加槽，没有就建一个。"""
    for f in reversed(fields):
        if f["schema"] == schema and f["field"] == prop and f["items"] == items:
            return f
    target = {"schema": schema, "field": prop, "items": items,
              "values": set(), "source": None, "subset": None,
              "position": f"{schema}.{prop}"}
    fields.append(target)
    return target


def java_enums() -> dict[str, set[str]]:
    found: dict[str, set[str]] = {}
    for d in MAIN_DIRS:
        for path in (REPO / d).rglob("*.java"):
            text = path.read_text(encoding="utf-8")
            for m in JAVA_ENUM.finditer(text):
                name = m.group(1)
                body = m.group(2)
                # 最后一个常量后面没有分隔符直接换行，必须按「缩进 + 全大写标识符」收
                values = {v for v in CONST_NAME.findall(body)
                          if v not in {"RETURN", "CASE", "IF", "ELSE", "BREAK", "CONTINUE", "DEFAULT"}}
                if values:
                    found.setdefault(name, set()).update(values)
    return found


def java_consts() -> dict[str, set[str]]:
    found: dict[str, set[str]] = {}
    for d in MAIN_DIRS:
        for path in (REPO / d).rglob("*.java"):
            for m in JAVA_CONST.finditer(path.read_text(encoding="utf-8")):
                found.setdefault(m.group(1), set()).add(m.group(2))
    return found


def sql_literals(alias: str) -> set[str]:
    """后端 SQL 里 `AS alias` 前一个窗口内的字符串字面量集合。"""
    values: set[str] = set()
    for d in MAIN_DIRS:
        for path in (REPO / d).rglob("*.java"):
            text = path.read_text(encoding="utf-8")
            for m in SQL_ALIAS.finditer(text):
                if m.group(1) != alias:
                    continue
                window = text[max(0, m.start() - 260):m.start()]
                values |= set(LITERAL.findall(window))
    return values


def main() -> int:
    if not CONTRACT.exists():
        print(f"[FAIL] 契约不存在：{CONTRACT}")
        return 2
    fields, shape_problems = parse_contract()
    enums = java_enums()
    consts = java_consts()
    problems: list[str] = list(shape_problems)
    domains, _coverage, domain_errors = load_status_domains()
    if domain_errors:
        for e in domain_errors:
            print(f"[FAIL] {e}")
        return 2

    if len(fields) < MIN_FIELDS:
        problems.append(f"契约里只解析到 {len(fields)} 个非状态 enum 字段，低于守卫下限 {MIN_FIELDS}，解析器可能已失效")
    if len(enums) < MIN_ENUMS:
        problems.append(f"后端正则只解析到 {len(enums)} 个枚举，低于守卫下限 {MIN_ENUMS}，枚举解析可能已退化")
    if problems:
        for p in problems:
            print(f"[FAIL] {p}")
        return 2

    sourced = 0
    domain_sourced = 0
    contract_hits: set[str] = set()
    subset_hits: set[str] = set()
    declared_subset = {f["position"] for f in fields if f["subset"]}
    seen: set[str] = set()
    for f in fields:
        where = f["position"] + (".items" if f["items"] else "")
        if where in seen:
            continue
        seen.add(where)
        src = f["source"]
        if not src:
            problems.append(
                f"{where} 声明了 enum 却没写 x-enum-source：取值域没有溯源，"
                f"后端加值时契约会静默落后（ADR 0168）"
            )
            continue

        if src == "contract":
            reason = REASONS.get(f["position"])
            if not reason:
                problems.append(f"{where} 标了 contract 但 REASONS 里没有条目，必须写明理由与谁在守")
            else:
                # 白名单只能用给「取值不属于任何已知域」的字段：取值恰好等于某域，
                # 说明它其实有单一来源，白名单只是把校验换成了一句人话（ADR 0177）
                disguised = sorted(name for name, vals in domains.items() if vals == f["values"])
                if disguised:
                    problems.append(
                        f"{where} 标了 contract，但取值恰好等于状态域 {'、'.join(disguised)}："
                        f"它其实有单一来源，应写 x-enum-source: domain:{disguised[0]}（ADR 0177）")
                contract_hits.add(f["position"])
            continue

        kind, _, target = src.partition(":")
        if kind == "domain":
            backend = domains.get(target)
            if not backend:
                problems.append(f"{where} 的来源 domain:{target} 不在状态域表里")
                continue
            domain_sourced += 1
            if f["values"] != backend:
                missing = sorted(backend - f["values"])
                extra = sorted(f["values"] - backend)
                bits = []
                if missing:
                    bits.append(f"契约缺 {'、'.join(missing)}（后端会产出，使用方会当未知值）")
                if extra:
                    bits.append(f"契约多 {'、'.join(extra)}（取值域里没有这个值）")
                problems.append(f"{where} 与状态域 {target} 的取值集合不一致：" + "；".join(bits))
            continue
        if kind == "enum":
            backend = enums.get(target) or consts.get(target)
            if not backend:
                problems.append(f"{where} 的来源 enum:{target} 在后端找不到同名枚举或常量类")
                continue
            sourced += 1
            if f["values"] != backend:
                if f["values"] < backend:
                    if f["subset"]:
                        subset_hits.add(f["position"])
                    else:
                        missing = sorted(backend - f["values"])
                        problems.append(
                            f"{where} 只开放了 backend {target} 的一部分，缺 {'、'.join(missing)}："
                            f"若业务上确实不会出现，必须写 x-enum-subset 说明理由（ADR 0169）")
                else:
                    missing = sorted(backend - f["values"])
                    extra = sorted(f["values"] - backend)
                    bits = []
                    if missing:
                        bits.append(f"契约缺 {'、'.join(missing)}（后端会产出，使用方会当未知值）")
                    if extra:
                        bits.append(f"契约多 {'、'.join(extra)}（后端不会产出，使用方写了永假分支）")
                    problems.append(f"{where} 与后端 {target} 取值集合不一致：" + "；".join(bits))
        elif kind == "sql":
            backend = sql_literals(target)
            if not backend:
                problems.append(f"{where} 的来源 sql:{target} 在后端 SQL 里找不到这个别名下的字符串字面量")
                continue
            sourced += 1
            if f["values"] != backend:
                missing = sorted(backend - f["values"])
                extra = sorted(f["values"] - backend)
                bits = []
                if missing:
                    bits.append(f"契约缺 {'、'.join(missing)}")
                if extra:
                    bits.append(f"契约多 {'、'.join(extra)}")
                problems.append(f"{where} 与后端 SQL 列 {target} 的字面量集合不一致：" + "；".join(bits))
        else:
            problems.append(f"{where} 的 x-enum-source: {src} 不是 enum:/sql:/domain:/contract 四者之一")

    if sourced < MIN_SOURCED:
        problems.append(f"只有 {sourced} 处真的溯源到后端类型，低于守卫下限 {MIN_SOURCED}")
    if domain_sourced < MIN_DOMAIN_SOURCED:
        problems.append(f"只有 {domain_sourced} 处溯源到状态域，低于守卫下限 {MIN_DOMAIN_SOURCED}")
    if len(contract_hits) < MIN_CONTRACT:
        problems.append(f"只有 {len(contract_hits)} 处 contract 命中白名单，低于下限 {MIN_CONTRACT}")
    for key in REASONS:
        if key not in contract_hits:
            problems.append(f"REASONS 里 {key} 的条目没有命中任何契约字段，豁免失效")
    for key in sorted(declared_subset - subset_hits):
        problems.append(
            f"{key} 写了 x-enum-subset 却不是后端枚举的真子集（或字段已不存在），豁免失效")
    if len(subset_hits) < MIN_SUBSET:
        problems.append(f"只有 {len(subset_hits)} 处真子集命中，低于守卫下限 {MIN_SUBSET}")

    if problems:
        for p in problems:
            print(f"[FAIL] {p}")
        print(f"[FAIL] 共 {len(problems)} 处契约枚举与取值域不一致")
        return 1

    print(
        f"[OK] 契约非状态 enum 字段 {len(fields)} 个全部声明了取值域来源："
        f"{sourced} 处溯源到后端枚举或 SQL 字面量（其中 {len(subset_hits)} 处是写明理由的真子集），"
        f"{domain_sourced} 处溯源到状态域，"
        f"{len(contract_hits)} 处为契约自定义且逐条写明理由；"
        f"后端解析出 {len(enums)} 个枚举"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
