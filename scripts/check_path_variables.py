#!/usr/bin/env python3
"""校验路径变量在「契约 / 后端」两处写的是同一套名字，且契约自身把 path 参数声明完整。

背景（ADR 0160）：M99（ADR 0147）锁住了「前端调用的方法 + 路径命中契约」，M111（ADR 0159）锁住了
query 参数。但两者都在比对前把路径模板 `{xxx}` 抹成了 `{}` —— 位置对了，名字没人管。

路径变量名的漂移不会让任何构建失败，因为对 HTTP 客户端来说位置才是语义：

  * 契约写 `/api/subscriptions/{id}/payment-methods`、后端写 `{subscriptionId}`：契约与后端各自
    自洽，调用都能通，但同一份契约里 `{id}` 有时是订阅、有时是支付单、有时是退款单，靠位置猜语义。
  * 更危险的是它埋了一颗改名地雷：本仓库 79 处 `@PathVariable` 全部是无参写法，靠「Java 编译参数名
    == 路径模板变量名」绑定。谁照着契约把后端模板从 `{subscriptionId}` 改成 `{id}` 而忘了改变量名，
    Spring 启动不报错、单测多半没覆盖，线上第一次请求才 500。
  * 契约自身也不能漏：模板里有 `{id}` 却没声明 `in: path` 参数，Swagger 校验器与代码生成器都会报错。
    这类声明可以写在 inline `parameters` 里，也可以 `$ref` 到 `components/parameters`，两者都要认。
判定分三段：

  R1 后端内部：方法的路径模板变量 ↔ 该方法的 `@PathVariable` 名字，必须一一对应。
  R2 契约 ↔ 后端：同一「方法 + 路径（归一化后）」的路径变量名**序列**必须相等（顺序也管：
     `/{x}/b/{y}` 与 `/{y}/b/{x}` 位置互换会让语义整个错位）。
  R3 契约内部：模板变量 ↔ 该操作的 `in: path` 参数（inline 与 `$ref` 都要展开）。
  R4 契约命名：路径变量不许叫 `{id}`（ADR 0161：按业务对象命名，orderNo / refundNo / subscriptionId…）。
    这一段是必要的补充而不是重复：R2 只判「两边一致」，两边都写 `{id}` 它照样绿，正是 `{id}` 能长期
    存活的原因。R4 管的是「这个名字本身有没有信息量」。

**前端不单独判（故意的）**：`http.get(`/payments/${id}`)` 的占位个数看起来值得比，但它恒等——
路径归一化后相等（M99 已在守）就意味着段数相等、每段一个 `{}`，占位个数必然相等；反过来占位个数
一变，归一化路径必然不等，M99 先报。至于占位里拼错形参名，`vue-tsc` 直接编译失败。
写一条永真的判定只会让人以为这里被守住了，比不写更糟。

只读脚本，不修改任何文件。CI 在 console job 里运行。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

import yaml

ROOT = Path(__file__).resolve().parent.parent
SPEC = ROOT / "docs/openapi.yaml"
JAVA_ROOT = ROOT / "yichen-pay-app/src/main/java"

# 解析退化的下限
MIN_CONTRACT_OPS = 70
MIN_BACKEND_METHODS = 70

METHODS = ("get", "post", "put", "patch", "delete")
TEMPLATE_VAR = re.compile(r"\{(\w+)(?::[^}]*)?\}")

# R4 黑名单：这些名字不含任何语义，读契约的人只能靠路径前缀反推
MEANINGLESS_VARS = {"id"}

def norm_path(path: str) -> str:
    """把 `{xxx}` 与 `${...}` 都抹成 `{}`，只留位置。"""
    return re.sub(r"\{[^}]*\}", "{}", path)


# ------------------------------------------------------------------ 后端侧

MAPPING = re.compile(r"@(Get|Post|Put|Delete|Patch)Mapping\s*(?:\(([^)]*)\))?(.*?)\{", re.S)
TRAILING_ANNO = re.compile(r"\s*@\w+(?:\([^()]*\))?")
TYPE_AND_VAR = re.compile(r"\s*([\w.<>\[\]]+)\s+(\w+)")


def path_variables(signature: str) -> list[str]:
    """方法签名里 `@PathVariable` 绑定的变量名：显式命名的用注解值，无参写法用 Java 变量名。"""
    out: list[str] = []
    for m in re.finditer(r"@PathVariable\b", signature):
        cursor = m.end()
        attrs = ""
        if signature[cursor : cursor + 1] == "(":
            depth, pos = 0, cursor
            while pos < len(signature):
                if signature[pos] == "(":
                    depth += 1
                elif signature[pos] == ")":
                    depth -= 1
                    if depth == 0:
                        break
                pos += 1
            attrs = signature[cursor + 1 : pos]
            cursor = pos + 1
        rest = signature[cursor:]
        while True:
            skip = TRAILING_ANNO.match(rest)
            if not skip:
                break
            rest = rest[skip.end() :]
        type_var = TYPE_AND_VAR.match(rest)
        if not type_var:
            continue
        named = re.search(r'"([^"]+)"', attrs)
        out.append(named.group(1) if named else type_var.group(2))
    return out


def backend_methods() -> list[tuple[str, str, list[str], list[str], str]]:
    """(方法, 原路径模板, 模板变量, @PathVariable 名字, 文件名)。"""
    out = []
    for java in JAVA_ROOT.rglob("*.java"):
        src = java.read_text(encoding="utf-8")
        prefix_hit = re.search(r'@RequestMapping\("([^"]*)"\)', src)
        prefix = prefix_hit.group(1) if prefix_hit else ""
        for m in MAPPING.finditer(src):
            method = m.group(1).upper()
            args = m.group(2) or ""
            sub_hit = re.search(r'"([^"]*)"', args)
            sub = sub_hit.group(1) if sub_hit else ""
            template = prefix + sub
            template_vars = TEMPLATE_VAR.findall(template)
            bound = path_variables(m.group(3))
            if template_vars or bound:
                out.append((method, template, template_vars, bound, java.name))
    return out


# ------------------------------------------------------------------ 契约侧


def path_param_names(op: dict, components: dict) -> list[str]:
    """操作的 `in: path` 参数名，inline 与 `$ref: '#/components/parameters/X'` 都展开。"""
    names = []
    for param in op.get("parameters") or []:
        if isinstance(param, dict) and "$ref" in param:
            ref = param["$ref"].split("/")[-1]
            resolved = (components.get("parameters") or {}).get(ref) or {}
            if resolved.get("in") == "path":
                names.append(resolved.get("name"))
            continue
        if param.get("in") == "path":
            names.append(param.get("name"))
    return names


def contract_ops() -> dict[tuple[str, str], tuple[str, list[str], list[str]]]:
    """(方法, 归一化路径) -> (原路径, 模板变量, in: path 参数名)。"""
    spec = yaml.safe_load(SPEC.read_text(encoding="utf-8"))
    components = spec.get("components") or {}
    out = {}
    for path, item in spec["paths"].items():
        template_vars = TEMPLATE_VAR.findall(path)
        for method, op in item.items():
            if method not in METHODS or not isinstance(op, dict):
                continue
            out[(method.upper(), norm_path(path))] = (
                path,
                template_vars,
                path_param_names(op, components),
            )
    return out


# ------------------------------------------------------------------ 主流程


def main() -> int:
    backend = backend_methods()
    contract = contract_ops()

    if len(backend) < MIN_BACKEND_METHODS:
        raise SystemExit(f"[FAIL] 后端只解析出 {len(backend)} 个带路径变量的方法（下限 {MIN_BACKEND_METHODS}）")
    with_vars = {k: v for k, v in contract.items() if v[1]}
    if len(with_vars) < MIN_CONTRACT_OPS:
        raise SystemExit(f"[FAIL] 契约只解析出 {len(with_vars)} 个带路径变量的操作（下限 {MIN_CONTRACT_OPS}）")

    problems: list[str] = []

    # R1：后端内部，模板变量 ↔ @PathVariable 名字
    for method, template, template_vars, bound, file in backend:
        if sorted(template_vars) != sorted(bound):
            problems.append(
                f"R1 后端 {method} {template} 的模板变量 {template_vars} 与 @PathVariable {bound} 对不上"
                f"（{file}）：@PathVariable 显式名必须与模板变量一致，名字不符线上就是 500"
            )

    # R2：契约 ↔ 后端，变量名序列
    backend_by_key: dict[tuple[str, str], tuple[str, list[str]]] = {}
    for method, template, template_vars, _bound, _file in backend:
        backend_by_key[(method, norm_path(template))] = (template, template_vars)
    for key, (cpath, cvars, _params) in sorted(contract.items()):
        bside = backend_by_key.get(key)
        if bside is None:
            continue  # 「路径本身就没有」是 M94/M99 的范围，这里只比路径变量的名字
        blend, bvars = bside
        if cvars != bvars:
            problems.append(
                f"R2 {key[0]} 契约 {cpath} 的路径变量 {cvars} 与后端 {blend} 的 {bvars} 不一致"
                f"（位置相同、名字不同：对客户端无感，但语义全靠位置猜，且谁照契约改后端模板就会 500）"
            )

    # R3：契约内部，模板变量 ↔ in: path 参数
    for key, (cpath, cvars, params) in sorted(contract.items()):
        if not cvars:
            continue
        if params != cvars:
            problems.append(
                f"R3 契约 {key[0]} {cpath} 的模板变量 {cvars} 与 in: path 参数 {params} 不一致"
                f"（模板写了却漏声明参数，Swagger 校验器与代码生成器都会报错）"
            )

    # R4：命名要有语义，{id} 不许回来（ADR 0161）
    for key, (cpath, cvars, _params) in sorted(contract.items()):
        for var in cvars:
            if var in MEANINGLESS_VARS:
                problems.append(
                    f"R4 契约 {key[0]} {cpath} 的路径变量 {{{var}}} 没有语义"
                    f"（ADR 0161：按业务对象命名，如 orderNo / refundNo / invoiceId / subscriptionId）"
                )

    if problems:
        print(f"[FAIL] 路径变量在契约、后端、前端对不上，共 {len(problems)} 处：")
        for p in problems:
            print(f"  - {p}")
        return 1

    total_vars = sum(len(v[1]) for v in with_vars.values())
    print(
        f"[OK] 路径变量契约与后端一致：后端 {len(backend)} 个方法、{sum(len(b[3]) for b in backend)} 个 "
        f"@PathVariable 与各自模板逐一对应；契约 {len(with_vars)} 个操作 / {total_vars} 个路径变量与后端同名同序，"
        f"且都已声明 in: path，无一叫 {{id}}"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
