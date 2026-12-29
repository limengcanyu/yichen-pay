#!/usr/bin/env python3
"""校验控制台读接口真的按租户切片、切片与角色门禁成对（ADR 0196）。

背景：控制台有两条互不相干的防线——`ConsoleSecurityConfig` 的角色门禁（「谁能进这个路径」）与
控制器方法体里的 `ConsoleSupport.tenantScope(user)`（「进来的人看到哪些商户的数据」）。正确的组合是：
路径落在 `authenticated()` 就必须切片，落在 `hasRole("PLATFORM_ADMIN")` 就不该切片。

M148 之前这份正确性没有任何东西检查，下面三种拆法都能在构建全绿的前提下发生：

  1. 新增一个读接口忘了 `tenantScope(user)` → 商户登进控制台看到全平台数据；
     `OpenApiContractTest` 只比路径与方法，控制台集成测试大多用管理员账号（管理员 `tenantScope`
     返回 null，切片与否结果一样），一个红灯都不会有。
  2. 把按商户切的读接口挪进管理员门禁 → 商户当场 403（功能回归），方法体里的切片变成死代码；
     前端菜单与路由守卫（ADR 0158）只关心「页面给不给商户看」，看不出端点是谁的。
  3. matcher 路径拼错（少一个 `s`）→ 端点静默落到 `/api/console/**` 的 `authenticated()`，
     管理员端点对商户开放。

判定分六段：

  R1 切片覆盖：GET 的方法体必须有 `tenantScope(` 或 `requireMerchant(`；两者都没有时，该路径必须
     落在管理员门禁下（管理员天然全平台），或进 R4 白名单。public 读接口则必须在白名单里。
  R2 门禁成对：方法体出现 `tenantScope(` 的 GET 不得被管理员门禁覆盖——切片说明「按商户看数据」，
     管理员门禁说明「只给管理员」，同时成立意味着商户被误拒、或切片已是死代码。
  R3 matcher 命中：安全配置里每条 `/api/console/` 开头的 matcher 必须命中至少一个控制器映射
     （方法 + 路径，支持 `*` / `**`），命不中就是拼错，那个端点实际落到 catch-all。
  R4 白名单：`/auth/me`、`/auth/csrf` 两条写明理由且必须命中；僵尸白名单报错。
  R5 结果被消费：`String scope = ConsoleSupport.tenantScope(user);` 的局部变量必须在同一方法体里
     再被引用一次以上——切片了却把 scope 扔掉、查询照样全平台，是最难看出来的一种。
  R6 自证计数（ADR 0165）：GET ≥ 50、`authenticated()` 档 ≥ 40、管理员档 ≥ 8、matcher 命中 ≥ 20；
     任何一侧退化成 0 都不许报 OK。

只覆盖 GET：写入口的租户语义是 `tenantScope` 当 scope 实参、`requireMerchant` 校验、私有归属校验
三种混着，同一套规则会大面积误报，而且写侧「有没有留痕」已由 ADR 0195 的脚本守着。
「读」按语义算 GET **和 HEAD**（ADR 0204 把兜底拆成 GET/HEAD 读 + 其余 denyAll，R3 若只认 GET
会把合法的 `HEAD /api/console/**` 判成拼错）；写侧「这条 matcher 是谁的门禁」由 ADR 0204 的
`check_console_write_guard.py` 管。

只读脚本，不修改任何文件。CI 在 console job 里运行。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
CONSOLE_DIR = ROOT / "yichen-pay-app/src/main/java/io/github/rock/yichen/pay/app/console"
SECURITY_FILE = CONSOLE_DIR / "ConsoleSecurityConfig.java"

# 解析退化的下限（ADR 0165）：任一侧为 0 都不许报 OK。
MIN_GETS = 50
MIN_AUTH = 40
MIN_ADMIN = 8
MIN_MATCHED = 20

MAPPING = re.compile(r"@(Get|Post|Put|Patch|Delete)Mapping\b")
CLASS_PREFIX = re.compile(r"@RequestMapping\s*\(\s*\"([^\"]*)\"")
MATCHER_CALL = re.compile(r"\.\s*requestMatchers\s*\(")
GATE = re.compile(r"\.\s*(permitAll|authenticated|hasRole|denyAll)\s*\(\s*(?:\"([^\"]*)\")?")
QUOTED = re.compile(r"\"([^\"]*)\"")
SLICE_CALL = re.compile(r"\btenantScope\s*\(")
MERCHANT_GUARD = re.compile(r"\brequireMerchant\s*\(")
SCOPE_VAR = re.compile(
    r"(?:final\s+)?String\s+(\w+)\s*=\s*ConsoleSupport\s*\.\s*tenantScope\s*\(\s*[^;]*?\)\s*;"
)

# 路径 → 理由。默认必须为空：白名单意味着「这个读接口刻意不切片」，需要一句话说清为什么。
WHITELIST: dict[str, str] = {
    "/api/console/auth/me": "会话自查端点：只返回当前登录用户与角色，没有商户维度",
    "/api/console/auth/csrf": "CSRF 令牌发放端点（permitAll）：与租户数据无关",
}

# 门禁档位
PUBLIC = "PUBLIC"
AUTH = "AUTH"
ADMIN = "ADMIN"
OTHER = "OTHER"


# ------------------------------------------------------------------ Java 解析


def skip_string(src: str, i: int) -> int:
    """i 指向开引号，返回闭引号之后的位置（处理反斜杠转义）。"""
    i += 1
    while i < len(src):
        if src[i] == "\\":
            i += 2
            continue
        if src[i] == '"':
            return i + 1
        i += 1
    return i


def strip_comments(src: str) -> str:
    """去掉 // 与 /* */ 注释（字符串字面量原样保留），避免注释里的引号干扰解析。"""
    out: list[str] = []
    i = 0
    while i < len(src):
        c = src[i]
        if c == '"':
            j = skip_string(src, i)
            out.append(src[i:j])
            i = j
            continue
        if c == "/" and i + 1 < len(src) and src[i + 1] == "/":
            j = src.find("\n", i)
            i = len(src) if j < 0 else j
            continue
        if c == "/" and i + 1 < len(src) and src[i + 1] == "*":
            j = src.find("*/", i + 2)
            i = len(src) if j < 0 else j + 2
            continue
        out.append(c)
        i += 1
    return "".join(out)


def match_brace(src: str, i: int) -> int:
    """i 指向 `{`，返回配平的 `}` 之后的位置；跳过字符串与字符字面量。"""
    depth = 0
    while i < len(src):
        c = src[i]
        if c == '"':
            i = skip_string(src, i)
            continue
        if c == "'":
            i += 2
            continue
        if c == "{":
            depth += 1
        elif c == "}":
            depth -= 1
            if depth == 0:
                return i + 1
        i += 1
    raise ValueError("花括号未配平")


def match_paren(src: str, i: int) -> int:
    """i 指向 `(`，返回配平的 `)` 之后的位置；跳过字符串字面量。"""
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
    raise ValueError("圆括号未配平")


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


def read_endpoints() -> list[dict[str, object]]:
    """扫控制台下所有映射：(文件, 方法名, HTTP 方法, 全路径, 方法体)。"""
    found: list[dict[str, object]] = []
    for path in sorted(CONSOLE_DIR.glob("*.java")):
        text = strip_comments(path.read_text(encoding="utf-8"))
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


PURE_LITERAL = re.compile(r'^"([^"]*)"$')


def read_matchers() -> tuple[list[dict[str, object]], int]:
    """按声明顺序读安全配置的 matcher：(方法或 None, 路径, 门禁档位, 原文)。

    只收「整个参数就是一个字符串字面量」的路径。像 `actuatorPaths.health() + "/**"` 这种拼出来的
    参数是动态路径（ADR 0199 把 Actuator 前缀改成从 base-path 派生），不能把里面的 `"/**"` 当成
    完整路径——那会让这条 permitAll 规则匹配到所有控制台端点，整张门禁表全部塌成公开。
    动态参数不参与路径绑定，由 `check_actuator_path.py` 专管，这里只计数。
    """
    text = strip_comments(SECURITY_FILE.read_text(encoding="utf-8"))
    found: list[dict[str, object]] = []
    dynamic = 0
    for m in MATCHER_CALL.finditer(text):
        close = match_paren(text, m.end() - 1)
        args = [a.strip() for a in split_args(text[m.end() : close - 1]) if a.strip()]
        if not args:
            continue
        method = None
        if args[0].startswith("HttpMethod."):
            method = args[0].split(".", 1)[1].strip().upper()
            args = args[1:]
        gate_hit = GATE.search(text, close)
        gate_raw = gate_hit.group(1) if gate_hit else ""
        gate_arg = (gate_hit.group(2) or "") if gate_hit else ""
        if gate_raw == "permitAll":
            gate = PUBLIC
        elif gate_raw == "hasRole" and gate_arg == "PLATFORM_ADMIN":
            gate = ADMIN
        elif gate_raw == "authenticated":
            gate = AUTH
        else:
            gate = OTHER
        for arg in args:
            literal = PURE_LITERAL.match(arg)
            if not literal:
                dynamic += 1
                continue
            found.append(
                {
                    "method": method,
                    "path": literal.group(1),
                    "gate": gate,
                    "raw": f"{gate_raw}({gate_arg})" if gate_arg else f"{gate_raw}()",
                }
            )
    return found, dynamic


def slice_uses(body: str) -> list[str]:
    """tenantScope 的两种用法：`scope` = 当切片值用（赋值或实参），`guard` = 当门禁判断用。

    「取了值拿去查库」才是切片；`if (tenantScope(user) != null) throw ...` 是反向用法——
    它要求「必须不是商户」，出现在管理员端点里是正确的纵深防御，不该按切片算。
    """
    uses: list[str] = []
    for m in SLICE_CALL.finditer(body):
        line_start = body.rfind("\n", 0, m.start()) + 1
        prefix = body[line_start : m.start()]
        uses.append("guard" if re.search(r"\b(if|while)\b", prefix) else "scope")
    return uses


# ------------------------------------------------------------------ 路径匹配


def segments(path: str) -> list[str]:
    return [s for s in path.strip("/").split("/") if s]


def path_matches(pattern: str, target: str) -> bool:
    """matcher 的 `*` 匹配一段、`**` 匹配任意段；控制器路径的 `{var}` 视作一段通配。"""
    pat = segments(pattern)
    tgt = segments(target)

    def walk(i: int, j: int) -> bool:
        if i == len(pat):
            return j == len(tgt)
        if pat[i] == "**":
            return True
        if j == len(tgt):
            return False
        if pat[i] == "*" or pat[i] == tgt[j]:
            return walk(i + 1, j + 1)
        return False

    return walk(0, 0)


def gate_of(matchers: list[dict[str, object]], method: str, path: str) -> tuple[str, str]:
    """按声明顺序首条命中即门禁（Spring 的匹配语义）。"""
    for one in matchers:
        if one["method"] is not None and one["method"] != method:
            continue
        if path_matches(str(one["path"]), path):
            return str(one["gate"]), str(one["raw"])
    return OTHER, "（没有 matcher 命中，落到 anyRequest）"


# ------------------------------------------------------------------ 各段判定


def main() -> int:
    problems: list[str] = []
    all_endpoints = read_endpoints()
    endpoints = [e for e in all_endpoints if e["http"] == "GET"]
    matchers, dynamic_matchers = read_matchers()

    distribution = {PUBLIC: 0, AUTH: 0, ADMIN: 0, OTHER: 0}
    counted = {"sliced_auth": 0, "white_auth": 0, "guarded_auth": 0}
    for one in endpoints:
        gate, raw = gate_of(matchers, "GET", str(one["path"]))
        distribution[gate] += 1
        body = str(one["body"])
        where = f'{one["file"]}#{one["method"]}（GET {one["path"]}，门禁 {raw}）'
        uses = slice_uses(body)
        sliced = "scope" in uses
        guarded = bool(MERCHANT_GUARD.search(body))
        white = WHITELIST.get(str(one["path"]))

        # R1 切片覆盖
        if gate == AUTH and not sliced and not guarded and white is None:
            problems.append(f"R1 {where} 是读入口却没有租户切片（tenantScope / requireMerchant）")
        if gate == PUBLIC and white is None:
            problems.append(f"R1 {where} 对未登录公开却能读到控制台数据，只能在白名单里出现")
        if gate == OTHER:
            problems.append(f"R1 {where} 解析不出门禁，安全配置里没有任何 matcher 覆盖它")

        if gate == AUTH:
            if sliced:
                counted["sliced_auth"] += 1
            elif guarded:
                counted["guarded_auth"] += 1
            elif white is not None:
                counted["white_auth"] += 1

        # R2 门禁成对
        if gate == ADMIN and sliced:
            problems.append(
                f"R2 {where} 已按租户切片却被管理员门禁覆盖：商户会被 403，切片本身也是死代码"
            )

        # R5 切片结果被消费
        for var in SCOPE_VAR.findall(body):
            if len(re.findall(r"\b" + re.escape(var) + r"\b", body)) < 2:
                problems.append(
                    f"R5 {where} 取了 tenantScope 结果到 `{var}` 却没有再用它，查询等于没切片"
                )

    # R3 matcher 命中
    matched = set()
    for one in matchers:
        path = str(one["path"])
        if not path.startswith("/api/console"):
            continue
        # `HEAD` 与 `GET` 同档：ADR 0204 把读接口拆成 GET / HEAD 两条，控制器只有 GET 映射，
        # HEAD 请求由 Spring 交给 GET handler 处理，按「方法必须相等」判会把合法的 HEAD 规则判成拼错。
        hit = [
            e
            for e in all_endpoints
            if (
                one["method"] is None
                or one["method"] == e["http"]
                or (one["method"] == "HEAD" and e["http"] == "GET")
            )
            and path_matches(path, str(e["path"]))
        ]
        if not hit:
            problems.append(
                f"R3 matcher {path}（{one['raw']}）命中不到任何控制台映射，多半是拼错，"
                "那条端点实际落到 catch-all"
            )
        else:
            matched.add(path)

    # R4 白名单
    real_paths = {str(e["path"]) for e in endpoints}
    for path, reason in sorted(WHITELIST.items()):
        if not reason.strip():
            problems.append(f"R4 白名单 {path} 没有写明理由")
        if path not in real_paths:
            problems.append(f"R4 白名单 {path} 命不中任何控制台 GET 入口，是死条目")

    # R6 自证计数
    if len(endpoints) < MIN_GETS:
        problems.append(f"R6 只解析到 {len(endpoints)} 个 GET（下限 {MIN_GETS}）：正则没咬住，不许报 OK")
    if distribution[AUTH] < MIN_AUTH:
        problems.append(f"R6 authenticated 档只解析到 {distribution[AUTH]} 个（下限 {MIN_AUTH}）")
    if distribution[ADMIN] < MIN_ADMIN:
        problems.append(f"R6 管理员档只解析到 {distribution[ADMIN]} 个（下限 {MIN_ADMIN}）")
    if len(matched) < MIN_MATCHED:
        problems.append(f"R6 只有 {len(matched)} 条 matcher 命中控制器（下限 {MIN_MATCHED}）")

    if problems:
        for p in problems:
            print(f"[FAIL] {p}")
        print(f"[FAIL] 控制台 GET {len(endpoints)} 个：AUTH {distribution[AUTH]}、ADMIN {distribution[ADMIN]}、"
              f"PUBLIC {distribution[PUBLIC]}（ADR 0196）")
        return 1

    print(
        f"[OK] 控制台 GET {len(endpoints)} 个全部通过：AUTH 档 {distribution[AUTH]} 个"
        f"（切片 {counted['sliced_auth']}、requireMerchant {counted['guarded_auth']}、"
        f"白名单 {counted['white_auth']}），ADMIN 档 {distribution[ADMIN]} 个都没有当切片用，"
        f"公开档 {distribution[PUBLIC]} 个都在白名单；{len(matched)} 条 matcher 命中控制器，{dynamic_matchers} 个动态路径 matcher 交给 check_actuator_path.py（ADR 0196 / 0199）"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
