#!/usr/bin/env python3
"""控制台前端调用的接口路径必须存在于 OpenAPI 契约（ADR 0142）。

前端单测全部 mock 了 `http`：`console.ts` 里的路径拼错、或后端改了路径前缀而前端没跟，
`sit` / `lint` / `type-check` / `build` 一律通过，只有真机点页面才会 404。后端那一侧有
`OpenApiContractTest` 守着「控制器映射 ↔ 契约」双向一致，但没人守「前端 ↔ 契约」。

校验方式：从 `src/api/http.ts` 读 `baseURL`（不写死 `/api/console`），扫 `src/api/*.ts` 里所有
`http.get/post/put/patch/delete(...)` 的路径字面量，把 `${...}` 归一化成 `{}` 再拼上 baseURL，
要求每个结果都能在 `docs/openapi.yaml` 的 `paths` 里找到同名（同样归一化）的条目。

反向不查：契约里的接口不一定都被控制台用到（开放 API 是给商户系统的）。

退出码：0 全部命中；1 存在契约里没有的路径。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
API_DIR = ROOT / "yichen-pay-console/src/api"
HTTP_TS = API_DIR / "http.ts"
SPEC = ROOT / "docs/openapi.yaml"

BASE_URL = re.compile(r"baseURL:\s*['\"]([^'\"]+)['\"]")
# 泛型参数可能嵌套（`http.get<PageResult<ConsolePayment>>(...)`），所以用「吃到第一个左括号」而不是
# `<[^>]*>`：后者遇到 `>>` 会回溯失败，静默漏掉所有分页接口。
CALL = re.compile(r"http\.(get|post|put|patch|delete)\b[^(]*?\(\s*([`'\"])(.*?)\2", re.DOTALL)
# openapi.yaml 的 paths 是顶格 yaml：路径键缩进 2 空格
SPEC_PATH = re.compile(r"^  (/api/[^\s:]+):\s*$", re.MULTILINE)
# 模板变量：`${encodeURIComponent(id)}` / `${merchantId}` / 反引号里的任意表达式
TEMPLATE = re.compile(r"\$\{[^}]*\}")


def normalize(path: str) -> str:
    """把模板变量与契约里的具名路径参数统一成 `{}`，并抹平斜杠差异。"""
    path = TEMPLATE.sub("{}", path)
    path = re.sub(r"\{[^}]*\}", "{}", path)
    path = re.sub(r"/+", "/", path)
    if len(path) > 1 and path.endswith("/"):
        path = path[:-1]
    return path


def spec_paths() -> set[str]:
    return {normalize(item) for item in SPEC_PATH.findall(SPEC.read_text(encoding="utf-8"))}


def base_url() -> str:
    match = BASE_URL.search(HTTP_TS.read_text(encoding="utf-8"))
    if not match:
        sys.exit(f"[FAIL] {HTTP_TS.relative_to(ROOT)} 里找不到 baseURL")
    return match.group(1).rstrip("/")


def calls() -> list[tuple[str, str, int]]:
    """返回 (方法, 归一化路径, 行号) 列表。"""
    found: list[tuple[str, str, int]] = []
    for path in sorted(API_DIR.glob("*.ts")):
        text = path.read_text(encoding="utf-8")
        for match in CALL.finditer(text):
            line = text.count("\n", 0, match.start()) + 1
            found.append((match.group(1).upper(), normalize(match.group(3)), line))
    return found


def main() -> int:
    documented = spec_paths()
    if not documented:
        sys.exit(f"[FAIL] {SPEC.relative_to(ROOT)} 里没有解析到任何路径（正则或格式变了？）")

    calls_found = calls()
    if not calls_found:
        sys.exit(f"[FAIL] {API_DIR.relative_to(ROOT)} 里没有解析到任何 http 调用（正则或写法变了？）")

    prefix = base_url()
    problems: list[str] = []
    for method, path, line in calls_found:
        full = normalize(prefix + "/" + path.lstrip("/"))
        if full not in documented:
            problems.append(f"console.ts:{line} 的 {method} {full} 不在 docs/openapi.yaml 的 paths 里")

    if problems:
        print(f"[FAIL] {len(problems)} 处前端路径在契约里找不到：")
        for item in problems:
            print(f"  - {item}")
        print("\n确认后端映射：grep -rn 'Mapping(\"/' yichen-pay-app/src/main/java/io/github/rock/yichen/pay/app/console")
        return 1

    methods = sorted({method for method, _, _ in calls_found})
    print(
        f"[OK] {len(calls_found)} 处控制台调用（{'/'.join(methods)}）全部命中契约："
        f"{len({path for _, path, _ in calls_found})} 个不同路径，前缀 {prefix}"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
