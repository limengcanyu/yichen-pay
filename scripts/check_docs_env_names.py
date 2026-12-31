#!/usr/bin/env python3
"""用户文档里的环境变量名必须命中 application.yml 的占位符（ADR 0227）。

`README.md`、`docs/*.md` 里写着的 `YICHEN_*` / `STRIPE_*` 环境变量名，是部署与排障时照抄的名字。
Spring Boot 对「名字拼错、根本没有这个占位符」的环境变量既不报错也不告警，只是当它不存在、
继续用 yml 默认值：

  * 文档写 `YICHEN_WEBHOOK_ENABLE=true`（少一个 D），运维照抄导出，Webhook 仍是关的；
  * 文档写 `YICHEN_RATE_LIMIT_MERCHANT_REQUESTS_PER_MINUTE` 多一个 S，商户配额仍是 0；
  * yml 把某个占位符改名，文档里的旧 ENV 名不会让任何构建失败；
  * 文档写 `STRIPE_SECRET_KEYY`，Stripe 渠道永远不可用。

ADR 0182 / 0211 / 0212 各守一处：README 的环境变量名、quickstart 的配置表、compose 的变量拼写，
但 `docs/operations.md`、`docs/api.md`、`docs/sdk.md`、`docs/security-audit.md` 里的 ENV 名没有守卫。
本脚本扫全部面向使用者的文档（`README.md` + `docs/*.md`；`docs/adr/` 与 `CHANGELOG.md` 是历史记录
不纳入），要求每个 ENV token 都能在 `application.yml` 的 `${ENV:...}` 占位符里找到。

判定：

  R1 文档 → yml：每个 `YICHEN_*` / `STRIPE_*` token 必须是 `application.yml` 的占位符名；
  R2 反例豁免：`YICHEN_API_KYE` 是 `docs/operations.md` 里说明「拼错会怎样」的故意反例，只允许
     恰好出现 1 次；与文档其它处出现同名（≥ 2 次）或该句被删（0 次）都报红；
  R3 自证下限（ADR 0165）：含 ENV 的文档 ≥ 5、出现次数 ≥ 80、唯一名 ≥ 30、yml 占位符 ≥ 60；
     解析退化 / 缺失文件 / 低于下限退出码 2，名称不一致或反例豁免次数不对退出码 1。

只读脚本，不修改任何文件。第 70 个脚本 `check_docs_env_names.py`，CI 在 docs job 里运行
（紧随 README 示例守卫）。
退出码：0 全部一致；1 存在不一致；2 解析退化。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
YML = ROOT / "yichen-pay-app/src/main/resources/application.yml"
README = ROOT / "README.md"
DOCS_DIR = ROOT / "docs"

ENV_PLACEHOLDER = re.compile(r"\$\{((?:YICHEN|STRIPE)_[A-Z0-9_]+):")
DOC_TOKEN = re.compile(r"\b((?:YICHEN|STRIPE)_[A-Z0-9_]+)\b")

EXEMPT = {
    "YICHEN_API_KYE": (
        1,
        "docs/operations.md 的故意反例：说明 compose 把 YICHEN_API_KEY 拼错时的静默后果",
    ),
}

MIN_FILES = 5
MIN_OCCURRENCES = 80
MIN_UNIQUE = 30
MIN_KNOWN = 60


def main() -> int:
    if not YML.exists() or not README.exists():
        print("[FAIL] 缺少 application.yml 或 README.md", file=sys.stderr)
        return 2

    try:
        known = set(ENV_PLACEHOLDER.findall(YML.read_text(encoding="utf-8")))
    except OSError as exc:
        print(f"[FAIL] 读取 application.yml 失败：{exc}", file=sys.stderr)
        return 2
    if not known:
        print("[FAIL] application.yml 里一个 YICHEN_/STRIPE_ 占位符都没解析到", file=sys.stderr)
        return 2

    files = [README] + sorted(DOCS_DIR.glob("*.md"))
    if any(not f.exists() for f in files):
        print("[FAIL] 文档文件读取前已消失", file=sys.stderr)
        return 2

    problems: list[str] = []
    occurrences = 0
    unique: set[str] = set()
    files_with_tokens = 0
    exemption_hits = {token: 0 for token in EXEMPT}

    for path in files:
        rel = path.relative_to(ROOT).as_posix()
        text = path.read_text(encoding="utf-8")
        file_tokens = 0
        for lineno, line in enumerate(text.splitlines(), 1):
            for match in DOC_TOKEN.finditer(line):
                token = match.group(1)
                occurrences += 1
                file_tokens += 1
                unique.add(token)
                if token in EXEMPT:
                    exemption_hits[token] += 1
                elif token not in known:
                    problems.append(
                        f"{rel}:{lineno} 写了 `{token}`，但 application.yml 里没有 "
                        f"`${{{token}:...}}` 占位符（Spring 会静默忽略该环境变量）"
                    )
        if file_tokens:
            files_with_tokens += 1

    for token, (expected, why) in EXEMPT.items():
        actual = exemption_hits[token]
        if actual != expected:
            problems.append(
                f"反例豁免 `{token}`（{why}）应恰好出现 {expected} 次，实测 {actual} 次；"
                "豁免只允许这一句故意反例"
            )
        if token in known:
            problems.append(f"反例豁免 `{token}` 已出现在 application.yml 里，请移除这条豁免")

    if problems:
        for problem in problems:
            print(f"[FAIL] {problem}")
        print(f"[FAIL] 文档环境变量名与 yml 占位符不一致：{len(problems)} 处")
        return 1

    if (
        files_with_tokens < MIN_FILES
        or occurrences < MIN_OCCURRENCES
        or len(unique) < MIN_UNIQUE
        or len(known) < MIN_KNOWN
    ):
        print(
            "[FAIL] 自证下限不足："
            f"含 ENV 文档 {files_with_tokens}（应 ≥ {MIN_FILES}）/ "
            f"出现 {occurrences}（应 ≥ {MIN_OCCURRENCES}）/ "
            f"唯一名 {len(unique)}（应 ≥ {MIN_UNIQUE}）/ "
            f"yml 占位符 {len(known)}（应 ≥ {MIN_KNOWN}）",
            file=sys.stderr,
        )
        return 2

    exempt_note = f"（含 {len(EXEMPT)} 个反例豁免）" if EXEMPT else ""
    print(
        "[OK] 用户文档里的环境变量名全部命中 application.yml 占位符："
        f"{files_with_tokens} 个文件 / {occurrences} 处 / {len(unique)} 个唯一名{exempt_note} / "
        f"{len(known)} 个 yml 占位符"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
