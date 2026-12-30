#!/usr/bin/env python3
"""API 文档里的限流、请求体与区间 / 分页上限必须与配置和代码常量一致（ADR 0222）。

`docs/api.md`「限流与请求体」及趋势 / 详情 / 重跑历史几段手写着一批运营数字：
每来源 IP 默认 120 次/分钟、请求体默认最大 1 MiB、商户配额默认 0、趋势默认近 7 天上限 92 天
（两处复述）、支付详情退款最多 200 条、重跑历史 `limit` 默认 20 上限 200、价目迁移历史
`limit` 默认 20。它们与 `application.yml` 默认值、Java 常量、控制器注解默认值是两份独立事实：
改配置或改代码常量不会让文档跟着变，值班 / 调用方按旧数字估算容量或分页，任何构建都不会失败。

判定八段：

  R1 限流默认：`默认每来源 IP N 次/分钟` == `yichen.rate-limit.requests-per-minute` 的 yml 默认值；
  R2 请求体默认：`请求体默认最大 X (B|KiB|MiB)` 换算成字节 ==
     `yichen.max-request-body-bytes` 的 yml 默认值；
  R3 商户配额默认：`YICHEN_RATE_LIMIT_MERCHANT_REQUESTS_PER_MINUTE`（默认 N 关闭） ==
     `yichen.rate-limit.merchant-requests-per-minute` 的 yml 默认值；
  R4 支付趋势区间：`默认近 N 天` 与 `上限 M 天` == `ConsoleSupport.DEFAULT_TREND_DAYS` /
     `MAX_TREND_DAYS`；
  R5 对账趋势区间：`空日补 0、默认 N 天、上限 M 天` == 同一对常量（两处必须都跟上）；
  R6 退款明细上限：`按创建时间倒序，最多 N 条` == `ConsoleQueryRepository.REFUND_DETAIL_LIMIT`；
  R7 重跑历史分页：`rerun-logs?...（limit 默认 N、上限 M）` == `ConsoleReconciliationController`
     `listRerunLogs` 的 `@RequestParam(defaultValue = ...)` 与 `QueryRanges.requireRange("limit", ..., 1, M)`；
  R8 价目迁移历史分页：表格行 `limit 默认 N` == `ConsolePlanController` `listMigrations` 的
     `@RequestParam(defaultValue = ...)`。

八个文案锚点各必须恰好命中 1 次（0 次＝措辞被改或句子被删、2 次＝复制了一份）；任一源配置 /
Java 常量 / 控制器方法解析不到或命中多处退出码 2，文档数字与来源不一致或锚点数量不对退出码 1。
自证下限（ADR 0165）：锚点 ≥ 8、数字断言 ≥ 10；全部一致但低于下限退出码 2。

只读脚本，不修改任何文件。第 65 个脚本 `check_api_doc_limits.py`，CI 在 docs job 里运行。
退出码：0 全部一致；1 存在不一致；2 解析退化。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent

API_DOC = ROOT / "docs/api.md"
APP_YML = ROOT / "yichen-pay-app/src/main/resources/application.yml"
CONSOLE_SUPPORT = (
    ROOT
    / "yichen-pay-app/src/main/java/io/github/rock/yichen/pay/app/console/ConsoleSupport.java"
)
CONSOLE_QUERY = (
    ROOT
    / "yichen-pay-app/src/main/java/io/github/rock/yichen/pay/app/console/ConsoleQueryRepository.java"
)
RECON_CONTROLLER = (
    ROOT
    / "yichen-pay-app/src/main/java/io/github/rock/yichen/pay/app/console/ConsoleReconciliationController.java"
)
PLAN_CONTROLLER = (
    ROOT
    / "yichen-pay-app/src/main/java/io/github/rock/yichen/pay/app/console/ConsolePlanController.java"
)

MIN_ANCHORS = 8
MIN_NUMBERS = 10

BYTE_UNITS = {"B": 1, "KiB": 1024, "MiB": 1024 * 1024}

RATE_LIMIT_ANCHOR = re.compile(r"默认每来源 IP\s*(\d+)\s*次/分钟")
BODY_LIMIT_ANCHOR = re.compile(r"请求体默认最大\s*(\d+)\s*(B|KiB|MiB)")
MERCHANT_QUOTA_ANCHOR = re.compile(
    r"YICHEN_RATE_LIMIT_MERCHANT_REQUESTS_PER_MINUTE[^（\n]*（默认\s*(\d+)\s*关闭）"
)
PAYMENT_TREND_ANCHOR = re.compile(
    r"默认近\s*(\d+)\s*天（`to` 为服务端时区今天），\s*上限\s*(\d+)\s*天"
)
RECON_TREND_ANCHOR = re.compile(r"空日补 0、默认\s*(\d+)\s*天、\s*上限\s*(\d+)\s*天")
REFUND_DETAIL_ANCHOR = re.compile(r"按创建时间倒序，最多\s*(\d+)\s*条")
RERUN_LOG_ANCHOR = re.compile(
    r"rerun-logs\?bizDate=YYYY-MM-DD`（`limit` 默认\s*(\d+)、\s*上限\s*(\d+)）"
)
PRICE_MIGRATION_ANCHOR = re.compile(r"控制台查迁移批次历史（版本倒序，`limit` 默认\s*(\d+)）")

YML_PLACEHOLDER = re.compile(r"^\s*([A-Za-z0-9_-]+):\s*\$\{[^}:]+:([^}]+)\}\s*$")
JAVA_CONSTANT = re.compile(
    r"\b(?:private\s+|public\s+)?static\s+final\s+int\s+([A-Z0-9_]+)\s*=\s*(\d+)\s*;"
)
RERUN_DEFAULT = re.compile(r'@RequestParam\(defaultValue\s*=\s*"(\d+)"\)\s*int\s+limit')
RERUN_RANGE = re.compile(r'requireRange\("limit",\s*limit,\s*\d+,\s*(\d+)\)')
MIGRATION_DEFAULT = re.compile(r'@RequestParam\(defaultValue\s*=\s*"(\d+)"\)\s*int\s+limit')


def read(path: Path) -> str:
    if not path.exists():
        print(f"[FAIL] 缺少文件：{path.relative_to(ROOT)}")
        raise SystemExit(2)
    return path.read_text(encoding="utf-8")


def yml_default(key: str) -> tuple[str | None, list[str]]:
    matches: list[str] = []
    for line in read(APP_YML).splitlines():
        match = YML_PLACEHOLDER.match(line)
        if match and match.group(1) == key:
            matches.append(match.group(2).strip())
    if len(matches) != 1 or not matches[0].isdigit():
        return None, [
            f"application.yml 的 {key} 默认值解析退化：命中 {len(matches)} 处"
            f"（应为 1 处且为整数）"
        ]
    return matches[0], []


def java_constant(path: Path, name: str) -> tuple[int | None, list[str]]:
    matches = [
        int(value)
        for constant, value in JAVA_CONSTANT.findall(read(path))
        if constant == name
    ]
    if len(matches) != 1:
        return None, [
            f"{path.name} 的 {name} 常量解析退化：命中 {len(matches)} 处（应为 1 处）"
        ]
    return matches[0], []


def method_slice(path: Path, signature: str, size: int = 800) -> tuple[str | None, list[str]]:
    text = read(path)
    index = text.find(signature)
    if index < 0:
        return None, [f"{path.name} 里找不到方法签名「{signature}」"]
    if text.find(signature, index + 1) >= 0:
        return None, [f"{path.name} 里方法签名「{signature}」出现多次"]
    return text[index : index + size], []


def doc_anchor(
    doc: str, pattern: re.Pattern[str], name: str
) -> tuple[list[str] | None, list[str]]:
    matches = pattern.findall(doc)
    if len(matches) != 1:
        return None, [f"{name} 文案锚点命中 {len(matches)} 次（应为 1 次）：{pattern.pattern}"]
    # 单捕获组时 findall 返回字符串，统一成元组列表
    first = matches[0]
    return (list(first) if isinstance(first, tuple) else [first]), []


def main() -> int:
    doc = read(API_DOC)
    source_problems: list[str] = []

    rate_default, p = yml_default("requests-per-minute")
    source_problems.extend(p)
    body_default, p = yml_default("max-request-body-bytes")
    source_problems.extend(p)
    merchant_default, p = yml_default("merchant-requests-per-minute")
    source_problems.extend(p)

    trend_default, p = java_constant(CONSOLE_SUPPORT, "DEFAULT_TREND_DAYS")
    source_problems.extend(p)
    trend_max, p = java_constant(CONSOLE_SUPPORT, "MAX_TREND_DAYS")
    source_problems.extend(p)
    refund_detail_limit, p = java_constant(CONSOLE_QUERY, "REFUND_DETAIL_LIMIT")
    source_problems.extend(p)

    rerun_body, p = method_slice(RECON_CONTROLLER, "public List<ReconciliationService.RerunLog> listRerunLogs(")
    source_problems.extend(p)
    rerun_default = rerun_max = None
    if rerun_body is not None:
        d = RERUN_DEFAULT.findall(rerun_body)
        m = RERUN_RANGE.findall(rerun_body)
        if len(d) != 1 or len(m) != 1:
            source_problems.append(
                "ConsoleReconciliationController.listRerunLogs 的默认值 / 上限解析退化："
                f"defaultValue {len(d)} 处、requireRange {len(m)} 处（各应为 1 处）"
            )
        else:
            rerun_default, rerun_max = int(d[0]), int(m[0])

    migration_body, p = method_slice(
        PLAN_CONTROLLER, "public List<MigrationBatchView> listMigrations("
    )
    source_problems.extend(p)
    migration_default = None
    if migration_body is not None:
        d = MIGRATION_DEFAULT.findall(migration_body)
        if len(d) != 1:
            source_problems.append(
                "ConsolePlanController.listMigrations 的 defaultValue 解析退化："
                f"命中 {len(d)} 处（应为 1 处）"
            )
        else:
            migration_default = int(d[0])

    if source_problems:
        print("[FAIL] API 文档限额来源解析退化：")
        for problem in source_problems:
            print(f"  - {problem}")
        return 2

    mismatches: list[str] = []
    anchor_count = 0
    number_count = 0

    def check_anchor(
        pattern: re.Pattern[str], name: str
    ) -> list[str] | None:
        nonlocal anchor_count
        groups, problems = doc_anchor(doc, pattern, name)
        if problems:
            mismatches.extend(problems)
            return None
        anchor_count += 1
        return groups

    def check_numbers(name: str, values: list[int], expected: list[int], label: str) -> None:
        nonlocal number_count
        number_count += len(values)
        for value, expected_value in zip(values, expected):
            if value != expected_value:
                mismatches.append(
                    f"{name}：文档写 {value}，{label} 实际是 {expected_value}"
                )

    groups = check_anchor(RATE_LIMIT_ANCHOR, "R1 限流默认")
    if groups is not None:
        check_numbers("R1 限流默认", [int(groups[0])], [int(rate_default)], "yml 默认值")

    groups = check_anchor(BODY_LIMIT_ANCHOR, "R2 请求体默认")
    if groups is not None:
        size, unit = int(groups[0]), groups[1]
        number_count += 1
        claimed_bytes = size * BYTE_UNITS[unit]
        if claimed_bytes != int(body_default):
            mismatches.append(
                f"R2 请求体默认：文档写 {size} {unit}（{claimed_bytes} 字节），"
                f"yml max-request-body-bytes 默认值是 {body_default} 字节"
            )

    groups = check_anchor(MERCHANT_QUOTA_ANCHOR, "R3 商户配额默认")
    if groups is not None:
        check_numbers("R3 商户配额默认", [int(groups[0])], [int(merchant_default)], "yml 默认值")

    groups = check_anchor(PAYMENT_TREND_ANCHOR, "R4 支付趋势区间")
    if groups is not None:
        check_numbers(
            "R4 支付趋势区间",
            [int(groups[0]), int(groups[1])],
            [trend_default, trend_max],
            "ConsoleSupport 常量",
        )

    groups = check_anchor(RECON_TREND_ANCHOR, "R5 对账趋势区间")
    if groups is not None:
        check_numbers(
            "R5 对账趋势区间",
            [int(groups[0]), int(groups[1])],
            [trend_default, trend_max],
            "ConsoleSupport 常量",
        )

    groups = check_anchor(REFUND_DETAIL_ANCHOR, "R6 退款明细上限")
    if groups is not None:
        check_numbers(
            "R6 退款明细上限",
            [int(groups[0])],
            [refund_detail_limit],
            "ConsoleQueryRepository 常量",
        )

    groups = check_anchor(RERUN_LOG_ANCHOR, "R7 重跑历史分页")
    if groups is not None:
        check_numbers(
            "R7 重跑历史分页",
            [int(groups[0]), int(groups[1])],
            [rerun_default, rerun_max],
            "ConsoleReconciliationController 默认值 / 上限",
        )

    groups = check_anchor(PRICE_MIGRATION_ANCHOR, "R8 价目迁移历史分页")
    if groups is not None:
        check_numbers(
            "R8 价目迁移历史分页",
            [int(groups[0])],
            [migration_default],
            "ConsolePlanController 默认值",
        )

    if mismatches:
        print(f"[FAIL] API 文档限额/分页数字与配置和代码有 {len(mismatches)} 处不一致：")
        for problem in mismatches:
            print(f"  - {problem}")
        return 1

    if anchor_count < MIN_ANCHORS or number_count < MIN_NUMBERS:
        print(
            "[FAIL] API 文档限额数字解析退化："
            f"锚点 {anchor_count} 个（下限 {MIN_ANCHORS}）、数字断言 {number_count} 处"
            f"（下限 {MIN_NUMBERS}）"
        )
        return 2

    print(
        "[OK] API 文档里的限流、请求体与区间 / 分页上限与配置和代码常量一致："
        f"{anchor_count} 组 / {number_count} 个数字（限流 {rate_default}/分钟、"
        f"请求体 {int(body_default) // BYTE_UNITS['MiB']} MiB、商户配额 {merchant_default}、"
        f"趋势 {trend_default}/{trend_max} 天两处、退款明细 {refund_detail_limit}、"
        f"重跑 {rerun_default}/{rerun_max}、价目迁移 {migration_default}）"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())