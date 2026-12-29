#!/usr/bin/env python3
"""校验控制台「菜单入口 → 路由门禁 → 后端角色」三者一致。

背景（ADR 0158）：三处声明分别写在三个文件里，没有任何构建会比对它们：

  1. `yichen-pay-console/src/router/index.ts` 的 `meta: { admin: true }`
     —— 路由级门禁，`beforeEach` 把非管理员静默重定向到 `/payments`。
  2. `yichen-pay-console/src/layouts/ConsoleLayout.vue` 的 `tradeNav` / `accessNav`
     （非管理员可见）与 `adminNav`（仅管理员可见）—— 菜单入口。
  3. `ConsoleSecurityConfig` 的 `authorizeHttpRequests` 规则序列 —— 接口级角色。

三者任意一处挪动而另两处不动，构建全绿、线上失效：

  * 菜单把管理员页面放进商户可见组 → 商户点进去被静默弹回，像是「点了没反应」。
  * 页面挂在商户可见路由上，却调用只允许平台管理员的接口 → 商户填完表单提交，
    只看到「无权访问」，动作做完才发现白做。

判定分三段：

  R1 商户可见菜单项（tradeNav + accessNav）指向的路由不得标 `meta.admin`。
  R2 管理员菜单项（adminNav）指向的路由必须标 `meta.admin`；反过来，每条
     `meta.admin` 路由必须被 adminNav 引用（详情页允许挂在其父项前缀下）。
  R3 非管理员可见路由的页面里，每个「后端判定为平台管理员专属」的接口调用，
     必须在代码上真的被 `isAdmin` 挡住：调用所在的包裹函数体内出现 `isAdmin`，
     或触发该函数的模板按钮带 `isAdmin`。两者都没有就是缺口 —— 后端会 403，
     前端却把按钮摆在那里。

只读脚本，不修改任何文件。CI 在 docs job 里运行。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
CONSOLE = ROOT / "yichen-pay-console"
ROUTER = CONSOLE / "src" / "router" / "index.ts"
LAYOUT = CONSOLE / "src" / "layouts" / "ConsoleLayout.vue"
API = CONSOLE / "src" / "api" / "console.ts"
VIEWS = CONSOLE / "src" / "views"
SECURITY = (
    ROOT
    / "yichen-pay-app/src/main/java/io/github/rock/yichen/pay/app/console/ConsoleSecurityConfig.java"
)

# 解析退化的下限：任何一项掉到下面以下，说明正则已经对不上源码，直接判失败，
# 免得「解析不到 = 没有不一致」这种最坏的假绿。
MIN_ROUTES = 20
MIN_NAV_ITEMS = 15
MIN_RULES = 20
MIN_API_FUNCS = 90
MIN_ADMIN_ONLY_CALLS = 10


def read(path: Path) -> str:
    if not path.exists():
        raise SystemExit(f"[FAIL] 找不到 {path}")
    return path.read_text(encoding="utf-8")


# ---------------------------------------------------------------- 后端：规则序列

PURE_LITERAL = re.compile(r'^"([^"]*)"$')


def strip_comments(src: str) -> str:
    """去掉 // 与 /* */ 注释（保留字符串内容），注释里的中文逗号/括号会打乱实参切分。"""
    out: list[str] = []
    i = 0
    while i < len(src):
        c = src[i]
        if c == '"':
            j = i + 1
            while j < len(src):
                if src[j] == "\\":
                    j += 2
                    continue
                if src[j] == '"':
                    j += 1
                    break
                j += 1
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


def split_args(text: str) -> list[str]:
    """按顶层逗号切 matcher 实参（不切字符串里和括号里的逗号）。"""
    parts: list[str] = []
    depth = 0
    quote = ""
    buf: list[str] = []
    i = 0
    while i < len(text):
        c = text[i]
        if quote:
            buf.append(c)
            if c == "\\" and i + 1 < len(text):
                buf.append(text[i + 1])
                i += 2
                continue
            if c == quote:
                quote = ""
        elif c in "\"'":
            quote = c
            buf.append(c)
        elif c in "([{":
            depth += 1
            buf.append(c)
        elif c in ")]}":
            depth -= 1
            buf.append(c)
        elif c == "," and depth == 0:
            parts.append("".join(buf))
            buf = []
        else:
            buf.append(c)
        i += 1
    parts.append("".join(buf))
    return parts


class Rule:
    def __init__(self, methods: list[str], patterns: list[str], action: str, order: int):
        self.methods = methods
        self.patterns = patterns
        self.action = action
        self.order = order

    def matches(self, method: str, path: str) -> bool:
        if self.methods and method not in self.methods:
            return False
        return any(segment_match(p, path) for p in self.patterns)


def segment_match(pattern: str, path: str) -> bool:
    """Spring AntPathMatcher 的 `*` / `**` 语义，按路径段比较。"""
    pat, got = pattern.split("/"), path.split("/")

    def walk(i: int, j: int) -> bool:
        if i == len(pat):
            return j == len(got)
        if pat[i] == "**":
            return any(walk(i + 1, k) for k in range(j, len(got) + 1))
        if j == len(got):
            return False
        if pat[i] == "*":
            return bool(got[j]) and walk(i + 1, j + 1)
        return pat[i] == got[j] and walk(i + 1, j + 1)

    return walk(0, 0)


def parse_rules() -> tuple[list["Rule"], int]:
    """读安全配置的规则序列，返回 (规则, 动态路径 matcher 数)。

    只有「整个 matcher 参数就是一个字符串字面量」才算一条路径。像
    `actuatorPaths.health() + "/**"`（ADR 0199 让 Actuator 前缀从 base-path 派生）里的 `"/**"`
    只是拼串的一段，当成完整路径会让这条 permitAll 规则匹配所有控制台路径、
    整张门禁表塌成公开。动态参数不绑定路径，由 `check_actuator_path.py` 专管。
    """
    src = read(SECURITY)
    begin = src.index(".authorizeHttpRequests(")
    end = src.index(".formLogin(")
    body = strip_comments(src[begin:end])
    rules: list[Rule] = []
    dynamic = 0
    pattern = re.compile(
        r"requestMatchers\(\s*(.*?)\)\s*\.\s*(hasRole|authenticated|permitAll)\s*\(", re.S
    )
    for order, m in enumerate(pattern.finditer(body)):
        args = [a.strip() for a in split_args(m.group(1)) if a.strip()]
        methods = [a.split(".", 1)[1].strip().upper() for a in args if a.startswith("HttpMethod.")]
        paths: list[str] = []
        for arg in args:
            if arg.startswith("HttpMethod."):
                continue
            literal = PURE_LITERAL.match(arg)
            if literal:
                paths.append(literal.group(1))
            else:
                dynamic += 1
        rules.append(Rule(methods, paths, m.group(2), order))
    if len(rules) < MIN_RULES:
        raise SystemExit(f"[FAIL] 安全配置只解析出 {len(rules)} 条规则（下限 {MIN_RULES}）")
    return rules, dynamic


def rule_of(rules: list[Rule], method: str, path: str) -> Rule | None:
    for rule in rules:
        if rule.matches(method, path):
            return rule
    return None


# ---------------------------------------------------------------- 前端：接口函数


class ApiFunc:
    def __init__(self, name: str, method: str, path: str):
        self.name = name
        self.method = method
        self.path = path


def parse_api_funcs() -> dict[str, ApiFunc]:
    src = read(API)
    starts = [(m.start(), m.group(1)) for m in re.finditer(r"export (?:async function|const) (\w+)", src)]
    funcs: dict[str, ApiFunc] = {}
    for i, (start, name) in enumerate(starts):
        end = starts[i + 1][0] if i + 1 < len(starts) else len(src)
        hit = re.search(
            r"http\.(get|post|put|patch|delete)\b[^(]*\(\s*(`[^`]*`|'[^']*'|\"[^\"]*\")", src[start:end], re.S
        )
        if not hit:
            raise SystemExit(f"[FAIL] 接口函数 {name} 里找不到 http 调用")
        literal = re.sub(r"\$\{[^}]*\}", "*", hit.group(2).strip("`'\""))
        funcs[name] = ApiFunc(name, hit.group(1).upper(), "/api/console" + literal)
    if len(funcs) < MIN_API_FUNCS:
        raise SystemExit(f"[FAIL] 只解析出 {len(funcs)} 个接口函数（下限 {MIN_API_FUNCS}）")
    return funcs


# ---------------------------------------------------------------- 前端：路由与菜单


class Route:
    def __init__(self, path: str, name: str, component: str, admin: bool):
        self.path = path
        self.name = name
        self.component = component
        self.admin = admin

    @property
    def full(self) -> str:
        return "/" + self.path.strip("/")


def parse_routes() -> list[Route]:
    src = read(ROUTER)
    routes: list[Route] = []
    pattern = re.compile(
        r"path:\s*'([^']*)',\s*name:\s*'([^']*)',\s*"
        r"component:\s*\(\)\s*=>\s*import\('@/views/(\w+)\.vue'\),?\s*"
        r"(meta:\s*\{([^}]*)\})?"
    )
    for m in pattern.finditer(src):
        routes.append(Route(m.group(1), m.group(2), m.group(3), "admin" in (m.group(5) or "")))
    if len(routes) < MIN_ROUTES:
        raise SystemExit(f"[FAIL] 只解析出 {len(routes)} 条路由（下限 {MIN_ROUTES}）")
    return routes


def parse_nav() -> dict[str, list[str]]:
    src = read(LAYOUT)
    navs: dict[str, list[str]] = {}
    for name in ("tradeNav", "accessNav", "adminNav"):
        # 数组可能是单行（accessNav 只有一项）也可能是多行；内容里不会出现右方括号，
        # 因此非贪婪匹配到第一个 `]` 即可，不能要求前面有换行（否则单行数组会吞掉下一组导航）。
        m = re.search(rf"const {name}\s*=\s*\[(.*?)\]", src, re.S)
        if not m:
            raise SystemExit(f"[FAIL] ConsoleLayout 里找不到 {name} 定义")
        navs[name] = re.findall(r"path:\s*'([^']+)'", m.group(1))
    total = sum(len(v) for v in navs.values())
    if total < MIN_NAV_ITEMS:
        raise SystemExit(f"[FAIL] 三组导航只解析出 {total} 项（下限 {MIN_NAV_ITEMS}）")
    return navs


# ---------------------------------------------------------------- 前端：守卫判定


def script_region(src: str) -> str:
    begin = src.find("<script")
    if begin < 0:
        return ""
    open_end = src.find(">", begin) + 1
    close = src.find("</script>", open_end)
    return src[open_end:close]


def enclosing_functions(region: str) -> list[tuple[str, int, int]]:
    """顶层函数/箭头函数的花括号区间。"""
    blocks: list[tuple[str, int, int]] = []
    pattern = re.compile(
        r"^(?:async function (\w+)|function (\w+)|const (\w+) = (?:async )?(?:\([^)]*\)|\w+) =>)", re.M
    )
    for m in pattern.finditer(region):
        name = m.group(1) or m.group(2) or m.group(3)
        brace = region.find("{", m.end() - 1)
        if brace < 0:
            continue
        depth, end = 0, len(region)
        for pos in range(brace, len(region)):
            if region[pos] == "{":
                depth += 1
            elif region[pos] == "}":
                depth -= 1
                if depth == 0:
                    end = pos + 1
                    break
        blocks.append((name, m.start(), end))
    return blocks


def guard_state(component: str, func: str) -> list[tuple[str | None, str]]:
    """返回该页面里每个调用点的 (所在函数, 判定)。

    判定取值：body —— 包裹函数体内出现 isAdmin（硬守卫，最稳）；
    button —— 触发该函数的模板按钮带 isAdmin（入口藏起）；
    missing —— 两者都没有，后端会 403 而按钮还在。
    """
    src = read(VIEWS / f"{component}.vue")
    region = script_region(src)
    if not region:
        return [(None, "no-script")]
    import_hit = re.search(r"import\s*\{[^}]*\}\s*from\s*'@/api/console'", src)
    blocks = enclosing_functions(region)
    states: list[tuple[str | None, str]] = []
    for m in re.finditer(rf"(?<![\w.]){func}\(", region):
        offset_in_file = m.start()
        if import_hit and "<script" in src:
            script_body = src.find(">", src.find("<script")) + 1
            if import_hit.start() - script_body <= offset_in_file <= import_hit.end() - script_body:
                continue
        hosts = [b for b in blocks if b[1] <= offset_in_file < b[2]]
        host = min(hosts, key=lambda b: b[2] - b[1]) if hosts else None
        if host and "isAdmin" in region[host[1] : host[2]]:
            states.append((host[0], "body"))
            continue
        if host:
            tag = re.search(rf"<el-[a-z-]+[^>]*@click=\"[^\"]*\b{host[0]}\b[^\"]*\"", src)
            if tag and "isAdmin" in tag.group(0):
                states.append((host[0], "button"))
                continue
        states.append((host[0] if host else None, "missing"))
    if not states:
        states.append((None, "no-call"))
    return states


# ---------------------------------------------------------------- 主流程


def main() -> int:
    rules, dynamic_rules = parse_rules()
    api = parse_api_funcs()
    routes = parse_routes()
    navs = parse_nav()
    by_full = {r.full: r for r in routes}

    problems: list[str] = []

    # R1：商户可见菜单项不能指向带门禁的路由
    customer_paths = navs["tradeNav"] + navs["accessNav"]
    for path in customer_paths:
        route = by_full.get(path)
        if route is None:
            problems.append(f"R1 菜单项 {path} 没有对应的路由（点了会落到 404 重定向）")
        elif route.admin:
            problems.append(
                f"R1 菜单项 {path} 在商户可见组里，但路由标了 meta.admin —— 商户点进去被静默弹回"
            )

    # R2：管理员菜单项必须指向带门禁的路由
    for path in navs["adminNav"]:
        route = by_full.get(path)
        if route is None:
            problems.append(f"R2 管理员菜单项 {path} 没有对应的路由")
        elif not route.admin:
            problems.append(
                f"R2 菜单项 {path} 只在管理员菜单里，但路由没标 meta.admin —— 商户直接敲 URL 能进"
            )

    admin_navs = set(navs["adminNav"])
    for route in routes:
        if not route.admin:
            continue
        if any(route.full == p or route.full.startswith(p + "/") for p in admin_navs):
            continue
        problems.append(
            f"R2 路由 {route.full} 标了 meta.admin，但没有挂在管理员菜单下 —— 管理员也找不到入口"
        )

    # R3：商户可见页面的管理员专属接口调用必须有 isAdmin 守卫
    admin_only_calls = 0
    for route in routes:
        if route.admin:
            continue
        view = VIEWS / f"{route.component}.vue"
        if not view.exists():
            problems.append(f"R3 路由 {route.full} 的组件 {route.component}.vue 不存在")
            continue
        import_hit = re.search(r"import\s*\{([^}]*)\}\s*from\s*'@/api/console'", read(view))
        if not import_hit:
            continue
        names = [n.strip() for n in import_hit.group(1).split(",") if n.strip()]
        for name in names:
            func = api.get(name)
            if func is None:
                problems.append(f"R3 {route.component} 引用了 console.ts 里没有的 {name}")
                continue
            rule = rule_of(rules, func.method, func.path)
            if rule is None or rule.action != "hasRole":
                continue
            admin_only_calls += 1
            for host, state in guard_state(route.component, name):
                if state == "missing":
                    where = host or "模块顶层"
                    problems.append(
                        f"R3 {route.component}.{where} 调用管理员专属接口 {name}"
                        f"（{func.method} {func.path}），但函数体与模板按钮都没有 isAdmin 守卫"
                    )
                elif state == "no-script":
                    problems.append(f"R3 {route.component} 没有 <script> 区，无法确认 {name} 的守卫")

    if admin_only_calls < MIN_ADMIN_ONLY_CALLS:
        problems.append(
            f"R3 只在商户可见页面里找到 {admin_only_calls} 处管理员专属调用"
            f"（下限 {MIN_ADMIN_ONLY_CALLS}），解析大概已经退化"
        )

    if problems:
        print(f"[FAIL] 控制台菜单、路由门禁与后端角色不一致，共 {len(problems)} 处：")
        for p in problems:
            print(f"  - {p}")
        return 1

    print(
        f"[OK] 控制台菜单、路由门禁与后端角色一致："
        f"{len(routes)} 条路由（{sum(1 for r in routes if r.admin)} 条管理员专属）、"
        f"菜单 {len(customer_paths)} 项商户可见 / {len(navs['adminNav'])} 项管理员专属、"
        f"后端 {len(rules)} 条规则（另有 {dynamic_rules} 个动态路径 matcher 交给 "
        f"check_actuator_path.py）；商户可见页面里的 {admin_only_calls} 处管理员专属调用"
        f"逐个核对守卫，函数体内 isAdmin 或模板按钮 isAdmin 至少命中一处"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
