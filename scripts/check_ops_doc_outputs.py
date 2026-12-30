#!/usr/bin/env python3
"""运维文档里复述的校验脚本「当前输出 / 当前实测」必须与脚本实跑一致（ADR 0217）。

`docs/operations.md` 多处把某个 `scripts/check_*.py` 的 `[OK]` 输出或「当前实测」数字抄进了正文：
配置叶子键数、占位符数、compose 变量数、默认值比对结果、配置键三方一致的叶子数、控制台按钮与
状态字面量计数、脚本登记簿的总数 / job 分布 / 序号区间 / 退役条数。这些数字是**手抄的第二事实**：
源数据、脚本或 CI 接线一改，脚本自己会红、文档不会跟着变，也没有任何构建会失败：

  - yml 里加了一个叶子键，正文仍写「共 101 个叶子」；
  - compose 里新增一个 `${NAME}` 占位符，正文仍写「yml 共 68 个占位符」；
  - 前端加了一个按钮 / 一句 `.status === 'X'`，正文的「154 个按钮 / 54 处状态字面量」原地不动；
  - 给 docs job 放一个脚本，登记簿的总数与 `docs` / `console` 分布仍是旧值。

判定八段，只读不写：

  R1 `docs/operations.md` 里「当前 `[OK] N 个 yml 叶子键…`」的整段引用 == `check_config_keys.py`
     实跑输出（去空白与反引号后比较，数字与措辞都要一致）；
  R2 「当前 `app` 的 N 个变量全部命中，yml 共 M 个占位符」的两个数 == `check_compose_env.py`
     第一段输出的 `app` 环境变量数与 yml 的 `${NAME}` 占位符数；
  R3 正文里贴出的 `[OK] 比较了 N 个变量：…` 整行 == `check_compose_env.py` 第二段实跑输出；
  R4 正文里贴出的 `[OK] 配置键三方一致：…（ADR 0201）` 整段 == `check_config_defaults.py`
     实跑输出（跨行与缩进压平后比较）；
  R5 「当前实测：N 个按钮 / … / M 个已登记状态域」六个数字 == `check_console_button_states.py`
     实跑输出里的六个计数；
  R6 「当前实测：N 个脚本，`docs` job X 个 + `console` job Y 个；引入 ADR 点名 N/N；
     序号 A–B 连续、最大 B = 总数；K 条退役登记」九个数 == 脚本登记簿的实际事实
     （总数与点名数读 `check_script_registry.py` 实跑输出，job 分布 / 序号 / 退役数复用它的
     `ci_jobs` / `ORDINAL` / `RETIRED` 单一来源）；
  R7 六个句式必须各命中**恰好一次**（0 次＝措辞被改、2 次＝复制了一份，守卫失去锚点直接判红）；
  R8 自证下限（ADR 0165）：依赖脚本必须返回 0（拿不到单一来源输出退出码 2），各输出解析出的
     数字不得低于下限（叶子 ≥ 60、占位符 ≥ 40、按钮 ≥ 80、状态字面量 ≥ 20、状态域 ≥ 15、
     脚本 ≥ 55、序号声明 ≥ 20），解析退化退出码 2；业务不一致退出码 1。

只读脚本，不修改任何文件。第 60 个脚本 `check_ops_doc_outputs.py`，CI 在 docs job 里运行。
退出码：0 全部一致；1 存在不一致；2 依赖脚本失败或解析退化。
"""

from __future__ import annotations

import re
import subprocess
import sys
from collections import Counter
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SCRIPTS = ROOT / "scripts"
sys.path.insert(0, str(SCRIPTS))
import check_script_registry as registry  # noqa: E402  脚本总数 / job 分布 / 序号 / 退役登记单一来源（ADR 0209）

OPS_DOC = ROOT / "docs/operations.md"

MIN_KEYS_LEAVES = 60
MIN_KEYS_PLACEHOLDERS = 40
MIN_COMPOSE_VARS = 10
MIN_COMPOSE_PLACEHOLDERS = 40
MIN_DEFAULTS_KEYS = 60
MIN_DEFAULTS_LEAVES = 60
MIN_DEFAULTS_ANNOTATION_KEYS = 40
MIN_DEFAULTS_TABLE_ROWS = 60
MIN_BUTTONS = 80
MIN_HANDLERS = 8
MIN_MANUAL = 8
MIN_NOT_TRANSITIONS = 5
MIN_LITERALS = 20
MIN_DOMAINS = 15
MIN_REGISTRY_SCRIPTS = 55
MIN_ORDINALS = 20

# R1：正文里以行内代码引用 check_config_keys 的整段 [OK] 输出
CLAIM_KEYS = re.compile(r"当前\s*`(\[OK\]\s*\d+\s*个\s*yml\s*叶子键[^`]*?)`", re.DOTALL)
ACTUAL_KEYS = re.compile(
    r"^\[OK\]\s*(\d+)\s*个\s*yml\s*叶子键.*?占位符/条件注解\s*(\d+)\s*个键，"
    r"`@ConfigurationProperties`\s*(\d+)\s*个前缀；(\d+)\s*个无默认值占位符",
    re.MULTILINE,
)

# R2：正文里的 compose 变量数 / 占位符数（改写句）
CLAIM_COMPOSE = re.compile(r"当前\s*`app`\s*的\s*(\d+)\s*个变量全部命中，yml\s*共\s*(\d+)\s*个占位符")
ACTUAL_COMPOSE = re.compile(
    r"`app`\s*服务的\s*(\d+)\s*个环境变量[^\n]*?yml\s*共\s*(\d+)\s*个\s*\$\{NAME\}\s*占位符"
)

# R3：正文里贴出的默认值比对 [OK] 行
CLAIM_COMPARE = re.compile(r"\[OK\]\s*比较了\s*\d+\s*个变量：[^\n]*")
ACTUAL_COMPARE = re.compile(r"^\[OK\]\s*比较了\s*\d+\s*个变量：[^\n]*$", re.MULTILINE)

# R4：正文里贴出的配置键三方一致 [OK] 段（跨行）
CLAIM_DEFAULTS = re.compile(r"\[OK\]\s*配置键三方一致：[^`]*?（ADR 0201）")
ACTUAL_DEFAULTS_NUMS = re.compile(
    r"yml\s*(\d+)\s*个\s*yichen\s*键（共\s*(\d+)\s*个叶子）.*?"
    r"注解\s*(\d+)\s*个键全部在\s*yml\s*有定义；配置参考表\s*(\d+)\s*行"
)

# R5：正文里的控制台按钮状态六个计数
CLAIM_BUTTONS = re.compile(
    r"当前实测：(\d+)\s*个按钮\s*/\s*(\d+)\s*个状态推进按钮\s*/\s*(\d+)\s*条人工迁移\s*/"
    r"\s*(\d+)\s*个不动状态按钮\s*/\s*(\d+)\s*处状态字面量\s*/\s*(\d+)\s*个已登记状态域"
)
ACTUAL_BUTTONS = re.compile(
    r"控制台\s*(\d+)\s*个按钮里，\s*(\d+)\s*个状态推进按钮覆盖\s*(\d+)\s*条人工迁移[^\n]*?"
    r"(\d+)\s*个不动状态的按钮已显式登记；\s*(\d+)\s*处状态字面量全部落在\s*(\d+)\s*个已登记状态域内"
)

# R6：正文里的脚本登记簿实测
CLAIM_REGISTRY = re.compile(
    r"当前实测：(\d+)\s*个脚本，`docs`\s*job\s*(\d+)\s*个\s*\+\s*`console`\s*job\s*(\d+)\s*个；"
    r"引入 ADR 点名\s*(\d+)/(\d+)；序号\s*(\d+)[\u2013-](\d+)\s*连续、\s*最大\s*(\d+)\s*=\s*总数；"
    r"(\d+)\s*条退役登记"
)
ACTUAL_REGISTRY_TOTAL = re.compile(r"脚本\s+(\d+)\s+个；")
ACTUAL_REGISTRY_NAMED = re.compile(r"引入 ADR 点名：(\d+)/(\d+)")
ACTUAL_REGISTRY_ORDINALS = re.compile(r"序号：(\d+)\s*条现役声明，最大\s*(\d+)\s*=\s*脚本总数")


def read(path: Path) -> str:
    if not path.exists():
        sys.exit(f"[FAIL] 缺少文件：{path.relative_to(ROOT)}")
    return path.read_text(encoding="utf-8")


def strip_ws(text: str) -> str:
    """去掉反引号与全部空白：Markdown 行内代码与脚本单行输出在中文语境下可比。"""
    return re.sub(r"\s+", "", text.replace("`", ""))


def one_line(text: str) -> str:
    """压成单行，仅用于报错展示。"""
    return " ".join(text.split())


def run_script(name: str, errors: list[str]) -> str:
    path = SCRIPTS / f"{name}.py"
    proc = subprocess.run(
        [sys.executable, "-B", str(path)],
        cwd=ROOT,
        capture_output=True,
        text=True,
        timeout=120,
    )
    if proc.returncode != 0:
        errors.append(
            f"依赖脚本 `{name}` 返回 {proc.returncode}，拿不到单一来源输出："
            f"{(proc.stdout or proc.stderr).strip()[:400]}"
        )
        return ""
    return proc.stdout


def single(pattern: re.Pattern[str], text: str, label: str, problems: list[str]) -> re.Match[str] | None:
    """句式必须命中恰好一次；0 次＝措辞被改、2 次＝复制了一份，都让守卫失去锚点。"""
    matches = list(pattern.finditer(text))
    if len(matches) != 1:
        problems.append(f"{label}：`{pattern.pattern}` 命中 {len(matches)} 次（应为 1 次）——措辞变了要同步改脚本")
        return None
    return matches[0]


def registry_facts(stdout: str) -> dict[str, object]:
    """脚本登记簿的十个数：总数 / job 分布 / 点名 / 序号区间与最大 / 退役条数。"""
    m_total = ACTUAL_REGISTRY_TOTAL.search(stdout)
    m_named = ACTUAL_REGISTRY_NAMED.search(stdout)
    m_ord = ACTUAL_REGISTRY_ORDINALS.search(stdout)
    if not (m_total and m_named and m_ord):
        raise ValueError("check_script_registry.py 的 [OK] 输出格式变了，解析不到脚本数 / 点名 / 序号")
    total = int(m_total.group(1))
    named, named_total = int(m_named.group(1)), int(m_named.group(2))
    seen, first = registry.ci_jobs(registry.read(registry.CI))
    job_counts = Counter(first.values())
    ords: dict[str, set[int]] = {}
    for path in registry.DOC_FILES:
        if not path.exists():
            continue
        for m in registry.ORDINAL.finditer(registry.read(path)):
            ords.setdefault(m.group(2), set()).add(int(m.group(1)))
    live = {name: nums for name, nums in ords.items() if name not in registry.RETIRED}
    numbers = sorted({n for nums in live.values() for n in nums})
    if not numbers:
        raise ValueError("文档里一条「第 N 个脚本」都没解析到")
    lo, hi = numbers[0], numbers[-1]
    continuous = numbers == list(range(lo, hi + 1)) and all(len(nums) == 1 for nums in live.values())
    return {
        "total": total,
        "named": named,
        "named_total": named_total,
        "docs": job_counts.get("docs", 0),
        "console": job_counts.get("console", 0),
        "ci_calls": sum(len(v) for v in seen.values()),
        "ord_lo": lo,
        "ord_hi": hi,
        "ord_decls": len(live),
        "ord_max": int(m_ord.group(2)),
        "contiguous": continuous,
        "retired": len(registry.RETIRED),
    }


def main() -> int:
    doc = read(OPS_DOC)

    # ---- 依赖脚本实跑（R8：返回码非 0 说明前提不成立，不能把失败当 OK） ----
    dep_errors: list[str] = []
    out_keys = run_script("check_config_keys", dep_errors)
    out_compose = run_script("check_compose_env", dep_errors)
    out_defaults = run_script("check_config_defaults", dep_errors)
    out_buttons = run_script("check_console_button_states", dep_errors)
    out_registry = run_script("check_script_registry", dep_errors)
    if dep_errors:
        print("[FAIL] 依赖脚本自身失败，拿不到单一来源输出：")
        for item in dep_errors:
            print(f"  - {item}")
        return 2

    # ---- 解析实际输出（R8：解析不到下限 → 解析退化 exit 2） ----
    m_keys = ACTUAL_KEYS.search(out_keys)
    if not m_keys:
        print("[FAIL] `check_config_keys.py` 的输出格式变了，解析不到叶子键 / 占位符 / 前缀 / 无默认值占位符")
        return 2
    keys_actual = tuple(int(g) for g in m_keys.groups())
    if (
        keys_actual[0] < MIN_KEYS_LEAVES
        or keys_actual[1] < MIN_KEYS_PLACEHOLDERS
        or keys_actual[2] < 1
        or keys_actual[3] < 1
    ):
        print(f"[FAIL] check_config_keys 输出解析到的数字低于自证下限：{keys_actual}")
        return 2

    m_compose = ACTUAL_COMPOSE.search(out_compose)
    if not m_compose:
        print("[FAIL] `check_compose_env.py` 的输出格式变了，解析不到 `app` 变量数 / ${NAME} 占位符数")
        return 2
    compose_actual = tuple(int(g) for g in m_compose.groups())
    if compose_actual[0] < MIN_COMPOSE_VARS or compose_actual[1] < MIN_COMPOSE_PLACEHOLDERS:
        print(f"[FAIL] check_compose_env 输出解析到的数字低于自证下限：{compose_actual}")
        return 2

    m_compare = ACTUAL_COMPARE.search(out_compose)
    if not m_compare:
        print("[FAIL] `check_compose_env.py` 的输出格式变了，解析不到「比较了 N 个变量」那一行")
        return 2
    compare_actual = m_compare.group(0)
    if len(re.findall(r"\d+", compare_actual)) < 4:
        print(f"[FAIL] check_compose_env 的默认值比对行数字不足 4 个：{compare_actual}")
        return 2

    m_def_nums = ACTUAL_DEFAULTS_NUMS.search(out_defaults)
    if not m_def_nums:
        print("[FAIL] `check_config_defaults.py` 的输出格式变了，解析不到三方一致的四个数字")
        return 2
    defaults_actual = tuple(int(g) for g in m_def_nums.groups())
    if (
        defaults_actual[0] < MIN_DEFAULTS_KEYS
        or defaults_actual[1] < MIN_DEFAULTS_LEAVES
        or defaults_actual[2] < MIN_DEFAULTS_ANNOTATION_KEYS
        or defaults_actual[3] < MIN_DEFAULTS_TABLE_ROWS
    ):
        print(f"[FAIL] check_config_defaults 输出解析到的数字低于自证下限：{defaults_actual}")
        return 2

    m_buttons = ACTUAL_BUTTONS.search(out_buttons)
    if not m_buttons:
        print("[FAIL] `check_console_button_states.py` 的输出格式变了，解析不到六个计数")
        return 2
    buttons_actual = tuple(int(g) for g in m_buttons.groups())
    floor_pairs = [
        (buttons_actual[0], MIN_BUTTONS, "按钮"),
        (buttons_actual[1], MIN_HANDLERS, "状态推进按钮"),
        (buttons_actual[2], MIN_MANUAL, "人工迁移"),
        (buttons_actual[3], MIN_NOT_TRANSITIONS, "不动状态按钮"),
        (buttons_actual[4], MIN_LITERALS, "状态字面量"),
        (buttons_actual[5], MIN_DOMAINS, "已登记状态域"),
    ]
    for actual, minimum, what in floor_pairs:
        if actual < minimum:
            print(f"[FAIL] check_console_button_states 输出只解析到 {actual} 个{what}（下限 {minimum}）")
            return 2

    try:
        reg = registry_facts(out_registry)
    except ValueError as exc:
        print(f"[FAIL] {exc}")
        return 2
    if int(reg["total"]) < MIN_REGISTRY_SCRIPTS or int(reg["ord_decls"]) < MIN_ORDINALS:
        print(f"[FAIL] 脚本登记簿解析到的数量低于自证下限：{reg}")
        return 2

    problems: list[str] = []

    # R1 配置键 [OK] 整段引用
    m = single(CLAIM_KEYS, doc, "R1 配置键 [OK] 引用", problems)
    if m:
        if strip_ws(m.group(1)) != strip_ws(out_keys):
            problems.append(
                "R1 `docs/operations.md` 引用的 `check_config_keys.py` 输出与实跑不一致："
                f"文档写「{one_line(m.group(1))}」，实跑是「{one_line(out_keys)}」"
            )

    # R2 compose 变量数 / 占位符数
    m = single(CLAIM_COMPOSE, doc, "R2 compose 变量句", problems)
    if m:
        claimed = (int(m.group(1)), int(m.group(2)))
        if claimed != compose_actual:
            problems.append(
                f"R2 `docs/operations.md` 写「{claimed[0]} 个变量命中，yml 共 {claimed[1]} 个占位符」，"
                f"`check_compose_env.py` 实跑是「{compose_actual[0]} 个变量，{compose_actual[1]} 个 ${{NAME}} 占位符」"
            )

    # R3 compose 默认值比对 [OK] 行
    m = single(CLAIM_COMPARE, doc, "R3 默认值比对 [OK] 行", problems)
    if m:
        if strip_ws(m.group(0)) != strip_ws(compare_actual):
            problems.append(
                "R3 `docs/operations.md` 贴出的 `check_compose_env.py` 默认值比对行与实跑不一致："
                f"文档写「{m.group(0).strip()}」，实跑是「{compare_actual.strip()}」"
            )

    # R4 配置键三方一致 [OK] 段
    m = single(CLAIM_DEFAULTS, doc, "R4 配置键三方一致 [OK] 段", problems)
    if m:
        if strip_ws(m.group(0)) != strip_ws(out_defaults):
            problems.append(
                "R4 `docs/operations.md` 贴出的 `check_config_defaults.py` 输出与实跑不一致："
                f"数字文档 {[int(x) for x in re.findall(chr(92) + 'd+', m.group(0))]}，实跑 {list(defaults_actual)}"
            )

    # R5 控制台按钮状态六个计数
    m = single(CLAIM_BUTTONS, doc, "R5 按钮状态实测句", problems)
    if m:
        claimed = tuple(int(g) for g in m.groups())
        if claimed != buttons_actual:
            problems.append(
                f"R5 `docs/operations.md` 写「按钮 {claimed[0]} / 推进 {claimed[1]} / 人工迁移 {claimed[2]} / "
                f"不动 {claimed[3]} / 字面量 {claimed[4]} / 状态域 {claimed[5]}」，"
                f"`check_console_button_states.py` 实跑是 {buttons_actual}"
            )

    # R6 脚本登记簿实测
    m = single(CLAIM_REGISTRY, doc, "R6 脚本登记簿实测句", problems)
    if m:
        claimed = tuple(int(g) for g in m.groups())
        actual = (
            int(reg["total"]),
            int(reg["docs"]),
            int(reg["console"]),
            int(reg["named"]),
            int(reg["named_total"]),
            int(reg["ord_lo"]),
            int(reg["ord_hi"]),
            int(reg["ord_max"]),
            int(reg["retired"]),
        )
        if claimed != actual:
            problems.append(
                "R6 `docs/operations.md` 写的脚本登记簿实测与实跑不一致："
                f"文档写 {claimed}（脚本 / docs / console / 点名 / 总脚本 / 序号起 / 序号止 / 最大 / 退役），"
                f"实际是 {actual}"
            )
        if not bool(reg["contiguous"]) or int(reg["ord_max"]) != int(reg["total"]):
            problems.append(
                f"R6 脚本序号不连续或锚点断裂：现役声明 {reg['ord_decls']} 条，区间 {reg['ord_lo']}–{reg['ord_hi']}，"
                f"最大 {reg['ord_max']}，脚本总数 {reg['total']}"
            )
        if int(reg["docs"]) + int(reg["console"]) != int(reg["total"]):
            problems.append(
                f"R6 docs job {reg['docs']} 个 + console job {reg['console']} 个 != 脚本总数 {reg['total']}"
                "（脚本被接进了别的 job 或漏接，文档的分布句不成立）"
            )
        if int(reg["named"]) != int(reg["total"]) or int(reg["named_total"]) != int(reg["total"]):
            problems.append(f"R6 ADR 点名 {reg['named']}/{reg['named_total']} != 脚本总数 {reg['total']}")
        if int(reg["ci_calls"]) != int(reg["total"]):
            problems.append(f"R6 CI 调用次数 {reg['ci_calls']} != 脚本总数 {reg['total']}")

    if problems:
        print(f"[FAIL] {len(problems)} 处文档复述的脚本输出与实跑不一致：")
        for item in problems:
            print(f"  - {item}")
        print("\n文档：docs/operations.md；单一来源：对应 scripts/check_*.py 的输出")
        return 1

    print(
        "[OK] 运维文档里复述的校验脚本输出与实跑一致："
        f"配置键 {keys_actual[0]}/{keys_actual[1]}/{keys_actual[2]}/{keys_actual[3]}；"
        f"compose 变量 {compose_actual[0]}、占位符 {compose_actual[1]}；"
        f"三方一致 {defaults_actual[0]}/{defaults_actual[1]}/{defaults_actual[2]}/{defaults_actual[3]}；"
        f"按钮 {buttons_actual[0]}/{buttons_actual[1]}/{buttons_actual[2]}/{buttons_actual[3]}/"
        f"{buttons_actual[4]}/{buttons_actual[5]}；"
        f"登记簿 {reg['total']} 个脚本（docs {reg['docs']} + console {reg['console']}）、"
        f"序号 {reg['ord_lo']}–{reg['ord_hi']} 连续、退役 {reg['retired']} 条"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())