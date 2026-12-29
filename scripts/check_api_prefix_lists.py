#!/usr/bin/env python3
"""校验开放 API 的路径清单只有一份，且四个消费者都真的用它（ADR 0198）。

背景：一条开放 API 路径要在四个地方生效——

| 消费者 | 决定 |
|---|---|
| `ApiKeyFilter` | 要不要验 API Key |
| `RateLimitFilter` | 要不要按来源 IP 限流 |
| `MerchantRateLimitFilter` | 要不要计入商户配额 |
| `ConsoleSecurityConfig` | 要不要放行 CSRF |

四处此前各自列一遍字面量。`/api/plans`（M37-1）抄全了三处，**商户配额那处漏了**：商户密钥可以无限刷
套餐接口，而同一个请求打到 `/api/subscriptions` 立刻 429。这类漏抄不会自己暴露：新增端点的功能测试用
平台密钥，限流测试只打 `/api/payments`，构建全绿。

判定分六段：

  R1 单一来源：四个消费者文件里不得再出现 `/api/` 前缀字面量，必须引用 `ApiPaths`。
  R2 集合关系：`MERCHANT_ALLOWED` ⊆ `PROTECTED`，`PUBLIC` 与 `PROTECTED` 不相交，每条至少两段。
  R3 端点覆盖：开放 API 的每个端点必须落在 `PROTECTED` 或 `PUBLIC`，否则这个端点对匿名开放。
  R4 死前缀：`PROTECTED` / `MERCHANT_ALLOWED` / `PUBLIC` 每条都必须命中真实端点。
  R5 公开端点验签：`PUBLIC` 下的端点，其委派的方法（service 调用）必须含 `verify`。
  R6 自证计数（ADR 0165）：端点 ≥ 24、`PROTECTED` ≥ 7、`MERCHANT_ALLOWED` ≥ 5、`PUBLIC` ≥ 1，
     四个消费者都必须出现 `ApiPaths.` 引用；任一侧退化为 0 不许报 OK。

只读脚本，不修改任何文件。CI 在 test job 里运行。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
APP = ROOT / "yichen-pay-app/src/main/java/io/github/rock/yichen/pay/app"
API_DIR = APP / "api"
SECURITY_DIR = APP / "security"
PATHS_FILE = SECURITY_DIR / "ApiPaths.java"
CONSUMERS = [
    SECURITY_DIR / "ApiKeyFilter.java",
    SECURITY_DIR / "RateLimitFilter.java",
    SECURITY_DIR / "MerchantRateLimitFilter.java",
    APP / "console/ConsoleSecurityConfig.java",
]
SERVICE_IMPLS = sorted(APP.glob("*.java")) + sorted(APP.glob("*/*Impl.java"))

MIN_ENDPOINTS = 24
MIN_PROTECTED = 7
MIN_MERCHANT = 5
MIN_PUBLIC = 1

MAPPING = re.compile(r"@(Get|Post|Put|Patch|Delete)Mapping\b")
CLASS_PREFIX = re.compile(r"@RequestMapping\s*\(\s*\"([^\"]*)\"")
QUOTED = re.compile(r"\"([^\"]*)\"")
PREFIX_LITERAL = re.compile(r"\"(/api/[^\"]*)\"")
SERVICE_CALL = re.compile(r"\bservice\s*\.\s*(\w+)\s*\(")


# ------------------------------------------------------------------ Java 解析


def skip_string(src: str, i: int) -> int:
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


def read_paths_constant(name: str) -> list[str]:
    text = strip_comments(PATHS_FILE.read_text(encoding="utf-8"))
    hit = re.search(r"\b" + name + r"\s*=\s*List\s*\.\s*of\s*\((.*?)\)\s*;", text, re.DOTALL)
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


def under(path: str, prefixes: list[str]) -> bool:
    return any(path == prefix or path.startswith(prefix + "/") for prefix in prefixes)


def service_verifies(endpoint: dict[str, object]) -> bool:
    """端点的 service 委派方法里必须出现验签（`verify`）。"""
    for callee in SERVICE_CALL.findall(str(endpoint["body"])):
        for impl in SERVICE_IMPLS:
            text = strip_comments(impl.read_text(encoding="utf-8"))
            if re.search(r"\b" + re.escape(callee) + r"\s*\(", text) is None:
                continue
            body = find_method_body(text, callee)
            if body and "verify" in body:
                return True
    return False


def main() -> int:
    problems: list[str] = []

    protected = read_paths_constant("PROTECTED")
    merchant = read_paths_constant("MERCHANT_ALLOWED")
    public = read_paths_constant("PUBLIC")

    if not protected:
        problems.append("R6 解析不出 ApiPaths.PROTECTED，脚本没咬住")
    if not public:
        problems.append("R6 解析不出 ApiPaths.PUBLIC，脚本没咬住")

    # R1 单一来源：受这组清单管辖的开放 API 前缀不得在消费者里再次出现字面量。
    # 控制台自己的 `/api/console/**` 不在管辖范围（那是 ConsoleSecurityConfig 的另一份清单）。
    managed = protected + public
    for file in CONSUMERS:
        text = strip_comments(file.read_text(encoding="utf-8"))
        offenders = sorted(
            {lit for lit in PREFIX_LITERAL.findall(text) if under(lit.rstrip("/*").rstrip("/"), managed)}
        )
        if offenders:
            problems.append(f"R1 {file.name} 又重新列了开放 API 路径字面量 {offenders}，必须引用 ApiPaths")
        if "ApiPaths." not in text:
            problems.append(f"R1 {file.name} 没有引用 ApiPaths，说明它还在用自己的清单")

    # R2 集合关系
    for prefix in protected + merchant + public:
        depth = len([p for p in prefix.split("/") if p])
        if not prefix.startswith("/api/") or depth < 2:
            problems.append(f"R2 前缀 {prefix} 覆盖过宽或不是 /api/ 开头")
    for prefix in merchant:
        if prefix not in protected:
            problems.append(f"R2 商户可调前缀 {prefix} 不在 PROTECTED 里：商户密钥要么永远用不上，要么匿名可调")
    for prefix in public:
        if prefix in protected:
            problems.append(f"R2 公开前缀 {prefix} 同时出现在 PROTECTED 里，语义自相矛盾")

    endpoints = read_endpoints()

    # R3 端点覆盖
    for one in endpoints:
        path = str(one["path"])
        if under(path, protected) or under(path, public):
            continue
        problems.append(
            f"R3 {one['file']}#{one['method']}（{one['http']} {path}）既不在 PROTECTED 也不在 PUBLIC："
            "这个端点对匿名开放"
        )

    # R4 死前缀
    for label, prefixes in (("PROTECTED", protected), ("MERCHANT_ALLOWED", merchant), ("PUBLIC", public)):
        for prefix in prefixes:
            if not any(under(str(e["path"]), [prefix]) for e in endpoints):
                problems.append(f"R4 {label} 里的 {prefix} 命中不到任何开放 API 端点，是死前缀")

    # R5 公开端点验签
    public_endpoints = [e for e in endpoints if under(str(e["path"]), public)]
    for one in public_endpoints:
        if not service_verifies(one):
            problems.append(
                f"R5 {one['file']}#{one['method']}（{one['http']} {one['path']}）对匿名开放却没有走到验签"
            )

    # R6 自证计数
    if len(endpoints) < MIN_ENDPOINTS:
        problems.append(f"R6 只解析到 {len(endpoints)} 个开放 API 端点（下限 {MIN_ENDPOINTS}），不许报 OK")
    if len(protected) < MIN_PROTECTED:
        problems.append(f"R6 PROTECTED 只解析到 {len(protected)} 条（下限 {MIN_PROTECTED}）")
    if len(merchant) < MIN_MERCHANT:
        problems.append(f"R6 MERCHANT_ALLOWED 只解析到 {len(merchant)} 条（下限 {MIN_MERCHANT}）")
    if len(public) < MIN_PUBLIC:
        problems.append(f"R6 PUBLIC 只解析到 {len(public)} 条（下限 {MIN_PUBLIC}）")

    if problems:
        for p in problems:
            print(f"[FAIL] {p}")
        print(f"[FAIL] 开放 API 端点 {len(endpoints)} 个 / PROTECTED {len(protected)} / "
              f"MERCHANT_ALLOWED {len(merchant)} / PUBLIC {len(public)}（ADR 0198）")
        return 1

    print(
        f"[OK] 开放 API {len(endpoints)} 个端点的路径清单单一来源：PROTECTED {len(protected)} 条、"
        f"MERCHANT_ALLOWED {len(merchant)} 条（含商户配额）、PUBLIC {len(public)} 条（{len(public_endpoints)} 个端点走验签），"
        "四个消费者都只引用 ApiPaths（ADR 0198）"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
