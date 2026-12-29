#!/usr/bin/env python3
"""校验定时任务的触发时区只有一份来源，且容器基础时区与它一致（ADR 0200）。

背景：仓库里 14 个 `@Scheduled`——10 个 `cron`、4 个 `fixedDelayString`。`cron` 的语义是**本地时间**，
Spring 默认取 JVM 默认时区；而基础镜像 `eclipse-temurin:21-jre`（Ubuntu）默认 `TZ=UTC`，Dockerfile
里从来没有 `ENV TZ`。实测 10 个 cron 任务只有 7 个显式写了 `zone`，缺的三个正好是最重的三个：

  `ReconciliationScheduler`   `0 30 1 * * ?`  凌晨 1:30 对前一业务日对账
  `LedgerIntegrityMonitor`    `0 40 4 * * ?`  凌晨 4:40 全账试算平衡
  `AuditLogRetentionJob`      `0 30 3 * * ?`  凌晨 3:30 批量删超期审计

在容器里它们按 UTC 触发，换算成北京时间是 09:30 / 12:40 / 11:30——对账撞营业高峰与回调争锁、
全表巡检借走 IO、审计批量 DELETE 与审计写入互相持锁。而 `ReconciliationScheduler` 自己在构造器里
注入了 `yichen.reconciliation.zone` 用来算业务日（算得对），触发时刻却走 JVM 默认：同一个类里两套时区。

这件事在 `./mvnw verify` 里全隐形：测试直接调 `runOnce()`，`@Scheduled` 不真触发；本机是
Asia/Shanghai，本地 compose 看到的也是「凌晨跑」；ADR 0163 的守卫只看「键有没有定义、默认值是否一致、
文档覆盖」，从不看 `zone` 属性；ADR 0143 只要求 yml 键有读者，不要求注解有时区。

判定分六段：

  R1 cron 必带 zone：每个 cron 型 `@Scheduled` 的 `zone` 必须逐字等于
     `${yichen.schedule.zone:Asia/Shanghai}`——「非空」挡不住「写了另一个键」。
  R2 配置声明：yml 必须声明 `yichen.schedule.zone`，默认值与 R1 的字面量一致。
  R3 容器时区一致：Dockerfile 必须有 `ENV TZ=`，且值等于 R2 的默认值。
  R4 固定间隔不带 zone：`fixedDelay` / `fixedRate` 型不得出现 `zone`（相对间隔与时区无关，写了只会误导）。
  R5 禁止隐式时区 API：`yichen-pay-app/src/main` 不得出现 `ZoneId.systemDefault()` / `LocalDate.now()` /
     `LocalTime.now()` / `LocalDateTime.now()` / `new Date()`；时间一律经注入的 `Clock` + 配置的 `ZoneId`。
  R6 自证计数（ADR 0165）：cron 型 ≥ 9、fixedDelay/fixedRate 型 ≥ 3、涉及文件 ≥ 5。

只读脚本，不修改任何文件。CI 在 test job 里运行。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
APP_MAIN = ROOT / "yichen-pay-app/src/main"
APP_JAVA = APP_MAIN / "java"
YML = APP_MAIN / "resources/application.yml"
DOCKERFILE = ROOT / "Dockerfile"

EXPECTED_ZONE = "${yichen.schedule.zone:Asia/Shanghai}"
ZONE_KEY = "yichen.schedule.zone"
MIN_CRON = 9
MIN_FIXED = 3
MIN_FILES = 5

SCHEDULED = re.compile(r"@Scheduled\s*\(")
ATTRIBUTE = re.compile(r"(\w+)\s*=\s*")
# 只认**空参**形式：`LocalDate.now(zone)` 显式传了配置的时区，是正确写法，不能算隐式。
IMPLICIT_TIME = [
    ("ZoneId.systemDefault()", re.compile(r"ZoneId\s*\.\s*systemDefault\s*\(\s*\)")),
    ("TimeZone.getDefault()", re.compile(r"TimeZone\s*\.\s*getDefault\s*\(\s*\)")),
    ("LocalDate.now()", re.compile(r"LocalDate\s*\.\s*now\s*\(\s*\)")),
    ("LocalTime.now()", re.compile(r"LocalTime\s*\.\s*now\s*\(\s*\)")),
    ("LocalDateTime.now()", re.compile(r"LocalDateTime\s*\.\s*now\s*\(\s*\)")),
    ("new Date()", re.compile(r"new\s+(?:java\.util\.)?Date\s*\(\s*\)")),
]
ALLOWED_IMPLICIT = {
    # 显式写出偏移的写法本身就把时区写明了，不在禁止范围（本期无命中，留作后续白名单位）
}


def skip_string(src: str, i: int) -> int:
    quote = src[i]
    i += 1
    while i < len(src):
        if src[i] == "\\":
            i += 2
            continue
        if src[i] == quote:
            return i + 1
        i += 1
    return len(src)


def strip_comments(src: str) -> str:
    out: list[str] = []
    i = 0
    while i < len(src):
        c = src[i]
        if c in "\"'":
            j = skip_string(src, i)
            out.append(src[i:j])
            i = j
            continue
        if src.startswith("//", i):
            j = src.find("\n", i)
            i = len(src) if j < 0 else j
            continue
        if src.startswith("/*", i):
            j = src.find("*/", i + 2)
            i = len(src) if j < 0 else j + 2
            continue
        out.append(c)
        i += 1
    return "".join(out)


def match_paren(src: str, i: int) -> int:
    """src[i] 是 '('，返回配对的 ')' 之后的位置。"""
    depth = 0
    while i < len(src):
        c = src[i]
        if c in "\"'":
            i = skip_string(src, i)
            continue
        if c == "(":
            depth += 1
        elif c == ")":
            depth -= 1
            if depth == 0:
                return i + 1
        i += 1
    return len(src)


def parse_attributes(body: str) -> dict[str, str]:
    """把注解体切成 `key = value`，value 去掉首尾空白与多余逗号。"""
    attrs: dict[str, str] = {}
    depth = 0
    quote = ""
    current: list[str] = []
    parts: list[str] = []
    i = 0
    while i < len(body):
        c = body[i]
        if quote:
            current.append(c)
            if c == "\\" and i + 1 < len(body):
                current.append(body[i + 1])
                i += 2
                continue
            if c == quote:
                quote = ""
        elif c in "\"'":
            quote = c
            current.append(c)
        elif c in "({[":
            depth += 1
            current.append(c)
        elif c in ")}]":
            depth -= 1
            current.append(c)
        elif c == "," and depth == 0:
            parts.append("".join(current))
            current = []
        else:
            current.append(c)
        i += 1
    parts.append("".join(current))
    for part in parts:
        if not part.strip():
            continue
        hit = re.match(r"\s*(\w+)\s*=\s*(.+?)\s*$", part, re.S)
        if hit:
            value = hit.group(2).strip()
            quoted = re.match(r'^"([^"]*)"$', value)
            attrs[hit.group(1)] = quoted.group(1) if quoted else value
    return attrs


def read_schedules() -> tuple[list[dict[str, object]], int]:
    """返回 (每条 @Scheduled 的信息, 涉及文件数)。"""
    found: list[dict[str, object]] = []
    files = 0
    for path in sorted(APP_JAVA.rglob("*.java")):
        src = strip_comments(path.read_text(encoding="utf-8"))
        hits = list(SCHEDULED.finditer(src))
        if not hits:
            continue
        files += 1
        for m in hits:
            open_paren = m.end() - 1
            close = match_paren(src, open_paren)
            body = src[open_paren + 1 : close - 1]
            attrs = parse_attributes(body)
            kind = "cron" if "cron" in attrs else (
                "fixedDelay" if any(k.startswith("fixedDelay") for k in attrs) else (
                    "fixedRate" if any(k.startswith("fixedRate") for k in attrs) else "unknown"))
            found.append(
                {
                    "file": path.name,
                    "kind": kind,
                    "zone": attrs.get("zone"),
                    "cron": attrs.get("cron"),
                }
            )
    return found, files


def read_yml_zone_default() -> str | None:
    """从 yml 里取 yichen.schedule.zone 的默认值（占位符冒号后的部分）。"""
    lines = YML.read_text(encoding="utf-8").split("\n")
    for i, raw in enumerate(lines):
        if raw.strip().startswith("zone:") and "YICHEN_SCHEDULE_ZONE" in raw:
            value = raw.split("zone:", 1)[1].strip()
            m = re.match(r'"?\$\{([^:}]+):([^}]*)\}"?', value)
            if m and m.group(1) == "YICHEN_SCHEDULE_ZONE":
                return m.group(2).strip()
            return None
    return None


def read_dockerfile_tz() -> str | None:
    for raw in DOCKERFILE.read_text(encoding="utf-8").split("\n"):
        hit = re.match(r"\s*ENV\s+TZ\s*=\s*(\S+)\s*$", raw)
        if hit:
            return hit.group(1).strip()
        hit = re.match(r'\s*ENV\s+TZ\s*=\s*"([^"]*)"\s*$', raw)
        if hit:
            return hit.group(1).strip()
    return None


def main() -> int:
    problems: list[str] = []
    schedules, files = read_schedules()

    zone_default = read_yml_zone_default()
    docker_tz = read_dockerfile_tz()

    # R2 配置声明
    if zone_default is None:
        problems.append(f"R2 application.yml 没有声明 {ZONE_KEY}（ADR 0200）")
    elif EXPECTED_ZONE != f"${{{ZONE_KEY}:{zone_default}}}":
        problems.append(
            f"R2 yml 里 {ZONE_KEY} 的默认值是 {zone_default}，与注解字面量里的 Asia/Shanghai 不一致"
        )

    # R3 容器时区
    if docker_tz is None:
        problems.append("R3 Dockerfile 没有 `ENV TZ=`：容器会按镜像默认的 UTC 触发 cron（ADR 0200）")
    elif zone_default is not None and docker_tz != zone_default:
        problems.append(
            f"R3 Dockerfile 的 ENV TZ={docker_tz} 与 {ZONE_KEY} 默认值 {zone_default} 不一致："
            "容器里 cron 会按另一个时区触发"
        )

    cron_rows = [s for s in schedules if s["kind"] == "cron"]
    fixed_rows = [s for s in schedules if s["kind"] in ("fixedDelay", "fixedRate")]
    unknown_rows = [s for s in schedules if s["kind"] == "unknown"]

    for row in unknown_rows:
        problems.append(
            f"R4 {row['file']} 的 @Scheduled 既没有 cron 也没有 fixedDelay/fixedRate，"
            "解析不出类型（写法变了？）"
        )

    # R1 cron 必带 zone（逐字）
    for row in cron_rows:
        zone = row["zone"]
        if zone is None:
            problems.append(
                f"R1 {row['file']} 的 cron 任务没有 zone：会按 JVM 默认时区触发，容器里是 UTC"
            )
        elif zone != EXPECTED_ZONE:
            problems.append(
                f"R1 {row['file']} 的 zone 是 {zone}，必须逐字等于 {EXPECTED_ZONE}（触发时区单一来源）"
            )

    # R4 固定间隔不带 zone
    for row in fixed_rows:
        if row["zone"] is not None:
            problems.append(
                f"R4 {row['file']} 是固定间隔任务却写了 zone={row['zone']}："
                "相对间隔与时区无关，写了只会让人以为间隔会漂"
            )

    # R5 隐式时区 API
    for path in sorted(APP_JAVA.rglob("*.java")):
        if path.name in ALLOWED_IMPLICIT:
            continue
        src = strip_comments(path.read_text(encoding="utf-8"))
        for label, pattern in IMPLICIT_TIME:
            if pattern.search(src):
                problems.append(
                    f"R5 {path.name} 用了 {label}：隐式时区在容器里是 UTC，业务日会差一天（改用注入的 Clock + 配置 zone）"
                )

    # R6 自证计数
    if len(cron_rows) < MIN_CRON:
        problems.append(f"R6 只解析到 {len(cron_rows)} 个 cron 任务（下限 {MIN_CRON}）：正则没咬住，不许报 OK")
    if len(fixed_rows) < MIN_FIXED:
        problems.append(f"R6 只解析到 {len(fixed_rows)} 个固定间隔任务（下限 {MIN_FIXED}）")
    if files < MIN_FILES:
        problems.append(f"R6 只有 {files} 个文件含 @Scheduled（下限 {MIN_FILES}）")

    if problems:
        for p in problems:
            print(f"[FAIL] {p}")
        print(
            f"[FAIL] cron {len(cron_rows)} 个 / 固定间隔 {len(fixed_rows)} 个 / 文件 {files} 个 / "
            f"yml 默认值 {zone_default} / Dockerfile TZ {docker_tz}（ADR 0200）"
        )
        return 1

    print(
        f"[OK] 定时任务触发时区单一来源：{len(cron_rows)} 个 cron 任务全部带 "
        f"{EXPECTED_ZONE}，{len(fixed_rows)} 个固定间隔任务不带 zone；"
        f"yml 默认值与 Dockerfile 的 ENV TZ 同为 {zone_default}；"
        f"app/src/main 无 ZoneId.systemDefault/LocalDate.now/LocalTime.now/LocalDateTime.now/new Date（ADR 0200）"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
