#!/usr/bin/env python3
"""观测告警规则文件清单的唯一发现入口（ADR 0240）。

`deploy/observability/alerts*.yml`（排除 `alerts_test*.yml`）是全部告警 / 记录规则文件。
静态守卫必须把每一个规则文件都读进来：只读 `alerts.yml` 一个文件时，把规则拆到第二个文件后，
新文件里的告警名、指标名、label 取值、阈值注解全部逃过守卫，所有脚本照样 `[OK]`。

本模块不是 `check_*.py` 校验脚本（不进脚本登记簿、不被 CI 直接调用），只给各守卫提供同一份清单：

  - `rule_files()`：按文件名排序返回全部规则文件 `Path`；一个都没有时打印失败并退出码 2；
  - `all_text()`：把全部规则文件内容按换行拼成一份文本，供按行扫描的守卫复用。
"""

from __future__ import annotations

from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
OBS_DIR = ROOT / "deploy" / "observability"


def rule_files() -> list[Path]:
    files = sorted(
        path
        for path in OBS_DIR.glob("alerts*.yml")
        if not path.name.startswith("alerts_test")
    )
    if not files:
        print(
            "[FAIL] 没有发现任何告警规则文件（`deploy/observability/alerts*.yml`，"
            "排除 `alerts_test*.yml`）——目录或命名变了，静态守卫不能静默退化成空集"
        )
        raise SystemExit(2)
    return files


def all_text() -> str:
    return "\n".join(path.read_text(encoding="utf-8") for path in rule_files())
