#!/usr/bin/env python3
"""校验 SDK 与后端之间的协议常量两侧一致（ADR 0183）。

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
 结构守卫：execute 调用数 ≥ 3，端点集合 ≥ 3（防空真，ADR 0165）。

只读脚本，不修改任何文件。CI 在 console job 里运行。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

import yaml

ROOT = Path(__file__).resolve().parent.parent
SPEC = ROOT / "docs/openapi.yaml"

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

EXECUTE = re.compile(r"\bexecute\s*\(")
TOKEN = re.compile(r'"(?:[^"\\]|\\.)*"|[A-Za-z_][A-Za-z0-9_]*\s*\([^()]*\)|[A-Za-z_][A-Za-z0-9_]*|\+')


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

    if problems:
        print(f"[FAIL] SDK 与后端的协议常量不一致：{len(problems)} 处（ADR 0183）")
        for problem in problems[:10]:
            print(f"  - {problem}")
        return 1

    print(
        f"[OK] SDK 与后端协议常量两侧一致：{len(calls)} 处 execute 调用、{len(endpoints)} 个端点全部命中契约"
        f"（契约 {len(ops)} 个操作）；{len(PAIRS)} 组字面量对逐组相等"
        "（API Key 头名 / Webhook 签名前缀 / HMAC 算法），两侧均真实抽到"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
