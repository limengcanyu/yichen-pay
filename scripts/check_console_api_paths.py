#!/usr/bin/env python3
"""控制台前端调用的每个「HTTP 方法 + 路径」都必须命中 OpenAPI 契约（ADR 0142 / ADR 0147）。

前端单测全部 mock 了 `http`：`console.ts` 里的路径拼错、方法用错，或后端改了路径前缀而前端没跟，
`sit` / `lint` / `type-check` / `build` 一律通过，只有真机点页面才会 404 / 405。后端那一侧有
`OpenApiContractTest` 守着「控制器映射 ↔ 契约」双向一致，但没人守「前端 ↔ 契约」。

校验方式：从 `src/api/http.ts` 读 `baseURL`（不写死 `/api/console`），扫 `src/api/*.ts` 里所有
`http.get/post/put/patch/delete(...)` 的路径字面量，把 `${...}` 归一化成 `{}` 再拼上 baseURL，
要求「方法 + 路径」这个二元组能在 `docs/openapi.yaml` 的 `paths` 下找到同名方法。

ADR 0142 只查了路径存在性，ADR 0147 补上方法：`http.get('/…/rerun')` 调一个只声明了 `post`
的路径，路径检查通过、运行时是 405。

反向不查：契约里的接口不一定都被控制台用到（开放 API 是给商户系统的）。

退出码：0 全部命中；1 存在契约里没有的操作，或路径存在但方法不匹配。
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
# openapi.yaml 的 paths 是顶格 yaml：路径键缩进 2 空格、方法键缩进 4 空格
SPEC_PATH = re.compile(r"^  (/api/[^\s:]+):\s*$")
SPEC_METHOD = re.compile(r"^    (get|post|put|patch|delete):\s*$")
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


def spec_operations() -> tuple[set[tuple[str, str]], dict[str, set[str]]]:
    """返回 ({(方法, 路径)}, {路径: {方法}})；路径已归一化。"""
    operations: set[tuple[str, str]] = set()
    by_path: dict[str, set[str]] = {}
    current: str | None = None
    for raw in SPEC.read_text(encoding="utf-8").split("\n"):
        path_match = SPEC_PATH.match(raw)
        if path_match:
            current = normalize(path_match.group(1))
            by_path.setdefault(current, set())
            continue
        method_match = SPEC_METHOD.match(raw)
        if method_match and current:
            method = method_match.group(1).upper()
            operations.add((method, current))
            by_path[current].add(method)
    return operations, by_path


def base_url() -> str:
    match = BASE_URL.search(HTTP_TS.read_text(encoding="utf-8"))
    if not match:
        sys.exit(f"[FAIL] {HTTP_TS.relative_to(ROOT)} 里找不到 baseURL")
    return match.group(1).rstrip("/")


def calls() -> list[tuple[str, str, int, str]]:
    """返回 (方法, 归一化路径, 行号, 文件名) 列表。"""
    found: list[tuple[str, str, int, str]] = []
    for path in sorted(API_DIR.glob("*.ts")):
        text = path.read_text(encoding="utf-8")
        for match in CALL.finditer(text):
            line = text.count("\n", 0, match.start()) + 1
            found.append((match.group(1).upper(), normalize(match.group(3)), line, path.name))
    return found


def main() -> int:
    documented, by_path = spec_operations()
    if not documented:
        sys.exit(f"[FAIL] {SPEC.relative_to(ROOT)} 里没有解析到任何「方法 + 路径」（正则或格式变了？）")
    # 每条路径至少有一个方法：出现空方法集合说明方法键的缩进/写法变了，解析器在安静地漏东西，
    # 此时报「方法不匹配」会把锅甩给前端（实测过一次：把 `^    get:` 的缩进改掉后 56 处全被误判）
    empty_paths = sorted(path for path, methods in by_path.items() if not methods)
    if empty_paths:
        print(f"[FAIL] 契约里 {len(empty_paths)} 个路径下没有解析到任何 HTTP 方法（缩进或写法变了？）：")
        for path in empty_paths[:10]:
            print(f"  - {path}")
        if len(empty_paths) > 10:
            print(f"  … 另外 {len(empty_paths) - 10} 个")
        return 1

    calls_found = calls()
    if not calls_found:
        sys.exit(f"[FAIL] {API_DIR.relative_to(ROOT)} 里没有解析到任何 http 调用（正则或写法变了？）")

    prefix = base_url()
    missing: list[str] = []
    wrong_method: list[str] = []
    for method, path, line, filename in calls_found:
        full = normalize(prefix + "/" + path.lstrip("/"))
        if (method, full) in documented:
            continue
        if full in by_path:
            allowed = "/".join(sorted(by_path[full]))
            wrong_method.append(f"{filename}:{line} 的 {method} {full}：路径存在，但契约里只声明了 {allowed}")
        else:
            missing.append(f"{filename}:{line} 的 {method} {full} 不在 docs/openapi.yaml 的 paths 里")

    if missing or wrong_method:
        if missing:
            print(f"[FAIL] {len(missing)} 处前端路径在契约里找不到：")
            for item in missing:
                print(f"  - {item}")
        if wrong_method:
            print(f"[FAIL] {len(wrong_method)} 处前端方法与该路径声明的不一致（运行时 405）：")
            for item in wrong_method:
                print(f"  - {item}")
        print("\n确认后端映射：grep -rn 'Mapping(\"/' yichen-pay-app/src/main/java/io/github/rock/yichen/pay/app/console")
        return 1

    methods = sorted({method for method, _, _, _ in calls_found})
    operations = {(method, path) for method, path, _, _ in calls_found}
    console_ops = {op for op in documented if op[1].startswith(prefix)}
    print(
        f"[OK] {len(calls_found)} 处控制台调用（{'/'.join(methods)}）全部命中契约："
        f"{len(operations)} 个「方法 + 路径」，覆盖 {len({p for _, p, _, _ in calls_found})} 个路径 / "
        f"契约里控制台的 {len(console_ops)} 个操作，前缀 {prefix}"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
