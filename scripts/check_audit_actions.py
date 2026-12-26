#!/usr/bin/env python3
"""校验审计动作名在「后端 / 前端 / 契约」三处说的是同一套名字。

背景（ADR 0162）：审计日志是这套系统里唯一「事后追责」的凭据，动作名是纯字符串，
三处各自独立地提到它：

  * 后端：`ConsoleAuditRecorder.record(auth, action, targetType, targetId, merchantId, detail)`
    的第 2 个参数，44 个调用点、42 个不同动作，全是裸字符串字面量。
  * 前端 `AuditLogView.vue`：`ACTION_OPTIONS` 同时当筛选下拉与表格中文标签。
  * 契约 `AuditLogRow.action`：`type: string` + `example`。

任一处漂移都不报错，但后果都是静默的：

  * 后端有、前端没有 → 审计页显示原始串（`SUBSCRIPTION_CANCEL`），运营看不懂；
    更实质的是 `el-select` 是固定选项，**下拉里没有的动作根本筛不出来**。
  * 前端有、后端没有 → 死选项，选了永远返回空列表，用的人以为「这段时间没人做过」。
  * 契约不给枚举 → SDK 使用者只能照抄字符串，抄错也没人拦。

判定分四段：

  R1 后端 → 前端：后端每个动作都必须有中文标签。
  R2 前端 → 后端：前端标签表里不许有后端没有的动作（死选项）。
  R3 契约 ↔ 后端：`AuditLogRow.action` 的 enum 必须与后端动作集合相等。
  R4 形状：动作名必须 `^[A-Z][A-Z0-9_]*$`。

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
CONSOLE_VIEW = ROOT / "yichen-pay-console/src/views/AuditLogView.vue"

# 解析退化的下限：动作名一少就说明正则没咬住，宁可红也不静默通过。
# 只对后端设下限：前端数量少是「真缺口」，交给 R1 逐个报出来才是准确的错误信息
# （下限设得比真实值高，会把「缺 35 个标签」误报成「解析没咬住」）。
MIN_ACTIONS = 30
MIN_OPTIONS = 1

ACTION_SHAPE = re.compile(r"^[A-Z][A-Z0-9_]*$")
RECORD_CALL = re.compile(r"auditRecorder\s*\.\s*record\s*\(")
# 前端标签表的一条：{ value: 'X', label: '中文' }
OPTION_ITEM = re.compile(r"\{\s*value:\s*'([A-Z][A-Z0-9_]*)'\s*,\s*label:\s*'([^']*)'\s*\}")


def split_top_level(args: str) -> list[str]:
    """按顶层逗号切参数：括号/方括号/花括号里的逗号不算。"""
    parts: list[str] = []
    depth = 0
    cur = ""
    for ch in args:
        if ch in "([{":
            depth += 1
        elif ch in ")]}":
            depth -= 1
        if ch == "," and depth == 0:
            parts.append(cur.strip())
            cur = ""
        else:
            cur += ch
    parts.append(cur.strip())
    return parts


def backend_actions() -> dict[str, set[str]]:
    """动作 → 出现的文件名集合。"""
    actions: dict[str, set[str]] = {}
    for java in sorted(JAVA_ROOT.rglob("*.java")):
        src = java.read_text()
        for m in RECORD_CALL.finditer(src):
            i = m.end()
            depth = 1
            start = i
            while i < len(src) and depth:
                if src[i] == "(":
                    depth += 1
                elif src[i] == ")":
                    depth -= 1
                i += 1
            args = split_top_level(src[start : i - 1])
            if len(args) < 2:
                continue
            raw = args[1]
            lit = re.fullmatch(r'"([^"]*)"', raw.strip())
            if not lit:
                # 不是字面量（常量/变量）时无法静态判定，记成特殊标记让 R4 报出来
                actions.setdefault("<非字面量:%s>" % raw.strip(), set()).add(java.name)
                continue
            actions.setdefault(lit.group(1), set()).add(java.name)
    return actions


def frontend_options() -> dict[str, str]:
    """动作 → 中文标签。"""
    text = CONSOLE_VIEW.read_text()
    return {m.group(1): m.group(2) for m in OPTION_ITEM.finditer(text)}


def contract_enum() -> list[str]:
    spec = yaml.safe_load(SPEC.read_text())
    row = spec["components"]["schemas"]["AuditLogRow"]
    enum = row["properties"]["action"].get("enum")
    return list(enum) if enum else []


def main() -> int:
    backend = backend_actions()
    options = frontend_options()
    enum = contract_enum()

    if len(backend) < MIN_ACTIONS:
        raise SystemExit(f"[FAIL] 后端只解析出 {len(backend)} 个审计动作（下限 {MIN_ACTIONS}），正则可能没咬住")
    if len(options) < MIN_OPTIONS:
        raise SystemExit(f"[FAIL] 前端只解析出 {len(options)} 个动作标签（下限 {MIN_OPTIONS}），解析可能没咬住")

    problems: list[str] = []

    # R4：形状（先判，非字面量也在这里暴露）
    for action, files in backend.items():
        if not ACTION_SHAPE.match(action):
            problems.append(
                f"R4 后端动作 {action!r} 不符合 ^[A-Z][A-Z0-9_]*$（{', '.join(sorted(files))}）："
                f"形状是命名一致性的下限，请改成大写常量写法"
            )

    literal_backend = {a for a in backend if ACTION_SHAPE.match(a)}

    # R1：后端 → 前端
    for action in sorted(literal_backend - set(options)):
        where = ", ".join(sorted(backend[action]))
        problems.append(
            f"R1 后端有动作 {action}（{where}）但前端 ACTION_OPTIONS 没有标签："
            f"审计页会显示原始串，且筛选下拉里没有它、这条动作筛不出来"
        )

    # R2：前端 → 后端
    for action, label in sorted(options.items()):
        if action not in literal_backend:
            problems.append(
                f"R2 前端标签 {action}（「{label}」）在后端没有任何登记点："
                f"死选项，选中后永远返回空列表而页面不报错"
            )

    # R3：契约 ↔ 后端
    if not enum:
        problems.append(
            "R3 契约 AuditLogRow.action 没有 enum（ADR 0162）：SDK 使用者只能照抄字符串，抄错没人拦"
        )
    else:
        missing = sorted(literal_backend - set(enum))
        extra = sorted(set(enum) - literal_backend)
        for a in missing:
            problems.append(f"R3 后端动作 {a} 没写进契约 AuditLogRow.action 的 enum")
        for a in extra:
            problems.append(f"R3 契约 enum 里的 {a} 在后端没有任何登记点")

    if problems:
        print(f"[FAIL] 审计动作名三处对不上，共 {len(problems)} 处：")
        for p in problems:
            print(f"  - {p}")
        return 1

    print(
        f"[OK] 审计动作名三方一致：后端 {len(literal_backend)} 个动作全部有前端中文标签与契约 enum 值；"
        f"前端 {len(options)} 项无死选项；契约 enum {len(enum)} 值与后端相等；形状均符合 ^[A-Z][A-Z0-9_]*$"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
