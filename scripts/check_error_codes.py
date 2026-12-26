#!/usr/bin/env python3
"""校验 docs/api.md 的「错误码」表与后端真实错误出口双向一致（ADR 0166）。

文档对客户端的承诺有两层：一是哪些 HTTP 码会出现，二是这些码的响应体长什么样。
两层都可能静默失效：

- 后端新加一类拒绝（比如商户停用返回 403），文档表没有这一行，客户端把它当未知错误；
- 文档表写了某个码，后端已经没有任何出口会返回它，读者按图索骥找不到代码；
- 更要命的是「示例」：示例 message 是客户端拿来匹配 / 展示的字符串，如果代码里
  根本不存在这个字符串，文档就在教客户端等一个永远不会来的文案。

R1 文档表的每个码，后端必须有出口（ApiExceptionHandler 的映射或过滤器 / 控制台安全链）。
R2 后端每个出口码，文档表必须有行。
R3 文档表的每个示例 message，必须是后端真实可回传的字符串（写死的文案，或某个
   「handler 会原样回传 ex.getMessage()」的异常在代码里真的那么构造）。
R4 每个码至少给一个示例、全表至少 MIN_CODES 行 / MIN_EXAMPLES 个示例 / 池子至少
   MIN_POOL 条，防解析器退化到「一条都没扫到 → 空真 → 漂亮 OK」（ADR 0165）。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
API_DOC = ROOT / "docs" / "api.md"
APP_MAIN = ROOT / "yichen-pay-app/src/main/java"
HANDLER = APP_MAIN / "io/github/rock/yichen/pay/app/api/ApiExceptionHandler.java"
SECURITY_DIR = APP_MAIN / "io/github/rock/yichen/pay/app/security"
CONSOLE_SECURITY = APP_MAIN / "io/github/rock/yichen/pay/app/console/ConsoleSecurityConfig.java"

HTTP = {
    "BAD_REQUEST": 400,
    "UNAUTHORIZED": 401,
    "FORBIDDEN": 403,
    "NOT_FOUND": 404,
    "CONFLICT": 409,
    "PAYLOAD_TOO_LARGE": 413,
    "REQUEST_ENTITY_TOO_LARGE": 413,
    "UNPROCESSABLE_ENTITY": 422,
    "TOO_MANY_REQUESTS": 429,
    "INTERNAL_SERVER_ERROR": 500,
    "BAD_GATEWAY": 502,
    "SERVICE_UNAVAILABLE": 503,
}

MIN_CODES = 7
MIN_EXAMPLES = 8
MIN_POOL = 8

TABLE_ROW = re.compile(r"^\|\s*`(\d{3})`\s*\|([^|]*)\|(.*)\|\s*$")
JSON_MSG = re.compile(r'\{"message":"([^"]*)"\}')
JAVA_JSON_MSG = re.compile(r'\{\\"message\\":\\"([^"\\]+)\\"\}')
JAVA_CONST = re.compile(r'(\w+)\s*=\s*"\{\\"message\\":\\"([^"\\]+)\\"\}"')
THROW_LITERAL = re.compile(r'new\s+(\w+Exception)\(\s*"([^"]+)"')
WRITE_JSON = re.compile(r"writeJson\([^,]+,\s*([^,]+),\s*(.+?)\)\s*;")
SET_STATUS = re.compile(r"setStatus\(\s*([^)]+)\)")


def doc_rows(text: str):
    """解析文档里的错误码表，返回 [(code, 含义, [示例 message...])]。"""
    if "## 错误码" not in text:
        sys.exit("[FAIL] docs/api.md 里找不到「## 错误码」一节，先确认标题是否被改名")
    section = text.split("## 错误码", 1)[1]
    section = re.split(r"\n## ", section, maxsplit=1)[0]
    rows = []
    for line in section.splitlines():
        m = TABLE_ROW.match(line.strip())
        if not m:
            continue
        rows.append((int(m.group(1)), m.group(2).strip(), JSON_MSG.findall(m.group(3))))
    return rows


def status_of(name: str):
    return HTTP.get(name)


def handler_rules(text: str):
    """按 @ExceptionHandler 分段，取 (异常类型集, 状态码集, 是否原样回传 message, 写死文案)。"""
    rules = []
    for part in text.split("@ExceptionHandler(")[1:]:
        close = part.find(")")
        if close < 0:
            continue
        head, body = part[:close], part[close:]
        types = set(re.findall(r"(\w+)\.class", head))
        codes = set()
        for name in re.findall(r"HttpStatus\.([A-Z_]+)", body):
            code = status_of(name)
            if code:
                codes.add(code)
        if "ResponseEntity.badRequest()" in body:
            codes.add(400)
        passthru = 'Map.of("message", ex.getMessage())' in body
        literals = re.findall(r'Map\.of\("message",\s*"([^"]+)"\)', body)
        rules.append({"types": types, "codes": codes, "passthru": passthru, "literals": literals})
    return rules


def security_rules(files):
    """过滤器与控制台安全链的错误出口：状态码集 + 真实写出的 message。"""
    codes, messages = set(), set()
    for path in files:
        text = path.read_text(encoding="utf-8")
        consts = dict(JAVA_CONST.findall(text))
        messages |= set(consts.values())
        for raw in WRITE_JSON.findall(text):
            status_arg, body_arg = raw[0].strip(), raw[1].strip()
            codes |= status_codes(status_arg)
            literal = re.match(r'"\{\\"message\\":\\"([^"\\]+)\\"\}"', body_arg)
            if literal:
                messages.add(literal.group(1))
        for arg in SET_STATUS.findall(text):
            codes |= status_codes(arg.strip())
        for literal in JAVA_JSON_MSG.findall(text):
            messages.add(literal)
    return codes, messages


def status_codes(arg: str) -> set:
    found = set()
    for name in re.findall(r"SC_([A-Z_]+)", arg):
        code = status_of(name)
        if code:
            found.add(code)
    if not found and arg.isdigit():
        found.add(int(arg))
    return found


def passthru_messages(rules, java_files):
    """handler 会原样回传 message 的异常类型，在代码里真的构造过的字符串。"""
    passthru_types = set()
    for rule in rules:
        if rule["passthru"]:
            passthru_types |= rule["types"]
    pool = set()
    for path in java_files:
        text = path.read_text(encoding="utf-8")
        for exc_type, literal in THROW_LITERAL.findall(text):
            if exc_type in passthru_types:
                pool.add(literal)
    # 异常也可以在自己的构造器里写 super("...")，调用点不带字面量（如登录失败次数超限）。
    for path in java_files:
        text = path.read_text(encoding="utf-8")
        declared = re.search(r"class\s+(\w+Exception)\b", text)
        if declared and declared.group(1) in passthru_types:
            pool |= set(re.findall(r'super\(\s*"(\w[^"]*)"', text))
    return pool, passthru_types


def example_key(message: str) -> str:
    """示例里冒号后面、省略号都是示意变量，只比前缀。"""
    return re.split(r":\s*|\.\.\.|…", message, maxsplit=1)[0].strip()


def main() -> int:
    doc = API_DOC.read_text(encoding="utf-8")
    rows = doc_rows(doc)

    handler_text = HANDLER.read_text(encoding="utf-8")
    rules = handler_rules(handler_text)

    backend_codes = set()
    fixed_messages = set()
    for rule in rules:
        backend_codes |= rule["codes"]
        fixed_messages |= set(rule["literals"])

    security_files = sorted(SECURITY_DIR.glob("*.java")) + [CONSOLE_SECURITY]
    sc_codes, sc_messages = security_rules(security_files)
    backend_codes |= sc_codes
    fixed_messages |= sc_messages

    java_files = [p for p in APP_MAIN.rglob("*.java")]
    thrown, passthru_types = passthru_messages(rules, java_files)
    pool = fixed_messages | thrown

    problems = []

    # ---- R4 下限：解析侧先自证没扫空 ----
    if len(rows) < MIN_CODES:
        problems.append(
            f"文档错误码表只解析出 {len(rows)} 行（下限 {MIN_CODES}），先确认表格格式没被改动"
        )
    examples_total = sum(len(r[2]) for r in rows)
    if examples_total < MIN_EXAMPLES:
        problems.append(
            f"文档错误码表的示例只解析出 {examples_total} 个（下限 {MIN_EXAMPLES}），"
            "先确认示例仍写成 `{\"message\":\"...\"}`"
        )
    if not backend_codes:
        problems.append("后端一个错误出口都没解析到，先确认 ApiExceptionHandler 与过滤器的写法")
    if len(pool) < MIN_POOL:
        problems.append(
            f"可回传 message 池只有 {len(pool)} 条（下限 {MIN_POOL}），"
            "先确认异常构造与 handler 的 Map.of(\"message\", ...) 写法"
        )

    # ---- R1 文档 → 后端 ----
    doc_codes = {row[0] for row in rows}
    for code in sorted(doc_codes - backend_codes):
        problems.append(f"文档表写了 {code}，但后端没有任何出口会返回它（handler / 过滤器都没有）")

    # ---- R2 后端 → 文档 ----
    for code in sorted(backend_codes - doc_codes):
        problems.append(f"后端会返回 {code}，但文档错误码表没有这一行，客户端会当成未知错误")

    # ---- R3 示例必须是真实文案 ----
    for code, _meaning, examples in rows:
        if not examples:
            problems.append(f"文档 {code} 行没有给示例响应体，客户端无法据此匹配文案")
            continue
        for message in examples:
            key = example_key(message)
            if not key:
                problems.append(f"文档 {code} 行的示例是空串")
                continue
            if not any(candidate.startswith(key) for candidate in pool):
                problems.append(
                    f"文档 {code} 行的示例 message「{key}」在后端找不到："
                    "既不是写死的文案，也不是任何「原样回传 ex.getMessage()」的异常构造出的字符串"
                )

    if problems:
        for problem in problems:
            print(f"[FAIL] {problem}")
        return 1

    print(
        f"[OK] 错误码表与后端出口双向一致：文档 {len(rows)} 行 / {examples_total} 个示例，"
        f"后端 {len(backend_codes)} 个码；可回传 message 池 {len(pool)} 条"
        f"（写死 {len(fixed_messages)} + 异常构造 {len(thrown)}，"
        f"原样回传的异常类型 {len(passthru_types)} 个）"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
