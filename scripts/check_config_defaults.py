#!/usr/bin/env python3
"""Java 读的每个配置键都必须在 yml 里有定义，默认值两侧一致，文档表要覆盖（ADR 0201）。

背景：配置守卫一直只做一个方向。`check_config_keys.py`（ADR 0143）要求「yml 的键有代码读」，
反向留白的理由是「`@Value` 都带默认值，测试会用 properties 覆盖」；ADR 0144 又只把**没写默认值**的
占位符纳入反向核对（那种缺键会让应用启动就崩）。`${yichen.x:默认值}` 这个形态于是完全豁免。

结果是 16 个键只有注解里有默认值、yml 里根本没有——其中 6 个已经被 `docs/operations.md` /
`docs/api.md` / `docs/state-machine.md` 当成可配置项写出来了（扣款重试阶梯、逾期宽限期、试用宽限、
悬置回查开关、结算差异闸门、运营总览人工窗口）。运维照着文档改 yml 时找不到那一行，只能凭记忆新增，
层级一写错（`billing.charge-retry-delays-days`）Spring 就静默忽略未知键——「改了配置没生效」没有任何
可见信号。

判定分八段：

  R1 定义：Java 里每个 `${yichen.*}` 键必须在 `application*.yml` 有叶子键。
  R2 默认值一致：yml 的值若是 `${ENV:v}`（含嵌套），取最内层 `v` 与注解默认值比较；纯字面量直接比。
     同一个键在多处注解里写了不同默认值也在此报红——那说明连代码内部都不是一个口径。
  R3 文档覆盖：`docs/operations.md` 的「配置参考」表必须列出每个 `yichen.*` 键。
  R4 文档取值：表里写的默认值必须等于 yml 的默认值。
  R5 表无死键：表里不得出现 yml 已不存在的键（删了配置项，文档还在教人配它）。
  R6 自证计数：yml 的 yichen 键 ≥ 85、注解键 ≥ 60、文档表行 ≥ 85（ADR 0165）。
  R7 安全审计默认值：`docs/security-audit.md` 里复述的安全默认值必须等于 application.yml 的默认值
     （调试端点默认关闭、请求体默认 1 MiB、Outbox 默认每小时清理且 SENT 7 天 / DEAD 30 天 /
     PENDING 30 天、会话 Secure 默认关闭且超时 30 分钟、登录失败默认 10 次 / 5 分钟；ADR 0247）。
  R8 会话 Cookie 加固：`docs/security-audit.md` 的会话 / CSRF Cookie 声明必须与 application.yml、
     `ConsoleSecurityConfig` 的 `@Value` 默认值与 CSRF Cookie 装配一致（http-only、SameSite=Lax、
     CSRF HttpOnly=false 且复用同一组 SameSite / Secure 配置；ADR 0249）。

只读脚本，不修改任何文件。CI 在 console job 里运行。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
RESOURCES = ROOT / "yichen-pay-app/src/main/resources"
JAVA_ROOTS = [ROOT / "yichen-pay-app/src/main", ROOT / "yichen-pay-core/src/main"]
DOC = ROOT / "docs/operations.md"
SECURITY_AUDIT = ROOT / "docs/security-audit.md"
CONSOLE_SECURITY = (
    ROOT
    / "yichen-pay-app/src/main/java/io/github/rock/yichen/pay/app/console/ConsoleSecurityConfig.java"
)

DOC_ROW = re.compile(r"^\|\s*`(yichen\.[A-Za-z0-9._-]+)`\s*\|\s*`([^`]*)`\s*\|")
EMPTY_MARK = "（空）"
REF_MARK = "（引用"

MIN_YML_KEYS = 85
MIN_JAVA_KEYS = 60
MIN_DOC_ROWS = 85
MIN_SECURITY_DEFAULT_FACTS = 11
MIN_SESSION_COOKIE_FACTS = 6

DURATION = re.compile(r"^(\d+)([smh])$")


def yml_leaves() -> tuple[dict[str, str], int]:
    """返回 (叶子键 → 原始值) 与叶子总数。只认 `key: value`，跳过注释与列表项。"""
    leaves: dict[str, str] = {}
    for path in sorted(RESOURCES.glob("application*.yml")):
        stack: list[tuple[int, str]] = []
        for raw in path.read_text(encoding="utf-8").split("\n"):
            body = raw.strip()
            if not body or body.startswith("#") or body.startswith("- ") or ":" not in body:
                continue
            indent = len(raw) - len(raw.lstrip(" "))
            key, _, rest = body.partition(":")
            key = key.strip().strip("'\"")
            while stack and stack[-1][0] >= indent:
                stack.pop()
            stack.append((indent, key))
            if rest.strip():
                leaves[".".join(k for _, k in stack)] = rest.strip()
    return leaves, len(leaves)


def split_top_level(text: str) -> tuple[str, str | None]:
    """在顶层第一个 `:` 处切分；返回 (key, 默认值原文或 None)。"""
    depth = 0
    for i, ch in enumerate(text):
        if ch == "{":
            depth += 1
        elif ch == "}":
            depth -= 1
        elif ch == ":" and depth == 0:
            return text[:i], text[i + 1 :]
    return text, None


def effective_default(raw: str) -> str:
    """把 `${ENV:v}` / `${A:${B:v}}` 求成最内层字面量；非占位符按字面量返回。"""
    value = raw.strip().strip('"').strip("'")
    for _ in range(10):
        if not (value.startswith("${") and value.endswith("}")):
            return value
        _, default = split_top_level(value[2:-1])
        if default is None:
            return ""
        value = default.strip()
    return value


def placeholders(source: str) -> list[tuple[str, str]]:
    """扫源码里所有 `${...}`（支持嵌套），展开成 [(键, 有效默认值)]。"""
    hits: list[tuple[str, str]] = []
    i = 0
    while True:
        start = source.find("${", i)
        if start < 0:
            return hits
        depth = 0
        j = start + 1
        end = -1
        while j < len(source):
            if source.startswith("${", j):
                depth += 1
                j += 2
                continue
            if source[j] == "}":
                if depth == 0:
                    end = j
                    break
                depth -= 1
            j += 1
        if end < 0:
            return hits
        inner = source[start + 2 : end]
        key, default = split_top_level(inner)
        key = key.strip()
        if key:
            hits.append((key, effective_default(default) if default is not None else ""))
        # 嵌套占位符单独展开
        if default and "${" in default:
            hits.extend(placeholders(default))
        i = end + 1


def java_keys() -> dict[str, set[str]]:
    """返回 {键: {该键在注解里出现过的一组默认值}}，只看 yichen.* 前缀。"""
    found: dict[str, set[str]] = {}
    for root in JAVA_ROOTS:
        for path in sorted(root.rglob("*.java")):
            for key, default in placeholders(path.read_text(encoding="utf-8")):
                if key.startswith("yichen."):
                    found.setdefault(key, set()).add(default)
    return found


def doc_rows() -> dict[str, str]:
    rows: dict[str, str] = {}
    for line in DOC.read_text(encoding="utf-8").split("\n"):
        hit = DOC_ROW.match(line)
        if hit:
            rows[hit.group(1)] = hit.group(2).strip()
    return rows


def only_audit_match(
    audit_text: str, pattern: str, label: str, parse_problems: list[str]
) -> re.Match[str] | None:
    hits = list(re.finditer(pattern, audit_text))
    if len(hits) != 1:
        parse_problems.append(
            f"R7 docs/security-audit.md 中 {label} 锚点应恰好命中 1 处，实测 {len(hits)} 处"
        )
        return None
    return hits[0]


def duration_seconds(raw: str | None) -> int | None:
    if raw is None:
        return None
    hit = DURATION.match(raw.strip())
    if not hit:
        return None
    return int(hit.group(1)) * {"s": 1, "m": 60, "h": 3600}[hit.group(2)]


def check_security_audit_defaults(
    yml_defaults: dict[str, str], problems: list[str], parse_problems: list[str]
) -> int:
    """R7：docs/security-audit.md 复述的安全默认值必须等于 application.yml（ADR 0247）。"""
    try:
        audit_text = SECURITY_AUDIT.read_text(encoding="utf-8")
    except OSError as exc:
        parse_problems.append(f"R7 读不到 docs/security-audit.md：{exc}")
        return 0

    facts = 0

    # 1) 调试支付端点默认关闭
    hit = only_audit_match(
        audit_text,
        r"`yichen\.dev-endpoints-enabled`（默认\s*`(true|false)`）",
        "调试端点默认值",
        parse_problems,
    )
    if hit:
        facts += 1
        doc_value = hit.group(1)
        actual = yml_defaults.get("yichen.dev-endpoints-enabled")
        if actual != doc_value:
            problems.append(
                f"R7 安全审计写 yichen.dev-endpoints-enabled 默认 {doc_value!r}，"
                f"application.yml 是 {actual!r}"
            )

    # 2) 请求体默认 1 MiB（结论与 M-2 两处）
    mib_hits = list(re.finditer(r"默认\s*(\d+(?:\.\d+)?)\s*MiB", audit_text))
    if len(mib_hits) < 2:
        parse_problems.append(
            f"R7 安全审计请求体默认 MiB 声明应至少 2 处，实测 {len(mib_hits)} 处"
        )
    else:
        raw_bytes = yml_defaults.get("yichen.security.max-request-body-bytes")
        try:
            body_bytes = int(raw_bytes) if raw_bytes is not None else None
        except ValueError:
            body_bytes = None
        for mib_hit in mib_hits:
            facts += 1
            doc_mib = float(mib_hit.group(1))
            expected = doc_mib * 1024 * 1024
            if body_bytes is None or body_bytes != expected:
                problems.append(
                    f"R7 安全审计写请求体默认 {mib_hit.group(1)} MiB，"
                    f"application.yml max-request-body-bytes 是 {raw_bytes!r}"
                )

    # 3) Outbox 保留策略：默认每小时清理一次；SENT / DEAD / PENDING 保留天数
    hit = only_audit_match(
        audit_text,
        r"默认每小时清理一次超过保留天数的事件：SENT\s*(\d+)\s*天、"
        r"DEAD\s*(\d+)\s*天、PENDING\s*(\d+)\s*天",
        "Outbox 保留策略",
        parse_problems,
    )
    if hit:
        facts += 4
        cleanup_raw = yml_defaults.get("yichen.webhook.cleanup-interval-ms")
        try:
            cleanup_ms = int(cleanup_raw) if cleanup_raw is not None else None
        except ValueError:
            cleanup_ms = None
        if cleanup_ms != 3_600_000:
            problems.append(
                f"R7 安全审计写 Outbox 默认每小时清理一次，application.yml cleanup-interval-ms "
                f"是 {cleanup_raw!r}（期望 3600000）"
            )
        for label, doc_value, key in (
            ("SENT", hit.group(1), "yichen.webhook.sent-retention-days"),
            ("DEAD", hit.group(2), "yichen.webhook.dead-retention-days"),
            ("PENDING", hit.group(3), "yichen.webhook.pending-retention-days"),
        ):
            actual = yml_defaults.get(key)
            if actual != doc_value:
                problems.append(
                    f"R7 安全审计写 {label} 保留 {doc_value} 天，application.yml {key} 是 {actual!r}"
                )

    # 4) 控制台会话：Secure 默认关闭；超时默认 30 分钟
    hit = only_audit_match(
        audit_text,
        r"`YICHEN_SESSION_COOKIE_SECURE`，默认(开启|关闭)",
        "会话 Cookie Secure 默认值",
        parse_problems,
    )
    if hit:
        facts += 1
        doc_value = "true" if hit.group(1) == "开启" else "false"
        actual = yml_defaults.get("server.servlet.session.cookie.secure")
        if actual != doc_value:
            problems.append(
                f"R7 安全审计写会话 Cookie Secure 默认{hit.group(1)}，"
                f"application.yml server.servlet.session.cookie.secure 是 {actual!r}"
            )
    hit = only_audit_match(
        audit_text,
        r"超时默认\s*(\d+)\s*分钟",
        "会话超时默认值",
        parse_problems,
    )
    if hit:
        facts += 1
        doc_minutes = int(hit.group(1))
        raw_timeout = yml_defaults.get("server.servlet.session.timeout")
        seconds = duration_seconds(raw_timeout)
        if seconds is None or seconds != doc_minutes * 60:
            problems.append(
                f"R7 安全审计写会话超时默认 {doc_minutes} 分钟，"
                f"application.yml server.servlet.session.timeout 是 {raw_timeout!r}"
            )

    # 5) 控制台登录失败限制：默认 10 次 / 5 分钟
    hit = only_audit_match(
        audit_text,
        r"默认\s*(\d+)\s*次\s*/\s*(\d+)\s*分钟，超限 429",
        "登录失败限制默认值",
        parse_problems,
    )
    if hit:
        facts += 2
        max_failures_raw = yml_defaults.get("yichen.console-login-limit.max-failures")
        window_raw = yml_defaults.get("yichen.console-login-limit.window-seconds")
        if max_failures_raw != hit.group(1):
            problems.append(
                f"R7 安全审计写登录失败默认 {hit.group(1)} 次，application.yml "
                f"console-login-limit.max-failures 是 {max_failures_raw!r}"
            )
        try:
            window_seconds = int(window_raw) if window_raw is not None else None
        except ValueError:
            window_seconds = None
        if window_seconds is None or window_seconds != int(hit.group(2)) * 60:
            problems.append(
                f"R7 安全审计写登录失败窗口默认 {hit.group(2)} 分钟，application.yml "
                f"console-login-limit.window-seconds 是 {window_raw!r}"
            )

    if facts < MIN_SECURITY_DEFAULT_FACTS:
        parse_problems.append(
            f"R7 安全审计只核对到 {facts} 处默认值（下限 {MIN_SECURITY_DEFAULT_FACTS}）：锚点缺失或解析退化"
        )
    return facts


def only_source_match(
    source: str, pattern: str, label: str, location: str, parse_problems: list[str]
) -> re.Match[str] | None:
    hits = list(re.finditer(pattern, source))
    if len(hits) != 1:
        parse_problems.append(f"R8 {location} 中 {label} 锚点应恰好命中 1 处，实测 {len(hits)} 处")
        return None
    return hits[0]


def check_session_cookie_hardening(
    yml_defaults: dict[str, str], problems: list[str], parse_problems: list[str]
) -> int:
    """R8：安全审计的会话 / CSRF Cookie 声明必须与 yml 与 ConsoleSecurityConfig 一致（ADR 0249）。"""
    try:
        audit_text = SECURITY_AUDIT.read_text(encoding="utf-8")
    except OSError as exc:
        parse_problems.append(f"R8 读不到 docs/security-audit.md：{exc}")
        return 0
    try:
        code = CONSOLE_SECURITY.read_text(encoding="utf-8")
    except OSError as exc:
        parse_problems.append(f"R8 读不到 ConsoleSecurityConfig.java：{exc}")
        return 0

    facts = 0

    # 1) 会话 Cookie 显式 HttpOnly：yml 必须为 true，审计报告必须声明 HttpOnly
    hit = only_source_match(
        audit_text,
        r"会话 Cookie 显式 `HttpOnly`、`SameSite=(Lax|Strict|None)`",
        "会话 Cookie 显式 HttpOnly / SameSite",
        "docs/security-audit.md",
        parse_problems,
    )
    if hit:
        facts += 1
        actual = yml_defaults.get("server.servlet.session.cookie.http-only")
        if actual != "true":
            problems.append(
                "R8 安全审计写会话 Cookie 显式 HttpOnly，application.yml "
                f"server.servlet.session.cookie.http-only 是 {actual!r}"
            )
        # 2) 会话 Cookie SameSite：yml 默认值必须等于审计报告声明的取值
        facts += 1
        doc_same_site = hit.group(1)
        actual = yml_defaults.get("server.servlet.session.cookie.same-site")
        if actual != doc_same_site:
            problems.append(
                f"R8 安全审计写会话 Cookie SameSite={doc_same_site}，application.yml "
                f"server.servlet.session.cookie.same-site 默认值是 {actual!r}"
            )

    # 3) @Value 的 SameSite 默认值与 yml 默认值一致（该键不是 yichen.*，R2 看不到）
    hit = only_source_match(
        code,
        r'@Value\("\$\{server\.servlet\.session\.cookie\.same-site:([^}]*)\}"\)\s+'
        r"String\s+cookieSameSite",
        "@Value SameSite 默认值",
        "ConsoleSecurityConfig.java",
        parse_problems,
    )
    if hit:
        facts += 1
        actual = yml_defaults.get("server.servlet.session.cookie.same-site")
        if hit.group(1) != actual:
            problems.append(
                f"R8 ConsoleSecurityConfig @Value same-site 默认 {hit.group(1)!r}，"
                f"application.yml 默认 {actual!r}"
            )

    # 4) @Value 的 Secure 默认值与 yml 默认值一致
    hit = only_source_match(
        code,
        r'@Value\("\$\{server\.servlet\.session\.cookie\.secure:([^}]*)\}"\)\s+'
        r"boolean\s+cookieSecure",
        "@Value Secure 默认值",
        "ConsoleSecurityConfig.java",
        parse_problems,
    )
    if hit:
        facts += 1
        actual = yml_defaults.get("server.servlet.session.cookie.secure")
        if hit.group(1) != actual:
            problems.append(
                f"R8 ConsoleSecurityConfig @Value secure 默认 {hit.group(1)!r}，"
                f"application.yml 默认 {actual!r}"
            )

    # 5) CSRF Cookie 保持 HttpOnly=false：代码 withHttpOnlyFalse() 与审计报告声明一致
    doc_hit = only_source_match(
        audit_text,
        r"CSRF Cookie 使用同一组 `SameSite` / `Secure` 配置，保持 `HttpOnly=(true|false)`",
        "CSRF Cookie HttpOnly 声明",
        "docs/security-audit.md",
        parse_problems,
    )
    code_hit = only_source_match(
        code,
        r"CookieCsrfTokenRepository\.withHttpOnlyFalse\(\)",
        "CSRF Cookie withHttpOnlyFalse",
        "ConsoleSecurityConfig.java",
        parse_problems,
    )
    if doc_hit and code_hit:
        facts += 1
        doc_value = doc_hit.group(1)
        if doc_value != "false":
            problems.append(
                f"R8 安全审计写 CSRF Cookie HttpOnly={doc_value}，ConsoleSecurityConfig 用 "
                "withHttpOnlyFalse() 保持 HttpOnly=false"
            )

    # 6) CSRF Cookie 复用同一组 SameSite / Secure 参数：两处装配锚点都必须恰好 1 处
    call_hit = only_source_match(
        code,
        r"csrfTokenRepository\(cookieSameSite, cookieSecure\)",
        "CSRF 仓库传入同一组 SameSite / Secure",
        "ConsoleSecurityConfig.java",
        parse_problems,
    )
    customizer_hit = only_source_match(
        code,
        r'cookie\.sameSite\(cookieSameSite\)\.secure\(cookieSecure\)\.path\("/"\)',
        "CSRF CookieCustomizer 使用同一组 SameSite / Secure",
        "ConsoleSecurityConfig.java",
        parse_problems,
    )
    if doc_hit and call_hit and customizer_hit:
        facts += 1

    if facts < MIN_SESSION_COOKIE_FACTS:
        parse_problems.append(
            f"R8 会话 Cookie 加固只核对到 {facts} 处（下限 {MIN_SESSION_COOKIE_FACTS}）：锚点缺失或解析退化"
        )
    return facts


def main() -> int:
    leaves, leaf_count = yml_leaves()
    yml_defaults = {k: effective_default(v) for k, v in leaves.items()}
    yml_yichen = {k: v for k, v in yml_defaults.items() if k.startswith("yichen.")}
    keys = java_keys()
    rows = doc_rows()

    problems: list[str] = []
    parse_problems: list[str] = []

    # R1 定义
    for key in sorted(keys):
        if key not in yml_defaults:
            problems.append(
                f"R1 {key} 只在注解里有默认值 {sorted(keys[key])}，application.yml 没有这个键："
                "运维按文档改 yml 找不到锚点，层级写错也不会报错"
            )

    # R2 默认值一致
    for key in sorted(keys):
        defaults = keys[key]
        if len(defaults) > 1:
            problems.append(f"R2 {key} 在注解里写了多个不同默认值 {sorted(defaults)}：代码内部就不是一个口径")
            continue
        if key not in yml_defaults:
            continue
        java_default = next(iter(defaults))
        yml_default = yml_defaults[key]
        if java_default != yml_default:
            problems.append(
                f"R2 {key} 的默认值两侧不一致：注解 {java_default!r} / yml {yml_default!r}"
            )

    # R3 文档覆盖
    for key in sorted(yml_yichen):
        if key not in rows:
            problems.append(
                f"R3 {key} 没有进 docs/operations.md 的「配置参考」表：运维不知道它存在、也不知道默认值"
            )

    # R4 文档取值
    for key, shown in sorted(rows.items()):
        if shown.startswith(REF_MARK):
            continue
        expected = "" if shown == EMPTY_MARK else shown
        if key in yml_defaults and expected != yml_defaults[key]:
            problems.append(
                f"R4 配置参考表里 {key} 写的是 {shown!r}，yml 的默认值是 {yml_defaults[key]!r}"
            )

    # R5 表无死键
    for key in sorted(rows):
        if key.startswith("yichen.") and key not in yml_defaults:
            problems.append(f"R5 配置参考表里的 {key} 在 application.yml 里已经不存在了：文档在教人配一个死键")

    # R6 自证计数
    if len(yml_yichen) < MIN_YML_KEYS:
        problems.append(f"R6 yml 只解析到 {len(yml_yichen)} 个 yichen 叶子键（下限 {MIN_YML_KEYS}）：解析器退化了")
    if len(keys) < MIN_JAVA_KEYS:
        problems.append(f"R6 只解析到 {len(keys)} 个注解键（下限 {MIN_JAVA_KEYS}）")
    if len(rows) < MIN_DOC_ROWS:
        problems.append(f"R6 配置参考表只解析到 {len(rows)} 行（下限 {MIN_DOC_ROWS}）")

    audit_facts = check_security_audit_defaults(yml_defaults, problems, parse_problems)
    cookie_facts = check_session_cookie_hardening(yml_defaults, problems, parse_problems)

    if parse_problems:
        for p in parse_problems:
            print(f"[FAIL] {p}")
        print(
            f"[FAIL] 安全审计默认值 / 会话 Cookie 加固守卫无法完成（解析到 {audit_facts} / {cookie_facts} 处，"
            "ADR 0247 / ADR 0249）"
        )
        return 2

    if problems:
        for p in problems:
            print(f"[FAIL] {p}")
        print(
            f"[FAIL] yml {len(yml_yichen)} 个 yichen 键（共 {leaf_count} 个叶子）/ 注解 {len(keys)} 个键 / "
            f"配置参考表 {len(rows)} 行（ADR 0201）"
        )
        return 1

    print(
        f"[OK] 配置键三方一致：yml {len(yml_yichen)} 个 yichen 键（共 {leaf_count} 个叶子）"
        f"都有代码读、注解默认值与 yml 默认值逐键相同；注解 {len(keys)} 个键全部在 yml 有定义；"
        f"配置参考表 {len(rows)} 行与 yml 双向咬合；安全审计报告 {audit_facts} 处默认值与 yml 一致、"
        f"会话 Cookie 加固 {cookie_facts} 处一致，见 ADR 0247 / ADR 0249（ADR 0201）"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
