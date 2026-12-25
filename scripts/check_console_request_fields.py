#!/usr/bin/env python3
"""控制台写操作的请求体必须三方一致：前端发出的键 == 契约 schema 字段 == 后端 record 字段（ADR 0152）。

前两轮把「路径 + 方法」（ADR 0142 / 0147）与「响应字段」（ADR 0151）守住了，**请求体**这一层仍然
全空：前端 270 例单测把 `http` 全 mock（断言的是自己构造的对象）、`OpenApiContractTest` 只比控制器
映射与路径方法，谁都不看「这个接口收哪些键」。

写错一个键名是**静默**的：Spring 的 `@RequestBody` record 绑定遇到不认识的键**直接忽略**，前端页面
提示成功、后端某个字段是 `null`，或者业务规则按默认值跑。反向也一样：契约写了 `reason`、后端 record
叫 `note`，商户照着文档发 `reason`，被丢进 void。

锚点不用猜名字，只认「方法 + 路径」这三方都有的东西：

1. 前端：`yichen-pay-console/src/api/console.ts` 里每个 `http.post/put/patch/delete` 调用的**第二个实参**
   ——对象字面量直接取键；标识符回溯到所属函数的参数类型（内联对象类型取键，类型名查 `types.ts`，
   `X[]` 取 `X` 的键并要求形态为数组）；`null` / 缺省表示没有请求体。
2. 契约：`docs/openapi.yaml` 该操作 `requestBody` 指向的 schema（数组时取其 `items`），取 `properties` 键。
3. 后端：`@PostMapping` 等方法签名里的 `@RequestBody Type`，`Type` 是该 `record` 的组件名。

三方键集合两两相等、形态（数组 / 对象 / 无体）一致才算通过。只做控制台前缀（开放 API 的前端不在本仓）。

退出码：0 一致，1 有差异（逐条列出是哪一方多 / 少了哪个键）。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
CONSOLE_TS = ROOT / "yichen-pay-console/src/api/console.ts"
TYPES_TS = ROOT / "yichen-pay-console/src/api/types.ts"
HTTP_TS = ROOT / "yichen-pay-console/src/api/http.ts"
SPEC = ROOT / "docs/openapi.yaml"
APP_MAIN = ROOT / "yichen-pay-app/src/main/java"

# 守卫：跌破任一项说明解析器在安静地漏东西，先修解析器再看差异
MIN_CALLS = 80  # 前端解析到的 http 调用数（含 GET）
MIN_WRITE_BODIES = 20  # 判定出「有请求体」的写操作数
MIN_SPEC_BODIES = 20  # 契约里控制台的 requestBody 数
MIN_BACKEND_BODIES = 20  # 后端控制台带 @RequestBody 的映射数

BASE_URL = re.compile(r"baseURL:\s*['\"]([^'\"]+)['\"]")
FUNC = re.compile(r"export\s+(?:async\s+)?function\s+(\w+)\s*\(")
CALL = re.compile(r"http\.(get|post|put|patch|delete)\b[^(]*?\(")
IFACE = re.compile(r"export\s+interface\s+(\w+)(?:<[^>]*>)?(?:\s+extends\s+([\w\s,]+?))?\s*\{", re.DOTALL)
RECORD = re.compile(r"\brecord\s+(\w+)\s*\(")
MAPPING = re.compile(
    r"@(PostMapping|PutMapping|PatchMapping|DeleteMapping)\b"
    r'(?:\(\s*(?:value\s*=\s*|path\s*=\s*)?"([^"]*)"[^)]*\))?([^{;]*?)\{',
    re.DOTALL,
)
ATTR = re.compile(r"@\w+(?:\([^)]*\))?\s*")
SPEC_PATH = re.compile(r"^  (/api/[^\s:]+):\s*$")
SPEC_METHOD = re.compile(r"^    (get|post|put|patch|delete):\s*$")
TEMPLATE = re.compile(r"\$\{[^}]*\}")
# 后端把原始报文当字符串收（渠道通知），不属「结构化请求体」白名单
RAW_BODY_TYPES = {"String"}

# 前端不发、契约与后端仍保留的字段（显式豁免，必须写明理由；豁免没命中差异会被判为失效）
# 结构：{(方法, 归一化路径): (允许前端缺失的字段集合, 理由)}
ALLOWED_FRONTEND_OMIT = {
    ("POST", "/api/console/plans"): (
        {"periodDays"},
        "periodDays 是账期旧字段：ADR 0046 起账期用 periodUnit + periodLength 表达"
        "（PlanController.resolvePeriod 里 periodLength 优先、periodDays 兜底），"
        "控制台表单只发新字段；开放 API 保留旧字段是为了兼容既有外部调用",
    ),
}


def normalize(path: str) -> str:
    path = TEMPLATE.sub("{}", path)
    path = re.sub(r"\{[^}]*\}", "{}", path)
    path = re.sub(r"/+", "/", path)
    if len(path) > 1 and path.endswith("/"):
        path = path[:-1]
    return path


def split_top(text: str) -> list[str]:
    """按顶层逗号 / 分号 / 换行切分（对象类型允许换行分隔字段）。"""
    parts: list[str] = []
    depth = 0
    cur = ""
    for ch in text:
        if ch in "([{<":
            depth += 1
        elif ch in ")]}>":
            depth -= 1
        if (ch in ",;" or ch == "\n") and depth == 0:
            if cur.strip():
                parts.append(cur.strip())
            cur = ""
        else:
            cur += ch
    if cur.strip():
        parts.append(cur.strip())
    return parts


def object_keys(text: str) -> list[str] | None:
    """对象字面量 / 对象类型 → 键列表；不是 `{...}` 返回 None。"""
    text = text.strip()
    if not (text.startswith("{") and text.endswith("}")):
        return None
    keys: list[str] = []
    for part in split_top(text[1:-1]):
        if part.startswith("..."):
            keys.append("...spread")
            continue
        match = re.match(r"^(\w+)\s*[?:]?", part)
        keys.append(match.group(1) if match else "?" + part[:24])
    return keys


def type_keys(type_text: str, interfaces: dict[str, tuple[list[str], list[str]]]) -> tuple[list[str], bool] | None:
    """类型文本 → (键集合, 是否数组)；判定不了返回 None。"""
    type_text = type_text.strip()
    is_array = type_text.endswith("[]")
    if is_array:
        type_text = type_text[:-2].strip()
    literal = object_keys(type_text)
    if literal is not None:
        return literal, is_array
    name = type_text.strip("() ")
    if name in interfaces:
        return merged_fields(name, interfaces), is_array
    return None


def merged_fields(name: str, interfaces: dict[str, tuple[list[str], list[str]]]) -> list[str]:
    """递归合并 extends 的父接口字段。"""
    seen: set[str] = set()
    order: list[str] = []

    def walk(current: str) -> None:
        fields, parents = interfaces.get(current, ([], []))
        for parent in parents:
            if parent in interfaces and parent not in seen:
                seen.add(parent)
                walk(parent)
        for field in fields:
            if field not in order:
                order.append(field)

    walk(name)
    return order


def parse_interfaces() -> dict[str, tuple[list[str], list[str]]]:
    text = TYPES_TS.read_text(encoding="utf-8")
    found: dict[str, tuple[list[str], list[str]]] = {}
    for match in IFACE.finditer(text):
        name = match.group(1)
        parents = [p.strip() for p in re.split(r"[,\s]+", match.group(2) or "") if p.strip()]
        depth = 1
        i = match.end()
        while i < len(text) and depth:
            if text[i] == "{":
                depth += 1
            elif text[i] == "}":
                depth -= 1
            i += 1
        body = text[match.end() : i - 1]
        fields = []
        for line in body.split("\n"):
            field = re.match(r"^\s{2}(\w+)\s*\??\s*:", line)
            if field:
                fields.append(field.group(1))
        found[name] = (fields, parents)
    return found


def base_url() -> str:
    match = BASE_URL.search(HTTP_TS.read_text(encoding="utf-8"))
    if not match:
        sys.exit(f"[FAIL] {HTTP_TS.relative_to(ROOT)} 里找不到 baseURL")
    return match.group(1).rstrip("/")


def frontend_bodies(interfaces: dict[str, tuple[list[str], list[str]]]) -> tuple[dict[tuple[str, str], tuple], int, list[str]]:
    """返回 ({(方法, 路径): (键集合 | None, 是否数组, 出处)}, 总调用数, 无法判定的说明)。"""
    text = CONSOLE_TS.read_text(encoding="utf-8")

    funcs: list[tuple[int, dict[str, str]]] = []
    for match in FUNC.finditer(text):
        i = match.end()
        depth = 1
        while i < len(text) and depth:
            if text[i] == "(":
                depth += 1
            elif text[i] == ")":
                depth -= 1
            i += 1
        params: dict[str, str] = {}
        for param in split_top(text[match.end() : i - 1]):
            typed = re.match(r"^(\w+)\s*\??\s*:\s*(.+)$", param, re.DOTALL)
            if typed:
                params[typed.group(1)] = typed.group(2).strip()
        funcs.append((match.start(), params))

    def params_at(pos: int) -> dict[str, str]:
        best: dict[str, str] = {}
        for start, params in funcs:
            if start < pos:
                best = params
        return best

    prefix = base_url()
    bodies: dict[tuple[str, str], tuple] = {}
    unresolved: list[str] = []
    total = 0
    for match in CALL.finditer(text):
        total += 1
        verb = match.group(1).upper()
        i = match.end()
        depth = 1
        while i < len(text) and depth:
            if text[i] == "(":
                depth += 1
            elif text[i] == ")":
                depth -= 1
            i += 1
        args = split_top(text[match.end() : i - 1])
        if not args:
            continue
        path = normalize(prefix + "/" + args[0].strip().strip("'\"`").lstrip("/"))
        # axios 的 get/delete 第二个参数是 config（不是请求体），只有 post/put/patch 的第二参是 data
        if verb in ("GET", "DELETE"):
            bodies[(verb, path)] = (None, False, where)
            continue
        second = args[1].strip() if len(args) > 1 else ""
        line = text.count("\n", 0, match.start()) + 1
        where = f"console.ts:{line}"
        if second in ("", "null", "undefined"):
            bodies[(verb, path)] = (None, False, where)
            continue
        literal = object_keys(second)
        if literal is not None:
            if "...spread" in literal:
                unresolved.append(f"{where} 的 {verb} {path}：请求体用了展开运算符，静态判定不了")
            bodies[(verb, path)] = (literal, False, where)
            continue
        if re.fullmatch(r"\w+", second):
            type_text = params_at(match.start()).get(second)
            resolved = type_keys(type_text, interfaces) if type_text else None
            if resolved is None:
                unresolved.append(f"{where} 的 {verb} {path}：形参 `{second}` 的类型判定不了")
                continue
            bodies[(verb, path)] = (resolved[0], resolved[1], where)
            continue
        unresolved.append(f"{where} 的 {verb} {path}：第二实参不是标识符或字面量（{second[:40]}）")
    return bodies, total, unresolved


def spec_bodies() -> tuple[dict[tuple[str, str], tuple[str | None, bool, bool]], list[str]]:
    """控制台的每个 (方法, 路径) → (元素 schema 名 | None, 是否数组, 是否必需)；无 requestBody 的不在返回里。"""
    lines = SPEC.read_text(encoding="utf-8").split("\n")
    found: dict[tuple[str, str], tuple[str | None, bool, bool]] = {}
    cur_path: str | None = None
    cur_method: str | None = None
    for index, line in enumerate(lines):
        path_match = SPEC_PATH.match(line)
        if path_match:
            cur_path = normalize(path_match.group(1))
            cur_method = None
            continue
        method_match = SPEC_METHOD.match(line)
        if method_match:
            cur_method = method_match.group(1).upper()
            continue
        if line.strip() != "requestBody:" or not cur_path or not cur_method:
            continue
        is_array = False
        required = True
        ref: str | None = None
        for probe in range(index + 1, min(index + 16, len(lines))):
            if lines[probe].strip() == "required: false":
                required = False
            if "type: array" in lines[probe]:
                is_array = True
            ref_match = re.search(r"\$ref: '#/components/schemas/(\w+)'", lines[probe])
            if ref_match:
                ref = ref_match.group(1)
                break
        found[(cur_method, cur_path)] = (ref, is_array, required)
    return found, lines


def schema_fields(lines: list[str], name: str) -> list[str] | None:
    heads = [i for i, line in enumerate(lines) if line == "    " + name + ":"]
    if not heads:
        return None
    start = heads[0]
    prop = None
    for probe in range(start, min(start + 12, len(lines))):
        if lines[probe].strip() == "properties:":
            prop = probe
            break
    if prop is None:
        return []
    fields: list[str] = []
    for line in lines[prop + 1 :]:
        if not line.strip():
            continue
        indent = len(line) - len(line.lstrip())
        if indent <= 6:
            break
        if indent == 8:
            key = re.match(r"\s{8}(\w+):", line)
            if key:
                fields.append(key.group(1))
    return fields


def backend_records() -> dict[str, list[str]]:
    records: dict[str, list[str]] = {}
    for path in APP_MAIN.rglob("*.java"):
        text = path.read_text(encoding="utf-8")
        for match in RECORD.finditer(text):
            i = match.end()
            depth = 1
            start = i
            while i < len(text) and depth:
                if text[i] == "(":
                    depth += 1
                elif text[i] == ")":
                    depth -= 1
                i += 1
            fields: list[str] = []
            for param in split_top(text[start : i - 1]):
                param = ATTR.sub("", param).strip()
                param = re.sub(r"<[^>]*>", "", param).replace("...", " ")
                tokens = param.split()
                if tokens:
                    fields.append(tokens[-1])
            records.setdefault(match.group(1), fields)
    return records


def backend_bodies() -> dict[tuple[str, str], tuple[str, bool, str]]:
    found: dict[tuple[str, str], tuple[str, bool, str]] = {}
    for path in APP_MAIN.rglob("*Controller.java"):
        text = path.read_text(encoding="utf-8")
        base_match = re.search(r'@RequestMapping\("([^"]*)"\)', text)
        base = base_match.group(1) if base_match else ""
        for match in MAPPING.finditer(text):
            verb = match.group(1)[: -len("Mapping")].upper()
            sub = match.group(2) or ""
            if not sub:
                full = base
            elif sub.startswith("/") or not base:
                full = base + sub
            else:
                full = base + "/" + sub
            body = re.search(
                r"@RequestBody(?:\([^)]*\))?\s+([\w.]+(?:<[\w.,\s]+>)?)\s+\w+\s*[,)]",
                match.group(3),
            )
            if not body:
                continue
            raw = body.group(1)
            inner = re.search(r"<([\w.]+)>", raw)
            is_array = bool(inner)
            type_name = (inner.group(1) if inner else raw).split(".")[-1]
            found[(verb, normalize(full))] = (type_name, is_array, path.name)
    return found


def describe(fields: list[str]) -> str:
    return "[" + ", ".join(fields) + "]" if fields else "[]"


def main() -> int:
    prefix = base_url()
    interfaces = parse_interfaces()
    if not interfaces:
        sys.exit(f"[FAIL] {TYPES_TS.relative_to(ROOT)} 里没有解析到任何 export interface（写法变了？）")

    frontend, total_calls, unresolved = frontend_bodies(interfaces)
    spec, spec_lines = spec_bodies()
    backend = backend_bodies()

    console_spec = {key: value for key, value in spec.items() if key[1].startswith(prefix)}
    console_backend = {key: value for key, value in backend.items() if key[1].startswith(prefix)}
    console_frontend = {key: value for key, value in frontend.items() if key[1].startswith(prefix)}

    problems: list[str] = []
    used_waivers: set[tuple[str, str]] = set()
    optional_bodies: set[tuple[str, str]] = set()
    if total_calls < MIN_CALLS:
        problems.append(f"前端只解析出 {total_calls} 个 http 调用（预期 ≥ {MIN_CALLS}），解析器或写法变了")
    write_bodies = sum(1 for fields, _, _ in console_frontend.values() if fields)
    if write_bodies < MIN_WRITE_BODIES:
        problems.append(f"前端只判定出 {write_bodies} 个带请求体的写操作（预期 ≥ {MIN_WRITE_BODIES}）")
    if len(console_spec) < MIN_SPEC_BODIES:
        problems.append(f"契约里只解析出 {len(console_spec)} 个控制台 requestBody（预期 ≥ {MIN_SPEC_BODIES}）")
    if len(console_backend) < MIN_BACKEND_BODIES:
        problems.append(f"后端只解析出 {len(console_backend)} 个控制台 @RequestBody（预期 ≥ {MIN_BACKEND_BODIES}）")

    # 三方在「有没有请求体」上必须一致
    for key in sorted(set(console_spec) | set(console_backend) | set(console_frontend)):
        verb, path = key
        where = f"{verb} {path}"
        has_spec = key in console_spec
        has_backend = key in console_backend
        has_frontend_body = key in console_frontend and console_frontend[key][0] is not None
        if has_spec != has_backend:
            problems.append(
                f"{where}：契约{'有' if has_spec else '没有'} requestBody，后端{'有' if has_backend else '没有'} @RequestBody"
            )
            continue
        if not has_spec:
            if has_frontend_body:
                problems.append(f"{where}：前端这次调用传了请求体，契约里却没写 requestBody")
            continue

        spec_ref, spec_array, spec_required = console_spec[key]
        if not has_frontend_body:
            if spec_required:
                problems.append(f"{where}：契约与后端都收了请求体，前端这次调用却没传（判成无体）")
            else:
                # 契约声明 required: false（后端同型 @RequestBody(required = false)），前端不传就是合法用法
                optional_bodies.add(key)
            continue

        backend_type, backend_array, controller = console_backend[key]
        frontend_keys, frontend_array, where_ts = console_frontend[key]
        if spec_ref is None:
            continue
        spec_keys = schema_fields(spec_lines, spec_ref)
        if spec_keys is None:
            problems.append(f"{where}：契约 schema `{spec_ref}` 不存在或没有 properties")
            continue
        record_keys = backend_records_cache.get(backend_type)
        if record_keys is None:
            problems.append(f"{where}：后端类型 `{backend_type}`（{controller}）不是 record，无法比对字段")
            continue

        allowed, reason = ALLOWED_FRONTEND_OMIT.get(key, (set(), ""))
        # 豁免登记只看「这些字段前端确实没发」：同一操作还有别的差异时不该顺带报「豁免失效」
        if allowed and allowed <= (set(spec_keys) - set(frontend_keys)) and allowed <= (
            set(record_keys) - set(frontend_keys)
        ):
            used_waivers.add(key)
        # 豁免只作用于「跟前端比」的两对：契约 ↔ 后端仍然逐个字段严格相等
        spec_for_frontend = [field for field in spec_keys if field not in allowed]
        record_for_frontend = [field for field in record_keys if field not in allowed]

        for label, left_name, left, right_name, right in (
            ("契约 ↔ 后端", f"契约 {spec_ref}", spec_keys, f"后端 {backend_type}", record_keys),
            ("契约 ↔ 前端", f"契约 {spec_ref}", spec_for_frontend, f"前端 {where_ts}", frontend_keys),
            ("后端 ↔ 前端", f"后端 {backend_type}", record_for_frontend, f"前端 {where_ts}", frontend_keys),
        ):
            missing = sorted(set(left) - set(right))
            extra = sorted(set(right) - set(left))
            if missing:
                problems.append(f"{where}（{label}）：{left_name} 有 {describe(missing)}，{right_name} 没有")
            if extra:
                problems.append(f"{where}（{label}）：{right_name} 多出 {describe(extra)}，{left_name} 没有")
        if spec_array != backend_array or spec_array != frontend_array:
            problems.append(
                f"{where}：形态不一致（契约数组={spec_array}，后端 List={backend_array}，前端数组={frontend_array}）"
            )

    # 豁免必须仍然命中差异：字段已经补上（或整条操作没了）说明豁免过期，留着会掩盖将来的真差异
    for key, (fields, reason) in ALLOWED_FRONTEND_OMIT.items():
        if key not in used_waivers:
            problems.append(
                f"{key[0]} {key[1]}：豁免已失效——前端已不再缺 {describe(sorted(fields))}，"
                f"请从 ALLOWED_FRONTEND_OMIT 删掉这条（原理由：{reason}）"
            )

    problems.extend(unresolved)

    if problems:
        print(f"[FAIL] 控制台写操作请求体三方不一致，共 {len(problems)} 处：")
        for problem in problems:
            print(f"  - {problem}")
        print("\n确认后端字段：grep -rn 'record .*Request' yichen-pay-app/src/main/java/io/github/rock/yichen/pay/app")
        return 1

    print(
        f"[OK] 控制台写操作请求体三方一致："
        f"契约 {len(console_spec)} 个 requestBody、后端 {len(console_backend)} 个 @RequestBody、"
        f"前端 {write_bodies} 处带体调用，字段两两相等"
    )
    optional = len(optional_bodies)
    waived = len(used_waivers)
    notes = []
    if optional:
        notes.append(f"{optional} 个操作契约声明 required: false（前端不传为合法）")
    if waived:
        notes.append(f"{waived} 条显式豁免（字段清单与理由见 ALLOWED_FRONTEND_OMIT）")
    if notes:
        print("  其中：" + "；".join(notes))
    print(f"  前端共 {total_calls} 个 http 调用，前缀 {prefix}")
    return 0


backend_records_cache: dict[str, list[str]] = {}


if __name__ == "__main__":
    backend_records_cache = backend_records()
    sys.exit(main())
