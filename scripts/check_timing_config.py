#!/usr/bin/env python3
"""`@Scheduled` 引用的键必须在 application.yml 有定义、默认值一致、文档覆盖（ADR 0163）。

背景：ADR 0143 只守「yml → 代码」，ADR 0144 只守「无默认值的占位符必须有定义」。
`${yichen.billing.charge-cron:0 5 * * * *}` 这种**带默认值**的占位符两边都放过，于是
20 个定时键里有 7 个在 application.yml 里根本没有定义：运维翻 yml 找不到这一行，
想改扣款频率只能去读 Java 源码猜环境变量名；同一个默认值还写在注解与 yml 两处，
只改一边时行为取决于「键到底有没有被定义」，是最难排查的差异。

四段判定：
  R1 注解引用的每个键在 application.yml 有定义；
  R2 注解里的默认值等于 yml 里 `${ENV:value}` 的 value；
  R3 形状：cron 6 段、`*-ms` 正整数、zone 形如 Area/City；
  R4 docs/operations.md 覆盖每个定时键，同一行内紧跟键名的表达式/毫秒值必须与 yml 一致。

不解析中文时间描述（「每小时第 5 分钟」不反推 cron），只比对文档里写出来的表达式，
避免 ADR 0159 那类「修的全是解析器自己的假差异」。

退出码：0 三方一致；1 存在缺口。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
APP_YML = ROOT / "yichen-pay-app/src/main/resources/application.yml"
JAVA_ROOT = ROOT / "yichen-pay-app/src/main/java"
OPS_DOC = ROOT / "docs/operations.md"

# @Scheduled(...) 到方法签名之间；注解可跨行
SCHEDULED = re.compile(r"@Scheduled\((.*?)\)\s*(?:@\w+(?:\([^)]*\))?\s*)*public\s", re.DOTALL)
# cron / fixedDelayString / initialDelayString / zone = "${key:default}"
ATTR_PLACEHOLDER = re.compile(
    r"(cron|fixedDelayString|fixedRateString|initialDelayString|zone)\s*=\s*\"\$\{([^:}]+)(?::([^}]*))?}\""
)
YML_PLACEHOLDER = re.compile(r"\$\{[A-Z0-9_]+(?::(.*))?}", re.DOTALL)
CRON_TOKEN = re.compile(r"^[0-9LWlw*/?,#-]+$")
ZONE = re.compile(r"^[A-Za-z][A-Za-z_+-]*/[A-Za-z][A-Za-z_+-]*$")
DOC_VALUE = re.compile(r"`([^`]+)`")

# 解析下限：修复前注解侧真实是 20 个键。设得比它高会把「真缺口」误报成「解析没咬住」，
# 设得过低则漏掉整类文件；取真实值本身（M114 的 MIN_OPTIONS 教训）。
MIN_KEYS = 18
# 文档里写出取值的行数下限：清单表格 20 行都写了表达式/毫秒值，实际命中 18 处。
# 低于这个数说明表格被改成纯中文，R4 退化成「只查键名出现」，需要报出来。
MIN_DOC_VALUES = 15


def yml_leaves() -> dict[str, str]:
    """缩进栈解析 application.yml，返回 `yichen.a.b` → 叶子原始文本（已去引号）。

    不用 PyYAML：CI 的 docs job 在 `pip install -r requirements-docs.txt` 之前就跑到本脚本，
    那时环境里没有 yaml 模块，`import yaml` 会让这一步直接 ImportError 失败（ADR 0163 踩过）。
    与 check_config_keys.py 同一套手写解析口径：只认 `key: value`，跳过注释、列表项与多行块。
    """
    leaves: dict[str, str] = {}
    stack: list[tuple[int, str]] = []
    for raw in APP_YML.read_text(encoding="utf-8").split("\n"):
        body = raw.strip()
        if not body or body.startswith("#") or body.startswith("- "):
            continue
        if ":" not in body:
            continue
        indent = len(raw) - len(raw.lstrip(" "))
        key, _, rest = body.partition(":")
        key = key.strip().strip("'\"")
        while stack and stack[-1][0] >= indent:
            stack.pop()
        stack.append((indent, key))
        value = rest.strip()
        if value:
            leaves[".".join(k for _, k in stack)] = value.strip("'\"")
    return leaves


def yml_default(raw: object) -> tuple[str | None, str]:
    """返回 (默认值, 说明)：`${ENV:val}` → val；`${ENV}` → None；非占位符 → 原文。"""
    text = str(raw)
    m = YML_PLACEHOLDER.fullmatch(text.strip())
    if m is None:
        return text, "字面量"
    return (m.group(1) if m.group(1) is not None else None), "占位符"


def scheduled_keys() -> dict[str, list[tuple[str, str, str]]]:
    """key → [(属性, 注解默认值, 文件名), ...]。"""
    found: dict[str, list[tuple[str, str, str]]] = {}
    for java in sorted(JAVA_ROOT.rglob("*.java")):
        source = java.read_text(encoding="utf-8")
        for block in SCHEDULED.finditer(source):
            for attr, key, default in ATTR_PLACEHOLDER.findall(block.group(1)):
                found.setdefault(key.strip(), []).append((attr, (default or "").strip(), java.name))
    return found


def cron_shape_error(expr: str) -> str | None:
    """6 段（秒 分 时 日 月 周），日与周不能同时给具体值。"""
    parts = expr.split()
    if len(parts) != 6:
        return f"应为 6 段（秒 分 时 日 月 周），实为 {len(parts)} 段"
    bad = [p for p in parts if not CRON_TOKEN.match(p)]
    if bad:
        return f"含非法字符：{', '.join(bad)}"
    if parts[3] not in {"*", "?"} and parts[5] not in {"*", "?"}:
        return "日与周不能同时指定具体值（其中一个必须是 ? 或 *）"
    return None


def ms_shape_error(value: str) -> str | None:
    if not re.fullmatch(r"[0-9]+", value):
        return "应为正整数毫秒"
    if int(value) <= 0:
        return "应为正整数毫秒（当前 <= 0）"
    return None


def shape_error(attr: str, value: str) -> str | None:
    if attr == "cron":
        return cron_shape_error(value)
    if attr == "zone":
        return None if ZONE.match(value) else "应形如 Asia/Shanghai"
    return ms_shape_error(value)


def doc_value_after(line: str, key: str) -> str | None:
    """同一行里紧跟 `key` 之后第一个反引号内容；不是 cron/数字形状则视为「没写精确值」。"""
    pos = line.find(f"`{key}`")
    if pos < 0:
        return None
    rest = line[pos + len(key) + 2 :]
    m = DOC_VALUE.search(rest)
    if m is None:
        return None
    candidate = m.group(1).strip()
    if re.fullmatch(r"[0-9]+", candidate) or cron_shape_error(candidate) is None:
        return candidate
    return None


def main() -> int:
    yml = yml_leaves()
    keys = scheduled_keys()
    doc_lines = OPS_DOC.read_text(encoding="utf-8").splitlines()

    if len(keys) < MIN_KEYS:
        print(f"[FAIL] 只解析到 {len(keys)} 个定时键，低于下限 {MIN_KEYS}——先确认 @Scheduled 解析是否咬得住")
        for key in sorted(keys):
            print(f"  - {key}")
        return 1

    missing: list[str] = []
    mismatch: list[str] = []
    bad_shape: list[str] = []
    undocumented: list[str] = []
    doc_mismatch: list[str] = []
    doc_checked = 0

    for key in sorted(keys):
        attrs = keys[key]
        if key not in yml:
            missing.append(key)
            yml_value = None
        else:
            yml_value, _ = yml_default(yml[key])

        for attr, annotation_default, source in attrs:
            if yml_value is not None and annotation_default and annotation_default != str(yml_value):
                mismatch.append(f"{key}: yml={yml_value!r} 注解={annotation_default!r}（{source}）")
            effective = annotation_default or (str(yml_value) if yml_value is not None else "")
            if effective:
                error = shape_error(attr, effective)
                if error is not None:
                    bad_shape.append(f"{key}（{attr}，{source}）：{error} —— {effective!r}")

        hit = False
        for line in doc_lines:
            if f"`{key}`" not in line:
                continue
            hit = True
            written = doc_value_after(line, key)
            if written is not None and yml_value is not None and written != str(yml_value):
                doc_checked += 1
                doc_mismatch.append(f"{key}: docs={written!r} yml={yml_value!r}")
            elif written is not None:
                doc_checked += 1
        if not hit:
            undocumented.append(key)

    failed = False
    if missing:
        failed = True
        print(f"[FAIL] {len(missing)} 个定时键在 application.yml 里没有定义（只能靠注解默认值活着）：")
        for key in missing:
            print(f"  - {key}  注解默认={keys[key][0][1]!r}（{keys[key][0][2]}）")
        print("\n在 application.yml 补上该键，默认值抄注解现值，至少运维能看见、能用环境变量覆盖")
    if mismatch:
        failed = True
        print(f"[FAIL] {len(mismatch)} 处注解默认值与 yml 默认值不一致：")
        for item in mismatch:
            print(f"  - {item}")
    if bad_shape:
        failed = True
        print(f"[FAIL] {len(bad_shape)} 处取值形状不合法：")
        for item in bad_shape:
            print(f"  - {item}")
    if doc_mismatch:
        failed = True
        print(f"[FAIL] {len(doc_mismatch)} 处文档写的值与 yml 不一致：")
        for item in doc_mismatch:
            print(f"  - {item}")
    if undocumented:
        failed = True
        print(f"[FAIL] {len(undocumented)} 个定时键在 docs/operations.md 里没有记录：")
        for key in undocumented:
            print(f"  - {key}")
        print("\n在「定时任务清单」一节补一行：`key`（默认 `表达式或毫秒值`，中文说明）")
    if failed:
        return 1
    if doc_checked < MIN_DOC_VALUES:
        print(
            f"[FAIL] docs/operations.md 里只解析到 {doc_checked} 处取值，低于下限 {MIN_DOC_VALUES}——"
            "「定时任务清单」的表格少了表达式/毫秒值，R4 会退化成只查键名出现"
        )
        return 1

    cron_count = sum(1 for key in keys for attr, _, _ in keys[key] if attr == "cron")
    ms_count = sum(
        1 for key in keys for attr, _, _ in keys[key] if attr in {"fixedDelayString", "fixedRateString", "initialDelayString"}
    )
    zone_count = sum(1 for key in keys for attr, _, _ in keys[key] if attr == "zone")
    print(
        f"[OK] 定时任务配置三方一致：{len(keys)} 个键全部在 application.yml 有定义；"
        f"注解默认值与 yml 默认值 {len(keys)} 组全一致；"
        f"cron {cron_count} 个 6 段合法、毫秒 {ms_count} 个正整数、时区 {zone_count} 个合法；"
        f"docs/operations.md 覆盖 {len(keys)} 个键，其中 {doc_checked} 处写出取值且均与 yml 相同"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
