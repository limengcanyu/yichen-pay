#!/usr/bin/env python3
"""校验控制台每个写入口都留了审计痕迹（ADR 0195）。

背景：`audit_log` 是这套系统里唯一「事后追责」的凭据，而它只记录「有人主动写了审计」的动作。
M147 之前 47 个控制台写入口里有 4 个完全不写：`POST /api/console/merchants`（建商户）、
`POST /api/console/users`（建用户，带密码）、`POST /api/console/auth/login`、
`POST /api/console/auth/logout`。前两条是最敏感的账号生命周期入口，后两条决定了「谁在什么时候
进过控制台、又是什么时候主动退出的」。

这四处都不会报错：写接口照常返回 201 / 200 / 204，审计页筛「新建商户」「登录」只有空结果，
用的人会以为「这段时间没人做过」——和 ADR 0162 里「前端有、后端没有 → 死选项」是同一个静默失效，
只是这次连动作都没登记，连标签表和契约都对不上。

已有的守卫不覆盖这里：`check_audit_actions.py` 守的是「已登记的动作用得对不对」（三方一致、
无死动作、不跨资源），新增写入口最自然的写法就是不写审计，它一句话都不会说。

判定分六段：

  R1 覆盖：控制台目录下每个写映射（POST/PUT/PATCH/DELETE）的方法体里，必须出现
     `auditRecorder.record(`；扫到写映射却一条审计都没有就是 FAIL。
  R2 形状：`record` 的第 2 个实参必须是 `AuditAction.<CONST>`，不许退回裸字符串
     （裸串拼错编译通过、`check_audit_actions.py` 也认不出来，等于绕开 ADR 0171）。
  R3 单条：一个方法体只许记一条审计。多条会让「动作 ↔ 资源」的配对失去可校验性
     （ADR 0171 的 R6 是按「动作 → 单一 targetType」判的），确实需要两条时进 R4 的豁免表并写明理由。
  R4 豁免表：默认必须为空；每条豁免都要写明理由，且必须真的命中一个写入口（命不中同样报错，
     防止豁免表变成永久藏污纳垢的地方）。
  R5 自证计数（ADR 0165）：解析到的写映射数必须 ≥ MIN_WRITES，且 R1 的覆盖数必须与它相等——
     任何一侧为 0 都不许报 OK，扫描退化成「一条都没匹配上」时宁可红。
  R6 交叉：`record` 引用的每个动作都必须真的声明在 `AuditAction` 枚举里；缺一个就说明这个方法
     记了一个前端标签表和契约都不认识的动作，审计页会印原始串、下拉里也筛不出来。

只读脚本，不修改任何文件。CI 在 console job 里运行。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
JAVA_ROOT = ROOT / "yichen-pay-app/src/main/java"
CONSOLE_DIR = JAVA_ROOT / "io/github/rock/yichen/pay/app/console"
ENUM_FILE = CONSOLE_DIR / "AuditAction.java"

# 解析退化的下限：写入口一少就说明正则没咬住（ADR 0165）。
MIN_WRITES = 40

WRITE_MAPPING = re.compile(r"@(Post|Put|Patch|Delete)Mapping\b")
RECORD_CALL = re.compile(r"auditRecorder\s*\.\s*record\s*\(")
ENUM_REF = re.compile(r"^AuditAction\s*\.\s*([A-Z][A-Z0-9_]*)(?:\s*\(\s*\)|\s*\.\s*name\s*\(\s*\))?$")
ENUM_CONST = re.compile(r"^[ \t]{2,}([A-Z][A-Z0-9_]*)[ \t]*(?:,)?[ \t]*$", re.M)

# (文件, 方法名, 理由)。默认必须为空：豁免意味着「这个写入口有意不留痕」，需要一句话说清为什么。
EXEMPTIONS: list[tuple[str, str, str]] = []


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


def record_actions(body: str) -> tuple[list[str], list[str]]:
    """返回 (动作列表, 形状有问题的实参原文)。"""
    actions: list[str] = []
    bad: list[str] = []
    for m in RECORD_CALL.finditer(body):
        close = match_paren(body, m.end() - 1)
        args = split_args(body[m.end() : close - 1])
        if len(args) < 2:
            bad.append("实参不足两个")
            continue
        second = args[1].strip()
        hit = ENUM_REF.match(second)
        if hit:
            actions.append(hit.group(1))
        else:
            bad.append(second.replace("\n", " ")[:60])
    return actions, bad


def enum_constants() -> set[str]:
    return set(ENUM_CONST.findall(ENUM_FILE.read_text(encoding="utf-8")))


def write_endpoints() -> list[tuple[Path, str, str]]:
    """扫控制台下所有写映射：(文件, 方法名, 方法体)。"""
    found: list[tuple[Path, str, str]] = []
    for path in sorted(CONSOLE_DIR.glob("*.java")):
        text = path.read_text(encoding="utf-8")
        for m in WRITE_MAPPING.finditer(text):
            rest = text[m.end() :]
            decl = re.search(r"\bpublic\s+[^;{]*?\b(\w+)\s*\(", rest, re.DOTALL)
            if not decl:
                continue
            name = decl.group(1)
            body = find_method_body(text, name)
            if body is None:
                continue
            found.append((path, name, body))
    return found


# ------------------------------------------------------------------ 各段判定


def check_coverage(
    endpoints: list[tuple[Path, str, str]], problems: list[str]
) -> tuple[set[tuple[str, str]], list[str]]:
    exempt = {(file_name, method) for file_name, method, _reason in EXEMPTIONS}
    covered: set[tuple[str, str]] = set()
    referenced: list[str] = []
    for path, name, body in endpoints:
        key = (path.name, name)
        actions, bad = record_actions(body)
        for raw in bad:
            problems.append(f"R2 {path.name}#{name} 的第 2 个实参不是 AuditAction.<CONST>：{raw}")
        if not RECORD_CALL.search(body):
            if key not in exempt:
                problems.append(
                    f"R1 {path.name}#{name} 是写入口却没有 auditRecorder.record(...)（ADR 0195）"
                )
            continue
        if len(RECORD_CALL.findall(body)) > 1 and key not in exempt:
            problems.append(
                f"R3 {path.name}#{name} 记了多条审计：动作与资源的配对会失去可校验性，"
                "确需多条请进 EXEMPTIONS 并写明理由"
            )
        if key not in exempt:
            covered.add(key)
        referenced.extend(actions)
    return covered, referenced


def check_exemptions(
    endpoints: list[tuple[Path, str, str]], problems: list[str]
) -> None:
    real = {(path.name, name) for path, name, _body in endpoints}
    for file_name, method, reason in EXEMPTIONS:
        if not reason.strip():
            problems.append(f"R4 豁免 {file_name}#{method} 没有写明理由")
        if (file_name, method) not in real:
            problems.append(f"R4 豁免 {file_name}#{method} 命不中任何写入口，是死条目")


def main() -> int:
    problems: list[str] = []
    endpoints = write_endpoints()
    covered, referenced = check_coverage(endpoints, problems)
    check_exemptions(endpoints, problems)

    if len(endpoints) < MIN_WRITES:
        problems.append(
            f"R5 只解析到 {len(endpoints)} 个写入口（下限 {MIN_WRITES}）：多半是正则没咬住，不许报 OK"
        )
    if len(covered) != len(endpoints) - len(EXEMPTIONS):
        problems.append(
            f"R5 覆盖数 {len(covered)} 与写入口数 {len(endpoints)} 减豁免数 {len(EXEMPTIONS)} 不等"
        )

    constants = enum_constants()
    if not constants:
        problems.append("R6 AuditAction 枚举一个常量都没解析到，扫描失效")
    for action in sorted(set(referenced)):
        if action not in constants:
            problems.append(f"R6 调用了 AuditAction.{action}，但枚举里没有这个常量")

    if problems:
        for p in problems:
            print(f"[FAIL] {p}")
        return 1

    print(
        f"[OK] 控制台写入口全部留痕：{len(endpoints)} 个写映射、{len(covered)} 个有审计、"
        f"豁免 {len(EXEMPTIONS)} 条（均写明理由且真的命中）；每条审计的第 2 个实参都是 "
        f"AuditAction.<CONST>，每个方法只记一条；引用的 {len(set(referenced))} 个动作都在 "
        f"AuditAction 的 {len(constants)} 个常量里"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
