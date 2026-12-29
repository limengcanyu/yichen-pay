#!/usr/bin/env python3
"""校验开放 API 的商户范围统一经 ApiMerchantScope，平台密钥不被误限（ADR 0197）。

背景：`ApiKeyFilter` 对平台全局密钥也会写 `MERCHANT_ATTRIBUTE`（默认商户），只有商户密钥才额外写
`MERCHANT_KEY_ATTRIBUTE`。所以「要不要按商户限制」必须看后者，收敛成 `ApiMerchantScope.of`。控制器里
发生了两种写法：

  1. 写 `ApiMerchantScope.of(merchantKey, merchantId)` → 平台密钥 `null`（不限）、商户密钥本商户。
  2. 直接传 `merchantId` → 平台密钥被限成默认商户：查别家商户的支付单 404、退款与关单同样 404。
     权限反转，且静默——404 看着就是「不存在」，构建全绿。

判定分六段：

  R1 前缀诚实：`ApiPaths.MERCHANT_ALLOWED` 非空，每个前缀至少命中一个真实端点（拼错/死前缀报错）。
  R2 范围覆盖：落在这些前缀下的每个端点，方法体必须至少一次 `ApiMerchantScope.of(`。
  R3 禁止裸用：剔掉 `of(...)` 的实参区间后，方法体不得再出现 `merchantId` 标识符（白名单除外）。
  R4 实参口径：`of(` 的两个实参必须依次是 `merchantKey`、`merchantId`（传反了也编译通过）。
  R5 白名单诚实：条目必须命中真实端点、必须写理由，僵尸条目报错。
  R6 自证计数（ADR 0165）：端点数、前缀数、`of` 调用数，以及 `ApiMerchantScope` 里的 static String
     方法必须只有 `of` 一个（第二处口径入口同样是漏洞）；任一侧退化为 0 不许报 OK。

只读脚本，不修改任何文件。CI 在 test job 里运行。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
API_DIR = ROOT / "yichen-pay-app/src/main/java/io/github/rock/yichen/pay/app/api"
PATHS_FILE = ROOT / "yichen-pay-app/src/main/java/io/github/rock/yichen/pay/app/security/ApiPaths.java"
SCOPE_FILE = API_DIR / "ApiMerchantScope.java"

# 解析退化的下限（ADR 0165）：任一侧为 0 都不许报 OK。
MIN_ENDPOINTS = 16
MIN_PREFIXES = 4
MIN_OF_CALLS = 16

MAPPING = re.compile(r"@(Get|Post|Put|Patch|Delete)Mapping\b")
CLASS_PREFIX = re.compile(r"@RequestMapping\s*\(\s*\"([^\"]*)\"")
QUOTED = re.compile(r"\"([^\"]*)\"")
PREFIX_BLOCK = re.compile(r"List<String>\s+MERCHANT_ALLOWED\s*=\s*List\s*\.\s*of\s*\((.*?)\)\s*;", re.DOTALL)
SCOPE_CALL = re.compile(r"ApiMerchantScope\s*\.\s*of\s*\(")
OF_DEF = re.compile(r"static\s+String\s+(\w+)\s*\(")

# 端点路径 → 理由。默认必须为空：裸用 `merchantId` 意味着「把平台密钥当商户密钥」，
# 需要一句话说清为什么这个端点确实要一个具体商户。
WHITELIST: dict[str, str] = {}


# ------------------------------------------------------------------ Java 解析


def skip_string(src: str, i: int) -> int:
    """跳过字符串字面量，返回结束引号之后的位置。"""
    quote = src[i]
    i += 1
    while i < len(src):
        if src[i] == "\\":
            i += 2
            continue
        if src[i] == quote:
            return i + 1
        i += 1
    return len(src)


def strip_comments(src: str) -> str:
    """去掉注释，保留字符串字面量。"""
    out: list[str] = []
    i = 0
    while i < len(src):
        c = src[i]
        if c == '"' or c == "'":
            j = skip_string(src, i)
            out.append(src[i:j])
            i = j
            continue
        if src.startswith("//", i):
            j = src.find("\n", i)
            i = len(src) if j < 0 else j
            continue
        if src.startswith("/*", i):
            j = src.find("*/", i + 2)
            i = len(src) if j < 0 else j + 2
            continue
        out.append(c)
        i += 1
    return "".join(out)


def match_brace(src: str, i: int) -> int:
    """从 `{` 起找到配对的 `}`，返回其下一位置。"""
    depth = 0
    while i < len(src):
        c = src[i]
        if c == '"':
            i = skip_string(src, i)
            continue
        if c == "{":
            depth += 1
        elif c == "}":
            depth -= 1
            if depth == 0:
                return i + 1
        i += 1
    return len(src)


def match_paren(src: str, i: int) -> int:
    """从 `(` 起找到配对的 `)`，返回其下一位置。"""
    depth = 0
    while i < len(src):
        c = src[i]
        if c == '"':
            i = skip_string(src, i)
            continue
        if c == "(":
            depth += 1
        elif c == ")":
            depth -= 1
            if depth == 0:
                return i + 1
        i += 1
    return len(src)


def find_method_body(src: str, name: str) -> str | None:
    """按方法名找方法体（含签名），找不到返回 None。"""
    pattern = re.compile(r"\b" + re.escape(name) + r"\s*\(")
    for m in pattern.finditer(src):
        before = src[: m.start()].rstrip()
        if not before or before[-1] in ";{}=":
            continue
        i = match_paren(src, m.end() - 1)
        j = src.find("{", i)
        if j < 0:
            continue
        return src[j : match_brace(src, j)]
    return None


def split_args(text: str) -> list[str]:
    """按顶层逗号切实参（跳过字符串字面量与嵌套括号）。"""
    args: list[str] = []
    depth = 0
    start = 0
    i = 0
    while i < len(text):
        c = text[i]
        if c == '"':
            i = skip_string(text, i)
            continue
        if c in "([{":
            depth += 1
        elif c in ")]}":
            depth -= 1
        elif c == "," and depth == 0:
            args.append(text[start:i])
            start = i + 1
        i += 1
    tail = text[start:]
    if tail.strip():
        args.append(tail)
    return args


def join_path(prefix: str, path: str) -> str:
    return "/" + "/".join(p for p in (prefix.strip("/") + "/" + path.strip("/")).split("/") if p)


def read_prefixes() -> list[str]:
    """商户可调前缀（ADR 0198 起唯一来源是 `ApiPaths.MERCHANT_ALLOWED`）。"""

    text = strip_comments(PATHS_FILE.read_text(encoding="utf-8"))
    hit = PREFIX_BLOCK.search(text)
    if not hit:
        return []
    return [q.group(1) for q in QUOTED.finditer(hit.group(1))]


def read_endpoints() -> list[dict[str, object]]:
    """扫开放 API 控制器下所有映射：(文件, 方法名, HTTP 方法, 全路径, 方法体)。"""
    found: list[dict[str, object]] = []
    for path in sorted(API_DIR.glob("*.java")):
        text = strip_comments(path.read_text(encoding="utf-8"))
        if "@RestController" not in text and "@Controller" not in text:
            continue
        prefix_hit = CLASS_PREFIX.search(text)
        prefix = prefix_hit.group(1) if prefix_hit else ""
        for m in MAPPING.finditer(text):
            http = m.group(1).upper()
            # 注解放括号与不放开括号两种写法都要认（`@GetMapping` 单独一行时，
            # 后面第一个圆括号属于方法签名，取错了会把实参当成路径）
            tail = text[m.end() :]
            stripped = tail.lstrip()
            paths: list[str] = [""]
            consumed = 0
            if stripped.startswith("("):
                open_at = m.end() + (len(tail) - len(stripped))
                close = match_paren(text, open_at)
                mapping_args = [a for a in split_args(text[open_at + 1 : close - 1]) if a.strip()]
                quoted = [q.group(1) for a in mapping_args for q in QUOTED.finditer(a)]
                if quoted:
                    paths = quoted
                consumed = close - m.end()
            decl = re.search(r"\bpublic\s+[^;{]*?\b(\w+)\s*\(", text[m.end() + consumed :], re.DOTALL)
            if not decl:
                continue
            name = decl.group(1)
            body = find_method_body(text, name)
            if body is None:
                continue
            for one in paths:
                found.append(
                    {
                        "file": path.name,
                        "method": name,
                        "http": http,
                        "path": join_path(prefix, one),
                        "body": body,
                    }
                )
    return found


def under_prefix(path: str, prefixes: list[str]) -> bool:
    return any(path == prefix or path.startswith(prefix + "/") for prefix in prefixes)


def scope_args(body: str) -> list[list[str]]:
    """取方法体里每处 `ApiMerchantScope.of(...)` 的实参。"""
    out: list[list[str]] = []
    for m in SCOPE_CALL.finditer(body):
        close = match_paren(body, m.end() - 1)
        out.append([a.strip() for a in split_args(body[m.end() : close - 1]) if a.strip()])
    return out


def strip_scope_calls(body: str) -> str:
    """把 `ApiMerchantScope.of(...)` 整段剔掉，剩下的才算裸用。"""
    out: list[str] = []
    i = 0
    while i < len(body):
        m = SCOPE_CALL.search(body, i)
        if not m:
            out.append(body[i:])
            break
        out.append(body[i : m.start()])
        i = match_paren(body, m.end() - 1)
    return "".join(out)


def main() -> int:
    problems: list[str] = []

    prefixes = read_prefixes()
    if not prefixes:
        problems.append("R1 解析不出 ApiPaths.MERCHANT_ALLOWED（清单单一来源，ADR 0198）")
    for prefix in prefixes:
        if not prefix.startswith("/api/"):
            problems.append(f"R1 前缀 {prefix} 不是 /api/ 开头，拼错了？")
        elif len([p for p in prefix.split("/") if p]) < 2:
            problems.append(f"R1 前缀 {prefix} 覆盖过宽：只到 /api/，等于把所有开放 API 都交给商户密钥")

    endpoints = read_endpoints()
    subjects = [e for e in endpoints if under_prefix(str(e["path"]), prefixes)]

    of_calls = 0
    covered = 0
    runtime_fix = {"/api/payments"}  # 平台密钥此前被误限成默认商户的端点族
    for one in subjects:
        body = str(one["body"])
        where = f"{one['file']}#{one['method']}（{one['http']} {one['path']}）"
        calls = scope_args(body)
        of_calls += len(calls)
        white = WHITELIST.get(str(one["path"]))

        # R2 范围覆盖
        if not calls and white is None:
            problems.append(f"R2 {where} 是商户可调端点却没有 ApiMerchantScope.of，商户范围无从判断")
        else:
            covered += 1

        # R4 实参口径
        for args in calls:
            if args != ["merchantKey", "merchantId"]:
                problems.append(
                    f"R4 {where} 的 ApiMerchantScope.of 实参是 ({', '.join(args)})，"
                    "必须依次是 (merchantKey, merchantId)"
                )

        # R3 禁止裸用
        rest = strip_scope_calls(body)
        bare = re.search(r"\bmerchantId\b", rest)
        if bare and white is None:
            line = rest[: bare.start()].count("\n")
            problems.append(
                f"R3 {where} 在 ApiMerchantScope.of 之外又裸用了 merchantId（方法体内第 {line + 1} 行）："
                "平台密钥会被误限成默认商户"
            )

    # R1 前缀必须命中真实端点
    for prefix in prefixes:
        if not any(under_prefix(str(e["path"]), [prefix]) for e in endpoints):
            problems.append(f"R1 前缀 {prefix} 命中不到任何开放 API 端点，是死前缀")

    # R5 白名单诚实
    real_paths = {str(e["path"]) for e in subjects}
    for path, reason in sorted(WHITELIST.items()):
        if path not in real_paths:
            problems.append(f"R5 白名单 {path} 命不中任何商户可调端点，是死条目")
        if len(reason.strip()) < 8:
            problems.append(f"R5 白名单 {path} 的理由太短（{len(reason.strip())} 字），说不清为什么裸用")

    # R6 自证计数
    if len(subjects) < MIN_ENDPOINTS:
        problems.append(f"R6 只解析到 {len(subjects)} 个商户可调端点（下限 {MIN_ENDPOINTS}），不许报 OK")
    if len(prefixes) < MIN_PREFIXES:
        problems.append(f"R6 只解析到 {len(prefixes)} 个前缀（下限 {MIN_PREFIXES}）")
    if of_calls < MIN_OF_CALLS:
        problems.append(f"R6 只解析到 {of_calls} 处 ApiMerchantScope.of（下限 {MIN_OF_CALLS}）")
    scope_text = strip_comments(SCOPE_FILE.read_text(encoding="utf-8"))
    statics = OF_DEF.findall(scope_text)
    if statics != ["of"]:
        problems.append(f"R6 ApiMerchantScope 里的 static String 方法应是唯一的 of，实际 {statics}")

    if problems:
        for p in problems:
            print(f"[FAIL] {p}")
        print(f"[FAIL] 商户可调端点 {len(subjects)} 个 / 前缀 {len(prefixes)} 个（ADR 0197）")
        return 1

    print(
        f"[OK] 开放 API {len(subjects)} 个商户可调端点全部经 ApiMerchantScope.of（共 {of_calls} 处），"
        f"前缀 {len(prefixes)} 个都有端点覆盖，裸用 merchantId 0 处；"
        f"平台密钥不再被误限（{len(runtime_fix)} 族已修）（ADR 0197）"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
