#!/usr/bin/env python3
"""校验控制台「商户不存在」只有一个出口，且这个出口是 404。

背景（ADR 0193）：同一条件（商户号写错）在 9 个按商户写的控制台入口上给出三种结果——
`createUser` / `createApiKey` 抛 `IllegalArgumentException`（400）、Webhook 与结算抛
`NoSuchElementException`（404）、`POST /api/console/plans` 一处不判（外键违约 → 500）。
判定本身也被手抄了五种形态：两份私有 `requireMerchant`、五处内联 `merchantExists`、
两处「UPDATE 影响 0 行」，外加一处 trim 不一致。

判定分六段：

  R1 单点实现：`merchantExists(` 只允许出现在 `ConsoleAdminRepository` 与 `ConsoleSupport`；
     控制台控制器里出现即 FAIL（顺带禁止再养出私有 `requireMerchant`）。
  R2 结构覆盖：登记表里每个写入口的方法体里必须出现 `ConsoleSupport.requireMerchant(`。
  R3 反向不漏：控制台目录下每个写方法，参数里有 `@PathVariable("merchantId")`，
     或 `@RequestBody` 的类型声明了 `merchantId` 组件，就必须出现在登记表里。
  R4 出口形态：`ConsoleSupport.requireMerchant` 必须抛 `NoSuchElementException`，
     不得抛 `IllegalArgumentException` / `ResponseStatusException`；
     `ApiExceptionHandler` 必须把 `NoSuchElementException` 映射到 404。
  R5 契约：登记表每个入口在 `docs/openapi.yaml` 里必须声明 `404`。
  R6 自证计数（ADR 0165）：登记的入口数必须 ≥ 9，且每条都能在源码里解析到对应方法、
     在契约里解析到对应操作；任何一项为 0 不许报 OK。

只读脚本，不修改任何文件。CI 在 console job 里运行。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

import yaml

ROOT = Path(__file__).resolve().parents[1]
SPEC = ROOT / "docs" / "openapi.yaml"
JAVA_ROOT = ROOT / "yichen-pay-app" / "src" / "main" / "java"
CONSOLE_DIR = JAVA_ROOT / "io" / "github" / "rock" / "yichen" / "pay" / "app" / "console"
SUPPORT = CONSOLE_DIR / "ConsoleSupport.java"
ADMIN_REPO = CONSOLE_DIR / "ConsoleAdminRepository.java"
HANDLER = JAVA_ROOT / "io" / "github" / "rock" / "yichen" / "pay" / "app" / "api" / "ApiExceptionHandler.java"
VIEWS = CONSOLE_DIR / "ConsoleViews.java"

# (文件, java 方法名, http 方法, 契约路径)。路径参数与请求体两种来源都在这里。
REGISTRY = [
    ("ConsoleMerchantController.java", "updateMerchantStatus", "post", "/api/console/merchants/{merchantId}/status"),
    ("ConsoleMerchantController.java", "updateMerchantQuota", "post", "/api/console/merchants/{merchantId}/quota"),
    ("ConsoleMerchantController.java", "createApiKey", "post", "/api/console/merchants/{merchantId}/api-keys"),
    ("ConsoleMerchantController.java", "createUser", "post", "/api/console/users"),
    ("ConsoleWebhookController.java", "updateWebhookConfig", "put", "/api/console/merchants/{merchantId}/webhook"),
    ("ConsoleSettlementController.java", "generate", "post", "/api/console/settlements"),
    (
        "ConsoleSettlementMonthStatementController.java",
        "generate",
        "post",
        "/api/console/settlements/monthly/statements",
    ),
    (
        "ConsoleSettlementMonthStatementController.java",
        "generateBatch",
        "post",
        "/api/console/settlements/monthly/statements/batch",
    ),
    ("ConsolePlanController.java", "create", "post", "/api/console/plans"),
]

MIN_ENTRIES = 9
WRITE_MAPPING = re.compile(r"@(Post|Put|Patch|Delete)Mapping\b")
MERCHANT_PATH_VAR = re.compile(r'@PathVariable\(\s*"merchantId"\s*\)')
REQUEST_BODY_TYPE = re.compile(r"@RequestBody\s*(?:\([^)]*\)\s*)?([A-Z][\w.]*)\s+\w+")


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


def find_method_body(src: str, name: str) -> str | None:
    """按方法名找方法体（含括号内的签名，不含签名本身）。"""
    pattern = re.compile(r"\b" + re.escape(name) + r"\s*\(")
    for m in pattern.finditer(src):
        # 排除调用点：方法声明前面应该是返回类型（标识符或空白或 `>`）
        before = src[: m.start()].rstrip()
        if not before or before[-1] in ";{}=":
            continue
        # 配平参数括号
        i = m.end() - 1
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
                    break
            i += 1
        j = src.find("{", i)
        if j < 0:
            continue
        body = src[j : match_brace(src, j)]
        return body
    return None


def method_signature(src: str, name: str) -> str | None:
    """返回方法从上一个注解/分号/花括号到方法体 `{` 之间的文本。"""
    pattern = re.compile(r"\b" + re.escape(name) + r"\s*\(")
    for m in pattern.finditer(src):
        before = src[: m.start()].rstrip()
        if not before or before[-1] in ";{}=":
            continue
        start = max(before.rfind(";"), before.rfind("}"), before.rfind("{"))
        i = m.end() - 1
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
                    break
            i += 1
        return src[start + 1 : i + 1]
    return None


def record_components(src: str) -> dict[str, str]:
    """record 名 → 组件列表文本。"""
    out: dict[str, str] = {}
    for m in re.finditer(r"\brecord\s+(\w+)\s*\((.*?)\)\s*\{", src, re.DOTALL):
        out[m.group(1)] = m.group(2)
    return out


# ------------------------------------------------------------------ 各段判定


def read(path: Path) -> str:
    return path.read_text(encoding="utf-8")


def check_single_implementation(problems: list[str]) -> None:
    allowed = {ADMIN_REPO, SUPPORT}
    for path in sorted(CONSOLE_DIR.glob("*.java")):
        if path in allowed:
            continue
        text = read(path)
        if "merchantExists(" in text:
            problems.append(f"R1 {path.name} 直接调用了 merchantExists，必须走 ConsoleSupport.requireMerchant")
        if re.search(r"\bprivate\s+\w+\s+requireMerchant\s*\(", text):
            problems.append(f"R1 {path.name} 自己养了一份 requireMerchant，必须复用 ConsoleSupport 的那一份")
    if "merchantExists(" not in read(ADMIN_REPO):
        problems.append("R1 ConsoleAdminRepository 里应有 merchantExists 的真实实现")


def check_structure(problems: list[str]) -> int:
    covered = 0
    for file_name, method, _http, _path in REGISTRY:
        path = CONSOLE_DIR / file_name
        if not path.exists():
            problems.append(f"R2 登记的文件不存在: {file_name}")
            continue
        body = find_method_body(read(path), method)
        if body is None:
            problems.append(f"R2 {file_name} 里找不到方法 {method}")
            continue
        if "ConsoleSupport.requireMerchant(" not in body:
            problems.append(f"R2 {file_name}#{method} 没有调用 ConsoleSupport.requireMerchant")
            continue
        covered += 1
    return covered


def check_reverse(problems: list[str]) -> int:
    components = record_components(read(VIEWS))
    known = {(file_name, method) for file_name, method, _h, _p in REGISTRY}
    scanned = 0
    for path in sorted(CONSOLE_DIR.glob("*.java")):
        text = read(path)
        for m in WRITE_MAPPING.finditer(text):
            rest = text[m.end() :]
            decl = re.search(r"\bpublic\s+[^;{]*?\b(\w+)\s*\(", rest, re.DOTALL)
            if not decl:
                continue
            method = decl.group(1)
            signature = method_signature(text, method)
            if signature is None:
                continue
            needs_guard = False
            if MERCHANT_PATH_VAR.search(signature):
                needs_guard = True
            for body_type in REQUEST_BODY_TYPE.findall(signature):
                simple = body_type.rsplit(".", 1)[-1]
                if "merchantId" in components.get(simple, ""):
                    needs_guard = True
            if not needs_guard:
                continue
            scanned += 1
            if (path.name, method) not in known:
                problems.append(
                    f"R3 {path.name}#{method} 以 merchantId 为参数写数据，但没登记在脚本的 REGISTRY 里"
                )
    return scanned


def check_helper_form(problems: list[str]) -> None:
    text = read(SUPPORT)
    body = find_method_body(text, "requireMerchant")
    if body is None:
        problems.append("R4 ConsoleSupport 里找不到 requireMerchant")
        return
    if "NoSuchElementException" not in body:
        problems.append("R4 requireMerchant 必须抛 NoSuchElementException（→ 404）")
    for banned in ("IllegalArgumentException", "ResponseStatusException"):
        if banned in body:
            problems.append(f"R4 requireMerchant 不得抛 {banned}：同一条件不该有第二种状态码")
    if "trim()" not in body or "return id;" not in body:
        problems.append("R4 requireMerchant 必须返回 trim 归一化后的 id")

    handler = read(HANDLER)
    m = re.search(r"@ExceptionHandler\(NoSuchElementException\.class\)(.{0,400})", handler, re.DOTALL)
    if not m or "NOT_FOUND" not in m.group(1):
        problems.append("R4 ApiExceptionHandler 必须把 NoSuchElementException 映射到 404")


def check_contract(problems: list[str]) -> int:
    spec = yaml.safe_load(SPEC.read_text(encoding="utf-8"))
    paths = spec.get("paths", {})
    checked = 0
    for _file, _method, http, path in REGISTRY:
        operation = (paths.get(path) or {}).get(http)
        if operation is None:
            problems.append(f"R5 契约里找不到操作: {http.upper()} {path}")
            continue
        responses = operation.get("responses") or {}
        if "404" not in responses and 404 not in responses:
            problems.append(f"R5 {http.upper()} {path} 契约没声明 404（后端会返回它）")
            continue
        checked += 1
    return checked


def main() -> int:
    problems: list[str] = []
    check_single_implementation(problems)
    covered = check_structure(problems)
    scanned = check_reverse(problems)
    check_helper_form(problems)
    declared = check_contract(problems)

    if problems:
        print(f"[FAIL] 控制台「商户不存在」的判定没有收敛到唯一出口，共 {len(problems)} 处：")
        for p in problems:
            print(f"  - {p}")
        return 1

    if len(REGISTRY) < MIN_ENTRIES:
        print(f"[FAIL] 登记表只有 {len(REGISTRY)} 条，少于下界 {MIN_ENTRIES}（空真保护）")
        return 1
    if covered != len(REGISTRY) or declared != len(REGISTRY) or scanned < MIN_ENTRIES:
        print(
            f"[FAIL] 自证计数不达标：登记 {len(REGISTRY)} / 源码命中 {covered} / 契约声明 {declared}"
            f" / 反向扫到 {scanned}（均需 ≥ {MIN_ENTRIES}）"
        )
        return 1

    print(
        f"[OK] {len(REGISTRY)} 个按商户写的控制台入口统一经 ConsoleSupport.requireMerchant 判存在："
        f"源码命中 {covered} 个、契约声明 404 的 {declared} 个、反向扫到 {scanned} 个，"
        f"merchantExists 只出现在 ConsoleAdminRepository 与 ConsoleSupport，出口是唯一的"
        f" NoSuchElementException → 404"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
