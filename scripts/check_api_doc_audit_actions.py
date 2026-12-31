#!/usr/bin/env python3
r"""API 文档端点说明里的审计动作必须与后端实际记录一致（ADR 0228）。

`docs/api.md` 端点表的「说明」列手写着一批审计动作承诺：`写审计 \`PAYMENT_CLOSE\``、
`写 \`PLAN_REPRICE\``、`写 \`MANUAL_REVIEW_MARK\``。它和后端控制器里的
`auditRecorder.record(..., AuditAction.X, ...)` 是两份独立事实：

  * 文档写了 `PLAN_REPRICE`，控制器实际记录的是另一个**合法**动作（改名/复用了别的常量）：
    M114 的 `check_audit_actions.py` 只守三方集合与死动作，不会发现这里对不上；
  * 文档把动作名拼成 `PLAN_REPRICEE`（不在枚举里）：审计页筛选按真实动作名，文档写的名字永远查不到；
  * 文档表格漏写某个写入口的审计动作：运营看 API 参考时不知道这个入口会留痕，审计故障排查少一条线索；
  * 端点说明里声称写某个动作，但该端点实际是只读查询（例如抄错行）：文档说会写审计，后端不会。

ADR 0162 / 0171 守审计动作在「后端 / 前端 / 契约」三方一致，ADR 0195 守每个控制台写入口
真的留痕，都没有比对 **docs/api.md 端点表** 里写出来的动作名。

判定：

  R1 端点表逐行：每行（方法 + 路径）如果匹配控制台映射，说明里出现的审计动作声明集合必须等于
     该端点实际记录的动作集合（双向：漏写、写错、声称写但实际不写都报）；
  R2 全篇声明可溯源：`docs/api.md` 全文每处 `写审计 \`X\`` / `写 \`X\`` 的 X 必须是
     `AuditAction` 枚举里的常量；
  R3 自证下限（ADR 0165）：docs 端点行 ≥ 60、匹配控制台映射 ≥ 30、带动作控制台端点 ≥ 12、
     表格动作声明 ≥ 12、全篇声明 ≥ 18、AuditAction 枚举 ≥ 30、控制台映射 ≥ 80；
     解析退化 / 低于下限退出码 2，不一致退出码 1。

只读脚本，不修改任何文件。第 71 个脚本 `check_api_doc_audit_actions.py`，CI 在 console job 里运行
（紧随 `check_audit_actions.py`）。
退出码：0 全部一致；1 存在不一致；2 解析退化。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(Path(__file__).resolve().parent))

import check_api_doc_contract as api_doc  # noqa: E402
import check_audit_actions as audit_actions  # noqa: E402
import check_console_tenant_scope as tenant_scope  # noqa: E402
import check_console_write_audit as write_audit  # noqa: E402

DOC = ROOT / "docs/api.md"

# 端点表行：| `POST` | `/api/...` | 说明 |
ROW = re.compile(r"^\|\s*`([A-Z]+)`\s*\|\s*`([^`]+)`\s*\|\s*(.*?)\s*\|\s*$")
# 审计动作声明：`写审计 `X`` 或 `写 `X``（只认整词大写，不把 `JE-MANUAL-<单号>` 当动作）
CLAIM = re.compile(r"写(?:审计)?\s*`([A-Z][A-Z0-9_]*)`")

MIN_DOC_ROWS = 60
MIN_CONSOLE_ROWS = 30
MIN_ACTION_ROWS = 12
MIN_TABLE_CLAIMS = 12
MIN_ALL_CLAIMS = 18
MIN_ENUM = 30
MIN_ENDPOINTS = 80


def doc_table_rows(text: str) -> list[tuple[str, str, str]]:
    rows: list[tuple[str, str, str]] = []
    for line in text.splitlines():
        hit = ROW.match(line)
        if not hit:
            continue
        method, raw_path, desc = hit.groups()
        path = raw_path.split("?", 1)[0]
        rows.append((method, path, desc))
    return rows


def main() -> int:
    try:
        enum = audit_actions.enum_constants()
        endpoints = tenant_scope.read_endpoints()
        text = DOC.read_text(encoding="utf-8")
    except (OSError, ValueError) as exc:
        print(f"[FAIL] 解析失败：{exc}", file=sys.stderr)
        return 2

    if not enum or len(endpoints) < MIN_ENDPOINTS:
        print(
            f"[FAIL] 解析退化：AuditAction 枚举 {len(enum)} 个、控制台映射 {len(endpoints)} 个，"
            f"低于下限（枚举 ≥ 1、映射 ≥ {MIN_ENDPOINTS}）",
            file=sys.stderr,
        )
        return 2

    actual: dict[tuple[str, str], set[str]] = {}
    for ep in endpoints:
        actions, bad = write_audit.record_actions(str(ep["body"]))
        if bad:
            print(
                f"[FAIL] {ep['file']}#{ep['method']} 的 auditRecorder.record 实参形状异常：{bad}",
                file=sys.stderr,
            )
            return 2
        key = (str(ep["http"]).upper(), api_doc.norm(str(ep["path"])))
        if key in actual:
            print(f"[FAIL] 控制台映射重复：{key}", file=sys.stderr)
            return 2
        actual[key] = set(actions)

    rows = doc_table_rows(text)
    if len(rows) < MIN_DOC_ROWS:
        print(
            f"[FAIL] docs/api.md 只解析出 {len(rows)} 行端点，少于 {MIN_DOC_ROWS}，脚本读错了结构",
            file=sys.stderr,
        )
        return 2

    problems: list[str] = []
    console_rows = 0
    action_rows = 0
    table_claims = 0

    for method, path, desc in rows:
        key = (method, api_doc.norm(path))
        claims = set(CLAIM.findall(desc))
        table_claims += len(CLAIM.findall(desc))
        if key not in actual:
            if any(tok in enum for tok in claims):
                problems.append(
                    f"docs/api.md 的 {method} {path} 说明写了审计动作 "
                    f"{sorted(claims)}，但控制台里没有这个端点映射"
                )
            continue
        console_rows += 1
        recorded = actual[key]
        if recorded:
            action_rows += 1
        missing = sorted(recorded - claims)
        extra = sorted((claims & enum) - recorded)
        if missing:
            problems.append(
                f"docs/api.md 的 {method} {path} 没有写出后端实际记录的审计动作 "
                f"{missing}（后端：{sorted(recorded)}）"
            )
        if extra:
            problems.append(
                f"docs/api.md 的 {method} {path} 声称写审计动作 {extra}，"
                f"但后端该端点实际记录 {sorted(recorded) or '无'}（说明与代码漂移）"
            )

    all_claims = 0
    for lineno, line in enumerate(text.splitlines(), 1):
        for token in CLAIM.findall(line):
            all_claims += 1
            if token not in enum:
                problems.append(
                    f"docs/api.md:{lineno} 的审计动作 `{token}` 不在 AuditAction 枚举里"
                    "（拼错或已删除；审计页按真实动作名筛选，照文档查永远查不到）"
                )

    if problems:
        for problem in problems:
            print(f"[FAIL] {problem}")
        print(f"[FAIL] docs/api.md 的审计动作陈述与代码不一致：{len(problems)} 处")
        return 1

    if (
        len(rows) < MIN_DOC_ROWS
        or console_rows < MIN_CONSOLE_ROWS
        or action_rows < MIN_ACTION_ROWS
        or table_claims < MIN_TABLE_CLAIMS
        or all_claims < MIN_ALL_CLAIMS
        or len(enum) < MIN_ENUM
    ):
        print(
            "[FAIL] 自证下限不足："
            f"docs 端点行 {len(rows)}（应 ≥ {MIN_DOC_ROWS}）/ "
            f"匹配控制台映射 {console_rows}（应 ≥ {MIN_CONSOLE_ROWS}）/ "
            f"带动作控制台端点 {action_rows}（应 ≥ {MIN_ACTION_ROWS}）/ "
            f"表格动作声明 {table_claims}（应 ≥ {MIN_TABLE_CLAIMS}）/ "
            f"全篇声明 {all_claims}（应 ≥ {MIN_ALL_CLAIMS}）/ "
            f"AuditAction 枚举 {len(enum)}（应 ≥ {MIN_ENUM}）",
            file=sys.stderr,
        )
        return 2

    print(
        "[OK] docs/api.md 的审计动作陈述与后端实际记录一致："
        f"{len(rows)} 行端点 / {console_rows} 个匹配控制台映射 / {action_rows} 个带动作端点 / "
        f"{table_claims} 条表格声明 / {all_claims} 处全篇声明 / "
        f"{len(enum)} 个 AuditAction 枚举 / {len(endpoints)} 个控制台映射"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
