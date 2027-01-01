#!/usr/bin/env python3
"""校验 SDK 与后端之间的协议常量两侧一致，且 SDK 默认参数与文档一致（ADR 0183 / ADR 0246）。

`yichen-pay-sdk` 是接入方唯一会碰的代码，它把与后端的协议手抄了一遍：三个端点、
API Key 头名、Webhook 签名前缀、HMAC 算法。两侧都是字符串字面量，没有任何东西在比对。
而 SDK 的测试用本地 `HttpServer` 桩，桩对任意路径与头名都返回 200——漂移在 SDK 侧完全不可见：

  * 端点漂移 → 接入方全部 404；
  * API Key 头名漂移 → 全部 401（后端读不到头就按「未带密钥」处理）；
  * 签名前缀 / 算法漂移 → 接入方验签全部失败，而验签失败通常只记一条日志，等于关掉防重放。

判定：

  R1 SDK 端点：解析 `execute("METHOD", <expr>, …)`，把表达式渲染成路径模板（字符串字面量原样、
     标识符与方法调用渲染成 `{}`），按「方法 + 归一化路径」命中契约；
  R2 三条字面量对必须相等：API Key 头名、Webhook 签名前缀、HMAC 算法集合；
  R3 每一对的两侧都必须抽到——抽不到不是「一致」，是「解析口径失效」，直接报；
  R4 SDK 默认参数（ADR 0246）：`YichenPayClient.Builder` 三个字段初始化值（请求超时 10 秒 /
     最大重试 2 次 / 退避基数 200 毫秒）必须分别等于同一字段的 Javadoc、`docs/sdk.md` 的
     重试与退避声明、README 的默认重试次数；四处都是手抄，改一处其余静默过期；
 结构守卫：execute 调用数 ≥ 3，端点集合 ≥ 3，SDK 默认字段 ≥ 3，文档默认声明 ≥ 3
 （防空真，ADR 0165）。

只读脚本，不修改任何文件。CI 在 console job 里运行。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

import yaml

ROOT = Path(__file__).resolve().parent.parent
SPEC = ROOT / "docs/openapi.yaml"
SDK_DOC = ROOT / "docs/sdk.md"
README = ROOT / "README.md"

SDK_CLIENT = ROOT / "yichen-pay-sdk/src/main/java/io/github/rock/yichen/pay/sdk/YichenPayClient.java"
SDK_VERIFIER = (
    ROOT / "yichen-pay-sdk/src/main/java/io/github/rock/yichen/pay/sdk/WebhookSignatureVerifier.java"
)
APP_API_KEY_FILTER = ROOT / "yichen-pay-app/src/main/java/io/github/rock/yichen/pay/app/security/ApiKeyFilter.java"
APP_SIGNER = ROOT / "yichen-pay-app/src/main/java/io/github/rock/yichen/pay/app/webhook/WebhookSigner.java"
APP_DISPATCHER = ROOT / "yichen-pay-app/src/main/java/io/github/rock/yichen/pay/app/webhook/WebhookDispatcher.java"

METHODS = ("GET", "POST", "PUT", "DELETE", "PATCH")

MIN_CALLS = 3
MIN_ENDPOINTS = 3
MIN_SPEC_OPS = 120
MIN_CLIENT_DEFAULTS = 3
MIN_DOC_DEFAULT_CLAIMS = 3

EXECUTE = re.compile(r"\bexecute\s*\(")
TOKEN = re.compile(r'"(?:[^"\\]|\\.)*"|[A-Za-z_][A-Za-z0-9_]*\s*\([^()]*\)|[A-Za-z_][A-Za-z0-9_]*|\+')

# 每条：（字段名, Builder 字段初始化正则, Javadoc 默认值正则, Javadoc 单位换算到毫秒/次/毫秒）
CLIENT_FIELDS = (
    (
        "requestTimeout",
        re.compile(r"private\s+Duration\s+requestTimeout\s*=\s*Duration\.of(Seconds|Millis)\((\d+)\)\s*;"),
        re.compile(r"单次请求超时，默认\s*(\d+)\s*秒"),
        1000,
        "秒",
    ),
    (
        "maxRetries",
        re.compile(r"private\s+int\s+maxRetries\s*=\s*(\d+)\s*;"),
        re.compile(r"最大重试次数，默认\s*(\d+)\s*次"),
        1,
        "次",
    ),
    (
        "retryBackoff",
        re.compile(r"private\s+Duration\s+retryBackoff\s*=\s*Duration\.of(Seconds|Millis)\((\d+)\)\s*;"),
        re.compile(r"重试退避基数，默认\s*(\d+)\s*毫秒"),
        1,
        "毫秒",
    ),
)
SDK_DOC_RETRY = re.compile(r"按\s*`maxRetries`（默认\s*(\d+)）")
SDK_DOC_BACKOFF = re.compile(r"退避为\s*`(\d+)\s*ms\s*×\s*次数`")
README_RETRY = re.compile(r"网络异常与 5xx 默认重试\s*(\d+)\s*次")


def only_match(pattern: re.Pattern[str], text: str, label: str, parse_problems: list[str]):
    matches = list(pattern.finditer(text))
    if len(matches) != 1:
        parse_problems.append(f"{label} 应恰好命中 1 处，实测 {len(matches)} 处，解析口径失效（ADR 0246）")
        return None
    return matches[0]


def duration_ms(unit: str, amount: str) -> int:
    return int(amount) * (1000 if unit == "Seconds" else 1)


def norm(path: str) -> str:
    """把 `{xxx}` 抹成 `{}`：位置对了才谈得上比名字（同 ADR 0147 / 0181 / 0182）。"""
    return re.sub(r"\{[A-Za-z0-9_]+\}", "{}", path)


def split_args(text: str, start: int) -> list[str]:
    """从 `(` 之后开始，按顶层逗号切参数。尖括号与花括号都算嵌套（`new TypeReference<X>() {}`）。"""
    args: list[str] = []
    depth = 0
    current: list[str] = []
    quote = False
    for index in range(start, len(text)):
        ch = text[index]
        if quote:
            current.append(ch)
            if ch == '"' and text[index - 1] != "\\":
                quote = False
            continue
        if ch == '"':
            quote = True
            current.append(ch)
        elif ch in "(<[{":
            depth += 1
            current.append(ch)
        elif ch in ")>]}":
            if depth == 0:
                args.append("".join(current).strip())
                return args
            depth -= 1
            current.append(ch)
        elif ch == "," and depth == 0:
            args.append("".join(current).strip())
            current = []
        else:
            current.append(ch)
    raise SystemExit("execute( 的参数列表没有闭合")


def render_path(expr: str) -> str:
    """把拼接表达式渲染成路径模板：字面量原样，标识符与方法调用一律 `{}`。"""
    pieces: list[str] = []
    for token in TOKEN.findall(expr):
        if token.startswith('"'):
            pieces.append(token[1:-1])
        elif token == "+":
            continue
        else:
            pieces.append("{}")
    rendered = "".join(pieces)
    collapsed = re.sub(r"\{\}+", "{}", rendered)
    return collapsed


def sdk_endpoints() -> list[tuple[str, str]]:
    text = SDK_CLIENT.read_text(encoding="utf-8")
    calls: list[tuple[str, str]] = []
    for match in EXECUTE.finditer(text):
        args = split_args(text, match.end())
        if len(args) < 2:
            raise SystemExit("execute( 的参数少于两个，解析口径失效")
        # 第一个参数不是字符串字面量的，是 execute 的方法定义本身（`execute(String method, …)`），跳过。
        if not args[0].startswith('"'):
            continue
        method = args[0].strip().strip('"')
        calls.append((method, render_path(args[1])))
    return calls


def contract_ops() -> dict[tuple[str, str], str]:
    spec = yaml.safe_load(SPEC.read_text(encoding="utf-8"))
    ops: dict[tuple[str, str], str] = {}
    for path, item in (spec.get("paths") or {}).items():
        for method in METHODS:
            if not isinstance(item.get(method.lower()), dict):
                continue
            key = (method, norm(path))
            if key in ops:
                raise SystemExit(f"契约里两个路径归一化后相同：{ops[key]} 与 {path}")
            ops[key] = path
    return ops


def grab(path: Path, pattern: str) -> set[str]:
    text = path.read_text(encoding="utf-8")
    return {m.group(1) for m in re.finditer(pattern, text)}


# 每条：（名称, SDK 文件与正则, 后端文件与正则）
PAIRS = [
    (
        "API Key 头名",
        (SDK_CLIENT, r'API_KEY_HEADER\s*=\s*"([^"]+)"'),
        (APP_API_KEY_FILTER, r'HEADER_NAME\s*=\s*"([^"]+)"'),
    ),
    (
        "Webhook 签名前缀",
        (SDK_VERIFIER, r'PREFIX\s*=\s*"([^"]+)"'),
        (APP_DISPATCHER, r'\.header\(\s*"X-Yichen-Signature"\s*,\s*"([^"]+)"\s*\+'),
    ),
    (
        "HMAC 算法",
        (SDK_VERIFIER, r'Mac\.getInstance\(\s*"([^"]+)"\s*\)'),
        (APP_SIGNER, r'Mac\.getInstance\(\s*"([^"]+)"\s*\)'),
    ),
]


def main() -> int:
    ops = contract_ops()
    if len(ops) < MIN_SPEC_OPS:
        print(f"[FAIL] 契约只解析出 {len(ops)} 个操作，少于 {MIN_SPEC_OPS}，脚本读错了结构")
        return 2

    calls = sdk_endpoints()
    if len(calls) < MIN_CALLS:
        print(f"[FAIL] YichenPayClient 只解析出 {len(calls)} 处 execute 调用，少于 {MIN_CALLS}，脚本读错了结构")
        return 2

    problems: list[str] = []
    endpoints: set[tuple[str, str]] = set()
    for method, path in calls:
        if method not in METHODS:
            problems.append(f"YichenPayClient 的 execute 方法写成 {method!r}，不是五种方法与之一（ADR 0183）")
            continue
        endpoints.add((method, path))
        if (method, path) not in ops:
            problems.append(
                f"SDK 调用的 {method} {path} 在契约里没有这个操作：接入方一上线就是 404（ADR 0183）"
            )
    if len(endpoints) < MIN_ENDPOINTS:
        problems.append(f"SDK 只覆盖到 {len(endpoints)} 个端点，少于 {MIN_ENDPOINTS}：解析可能没咬住（ADR 0183）")

    for name, sdk_side, app_side in PAIRS:
        sdk_values = grab(*sdk_side)
        app_values = grab(*app_side)
        if not sdk_values:
            problems.append(f"{name}：SDK 侧抽不到常量（{sdk_side[0].name}），解析口径失效（ADR 0183）")
            continue
        if not app_values:
            problems.append(f"{name}：后端侧抽不到常量（{app_side[0].name}），解析口径失效（ADR 0183）")
            continue
        if sdk_values != app_values:
            problems.append(
                f"{name}两侧不一致：SDK {sorted(sdk_values)} ≠ 后端 {sorted(app_values)}（ADR 0183）"
            )

    parse_problems: list[str] = []
    client_text = SDK_CLIENT.read_text(encoding="utf-8")
    sdk_doc_text = SDK_DOC.read_text(encoding="utf-8") if SDK_DOC.is_file() else ""
    readme_text = README.read_text(encoding="utf-8") if README.is_file() else ""
    if not sdk_doc_text:
        parse_problems.append("docs/sdk.md 缺失或为空，无法核对 SDK 默认参数（ADR 0246）")
    if not readme_text:
        parse_problems.append("README.md 缺失或为空，无法核对 SDK 默认参数（ADR 0246）")

    defaults: dict[str, int] = {}
    for field_name, field_pattern, javadoc_pattern, doc_scale, doc_unit in CLIENT_FIELDS:
        field_match = only_match(
            field_pattern, client_text, f"YichenPayClient.Builder.{field_name} 字段初始化", parse_problems
        )
        javadoc_match = only_match(
            javadoc_pattern, client_text, f"YichenPayClient.Builder.{field_name} Javadoc 默认值", parse_problems
        )
        if field_match is None or javadoc_match is None:
            continue
        if field_match.lastindex == 2:
            code_value = duration_ms(field_match.group(1), field_match.group(2))
        else:
            code_value = int(field_match.group(1))
        defaults[field_name] = code_value
        doc_value = int(javadoc_match.group(1)) * doc_scale
        if doc_value != code_value:
            problems.append(
                f"YichenPayClient.Builder.{field_name} 字段初始化是 {code_value}（毫秒/次基数），"
                f"但 Javadoc 写默认 {javadoc_match.group(1)} {doc_unit}，换算后 {doc_value}（ADR 0246）"
            )

    doc_claims_checked = 0
    doc_retry_match = only_match(SDK_DOC_RETRY, sdk_doc_text, "docs/sdk.md 的 maxRetries 默认值", parse_problems)
    if doc_retry_match is not None:
        doc_claims_checked += 1
        if "maxRetries" in defaults and int(doc_retry_match.group(1)) != defaults["maxRetries"]:
            problems.append(
                f"docs/sdk.md 写 maxRetries 默认 {doc_retry_match.group(1)}，"
                f"与 Builder 字段初始化 {defaults['maxRetries']} 不一致（ADR 0246）"
            )
    doc_backoff_match = only_match(
        SDK_DOC_BACKOFF, sdk_doc_text, "docs/sdk.md 的 retryBackoff 默认值", parse_problems
    )
    if doc_backoff_match is not None:
        doc_claims_checked += 1
        if "retryBackoff" in defaults and int(doc_backoff_match.group(1)) != defaults["retryBackoff"]:
            problems.append(
                f"docs/sdk.md 写 retryBackoff 退避 {doc_backoff_match.group(1)}ms，"
                f"与 Builder 字段初始化 {defaults['retryBackoff']}ms 不一致（ADR 0246）"
            )
    readme_retry_match = only_match(README_RETRY, readme_text, "README.md 的 SDK 默认重试次数", parse_problems)
    if readme_retry_match is not None:
        doc_claims_checked += 1
        if "maxRetries" in defaults and int(readme_retry_match.group(1)) != defaults["maxRetries"]:
            problems.append(
                f"README.md 写 SDK 默认重试 {readme_retry_match.group(1)} 次，"
                f"与 Builder maxRetries 字段初始化 {defaults['maxRetries']} 不一致（ADR 0246）"
            )

    if len(defaults) < MIN_CLIENT_DEFAULTS:
        parse_problems.append(
            f"SDK Builder 默认字段只解析出 {len(defaults)} 个（下限 {MIN_CLIENT_DEFAULTS}），解析口径失效"
        )
    if doc_claims_checked < MIN_DOC_DEFAULT_CLAIMS:
        parse_problems.append(
            f"文档里的 SDK 默认参数声明只解析出 {doc_claims_checked} 处（下限 {MIN_DOC_DEFAULT_CLAIMS}）"
        )

    if parse_problems:
        print(f"[FAIL] SDK 默认参数解析口径失效：{len(parse_problems)} 处（ADR 0246）")
        for parse_problem in parse_problems[:10]:
            print(f"  - {parse_problem}")
        return 2

    if problems:
        print(f"[FAIL] SDK 与后端的协议常量或默认参数不一致：{len(problems)} 处（ADR 0183 / ADR 0246）")
        for problem in problems[:10]:
            print(f"  - {problem}")
        return 1

    print(
        f"[OK] SDK 与后端协议常量两侧一致：{len(calls)} 处 execute 调用、{len(endpoints)} 个端点全部命中契约"
        f"（契约 {len(ops)} 个操作）；{len(PAIRS)} 组字面量对逐组相等"
        "（API Key 头名 / Webhook 签名前缀 / HMAC 算法），两侧均真实抽到"
    )
    print(
        "  SDK 默认参数一致：requestTimeout "
        f"{defaults['requestTimeout']}ms / maxRetries {defaults['maxRetries']} 次 / "
        f"retryBackoff {defaults['retryBackoff']}ms"
        "（Builder 字段初始化、Javadoc、docs/sdk.md、README.md 四处均一致）"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
