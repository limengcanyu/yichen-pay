#!/usr/bin/env python3
"""校验 README 的演示示例与 docs/quickstart.md 同源、示例命中契约且默认值一致（ADR 0212 / ADR 0245 / ADR 0248）。

M163 把 `docs/quickstart.md` 的示例钉到契约与 yml 上（ADR 0211），但当时明确把 README 留在判据外。
README 才是 GitHub 上的第一页，它上面有三个事实至今无人核对：

  * **演示流程代码块**：README「演示流程（fake 渠道，不涉及真实资金）」与 quickstart「演示请求」
    是逐字复制的两份。M163 修了 quickstart 的 3 处 `<id>`（契约是 `{orderNo}`），README 那 3 处
    没动——同一处漂移在 README 仍在；
  * **README 自己的 curl**：API Key 鉴权一节有个 `/api/payments/PO-xxx`（具体示例值，不是占位符），
    契约改了路径它没人管；
  * **README 的端口与 ENV**：`localhost:8080` 与 24 个 `YICHEN_*` / `STRIPE_*` 环境变量名。
    环境变量名写错是**静默**的：Spring 对未知环境变量不报错、不告警，读配置时取默认值——
    「照 README 设了却没用」只有对照 yml 才能发现。

判定分七段：

  R1 同源：README 的演示流程代码块与 quickstart 的演示请求代码块必须逐行相同（去行尾空白与首尾空行）。
     提取方式：fenced ```bash 块里含「# 1. 创建支付」的那一块；两侧各必须恰好 1 块。
  R2 端点：README 全文每个 curl 逻辑命令里以 /api 开头的路径，其「方法 + 路径」必须命中契约。
     路径按 / 切段比对：契约的 `{x}` 段允许两种写法——占位符 `<x>`（必须与契约变量同名，ADR 0161）
     或具体示例值（如 `PO-xxx`，是给人抄的样例编号，不要求同名）。
  R3 请求体：README curl 里 `-d '{...}'` 的内联 JSON，键集合是契约 requestBody schema 的 properties
     子集，且 `required` 一个不缺；JSON 解析失败按 FAIL（不静默跳过）。
  R4 端口：README 里带路径的 `localhost:PORT`（`localhost:8080/api/...`）端口等于 application.yml 的
     `server.port`。
  R5 ENV：README 里出现的 `YICHEN_*` / `STRIPE_*` 名字必须是 application.yml 里的 `${ENV:...}`。
  R6 默认值（ADR 0245）：「## 开发」到「## 发布」之间的使用说明里，手抄的默认值必须等于
     application.yml 的默认值——数值 export 样例（`export ENV=120`）、`ENV`（默认 N 单位）断言、
     请求体默认 N MiB、以及「默认关闭 / 默认 fake」这类措辞锚点；不纳入 Roadmap 里的历史叙述。
     这些值是部署与排障时照抄的第二事实：yml 改了默认值，README 的样例与文案仍停在旧数不会报错。
  R7 运行时承诺（ADR 0248）：README 里手抄的脚本 / 适配器运行时默认值必须等于对应代码或脚本里的
     实际配置——Stripe 通知容忍窗口（5 分钟 ↔ `Duration.ofSeconds(300)`）、`smoke.sh` 健康检查
     上限（`HEALTH_TIMEOUT` 120 秒 ↔ 脚本默认值）、`load-test.js` 压测阈值（失败率 1% / p95
     800 ms ↔ `rate<0.01` / `p(95)<800`）；这是非 application.yml 的运行时常量，改代码后
     README 仍写旧值不会让任何构建失败。

另加自证下限（ADR 0165）：演示块行数、curl 数、/api 请求数、ENV 名数、带路径端口数、R6 各类默认值
断言数、R7 运行时承诺锚点数 / 取值数任一项低于下限直接退出码 2（不是 0），解析口径失灵时不许
「0 条全合规」。

复用：契约解析与 curl 折行、URL 形态等取自 `check_quickstart_contract`（ADR 0211）——同一把尺子。
只读脚本，不修改任何文件。第 55 个脚本 `check_readme_examples.py`，CI 在 docs job 里运行（与
check_quickstart_contract.py 相邻，都需要 PyYAML）。
"""

from __future__ import annotations

import json
import re
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import check_config_defaults as cd  # noqa: E402  ADR 0201：yml 叶子键 / 默认值解析的单一来源
import check_quickstart_contract as qs  # noqa: E402  ADR 0211：契约解析 / curl 折行的单一来源

ROOT = Path(__file__).resolve().parent.parent
README = ROOT / "README.md"
QUICKSTART = ROOT / "docs/quickstart.md"
YML = qs.YML
STRIPE_GATEWAY = (
    ROOT
    / "yichen-pay-adapter-stripe/src/main/java/io/github/rock/yichen/pay/adapter/stripe/"
    / "StripePaymentGateway.java"
)
SMOKE = ROOT / "scripts/smoke.sh"
LOAD_TEST = ROOT / "scripts/load-test.js"

MIN_DEMO_LINES = 10
MIN_CURLS = 5
MIN_API_REQUESTS = 4
MIN_ENVS = 15
MIN_HOST_PORTS = 3
MIN_NUMERIC_EXPORTS = 6
MIN_ENV_DEFAULT_CLAIMS = 3
MIN_MIB_CLAIMS = 2
MIN_PHRASE_DEFAULTS = 5
MIN_RUNTIME_ANCHORS = 3
MIN_RUNTIME_VALUES = 4

DEV_HEADING = "## 开发"
RELEASE_HEADING = "## 发布"

FENCE = re.compile(r"```bash\n(.*?)```", re.S)
DEMO_MARK = "# 1. 创建支付"
ENV_NAME = re.compile(r"\b((?:YICHEN|STRIPE)_[A-Z0-9_]+)\b")
NUMERIC_EXPORT = re.compile(
    r"^\s*export\s+((?:YICHEN|STRIPE)_[A-Z0-9_]+)=(-?\d+)\b", re.M
)
ENV_DEFAULT_CLAIM = re.compile(r"`((?:YICHEN|STRIPE)_[A-Z0-9_]+)`[^\n]*?默认\s*(\d+)")
MIB_CLAIM = re.compile(r"默认[^。\n]*?(\d+(?:\.\d+)?)\s*MiB")
BOOL_DEFAULTS: tuple[tuple[re.Pattern[str], str], ...] = (
    (re.compile(r"限流默认(开启|关闭)"), "yichen.rate-limit.enabled"),
    (re.compile(r"演示接口 /api/dev/\.\.\. 默认(开启|关闭)"), "yichen.dev-endpoints-enabled"),
)
BOOL_BY_WORD = {"开启": "true", "关闭": "false"}
GATEWAY_DEFAULT_PATTERNS: tuple[tuple[re.Pattern[str], str], ...] = (
    (re.compile(r"默认使用 `([^`]+)` 渠道"), "yichen.gateway"),
    (re.compile(r"默认走 (\S+)"), "yichen.gateway"),
    (re.compile(r"默认 ([a-z0-9-]+) 渠道"), "yichen.gateway"),
)
STRIPE_WINDOW_CLAIM = re.compile(r"`Stripe-Signature`\s*验签，超过\s*(\d+)\s*分钟的通知会被拒绝")
STRIPE_WINDOW_CODE = re.compile(
    r"new\s+StripeSignatureVerifier\(\s*webhookSecret\s*,\s*"
    r"Duration\.of(Seconds|Minutes)\((\d+)\)\s*\)"
)
HEALTH_TIMEOUT_CLAIM = re.compile(r"`HEALTH_TIMEOUT`\s*默认\s*(\d+)\s*秒")
HEALTH_TIMEOUT_CODE = re.compile(r'^\s*HEALTH_TIMEOUT="\$\{HEALTH_TIMEOUT:-(\d+)\}"', re.M)
LOAD_TEST_CLAIM = re.compile(
    r"阈值要求失败率低于\s*(\d+(?:\.\d+)?)%[、，,]\s*p95\s*低于\s*(\d+)\s*ms"
)
LOAD_TEST_RATE_CODE = re.compile(r"http_req_failed:\s*\[['\"]rate<\s*(\d+(?:\.\d+)?)\s*['\"]\]")
LOAD_TEST_P95_CODE = re.compile(r"http_req_duration:\s*\[['\"]p\(95\)<\s*(\d+)\s*['\"]\]")


def runtime_single(
    pattern: re.Pattern[str], text: str, label: str, parse_problems: list[str]
) -> re.Match[str] | None:
    hits = list(pattern.finditer(text))
    if len(hits) != 1:
        parse_problems.append(f"R7 README 中 {label} 锚点应恰好命中 1 处，实测 {len(hits)} 处")
        return None
    return hits[0]


def runtime_source_single(
    pattern: re.Pattern[str], text: str, label: str, parse_problems: list[str]
) -> re.Match[str] | None:
    hits = list(pattern.finditer(text))
    if len(hits) != 1:
        parse_problems.append(f"R7 运行时来源 {label} 应恰好命中 1 处，实测 {len(hits)} 处")
        return None
    return hits[0]


def check_runtime_claims(
    readme: str, problems: list[str], parse_problems: list[str]
) -> tuple[int, int]:
    """R7：README 运行时承诺 ↔ 适配器 / 脚本里的真实常量（ADR 0248）。"""
    anchors = 0
    values = 0

    try:
        stripe_code = STRIPE_GATEWAY.read_text(encoding="utf-8")
        smoke_code = SMOKE.read_text(encoding="utf-8")
        load_code = LOAD_TEST.read_text(encoding="utf-8")
    except OSError as exc:
        parse_problems.append(f"R7 读不到运行时来源文件：{exc}")
        return 0, 0

    # 1) Stripe 通知容忍窗口：README 分钟 ↔ adapter Duration
    hit = runtime_single(STRIPE_WINDOW_CLAIM, readme, "Stripe 通知容忍窗口", parse_problems)
    if hit:
        anchors += 1
        code_hit = runtime_source_single(
            STRIPE_WINDOW_CODE, stripe_code, "StripeSignatureVerifier 容忍窗口", parse_problems
        )
        if code_hit:
            values += 1
            unit = code_hit.group(1)
            amount = int(code_hit.group(2))
            code_seconds = amount if unit == "Seconds" else amount * 60
            doc_minutes = int(hit.group(1))
            if doc_minutes * 60 != code_seconds:
                problems.append(
                    f"R7 README 写 Stripe 通知超过 {doc_minutes} 分钟会拒绝，"
                    f"StripePaymentGateway 容忍窗口是 {code_seconds} 秒"
                )

    # 2) smoke.sh 健康检查上限：README 秒 ↔ 脚本默认值
    hit = runtime_single(HEALTH_TIMEOUT_CLAIM, readme, "HEALTH_TIMEOUT 默认值", parse_problems)
    if hit:
        anchors += 1
        code_hit = runtime_source_single(
            HEALTH_TIMEOUT_CODE, smoke_code, "smoke.sh HEALTH_TIMEOUT 默认值", parse_problems
        )
        if code_hit:
            values += 1
            doc_seconds = int(hit.group(1))
            code_seconds = int(code_hit.group(1))
            if doc_seconds != code_seconds:
                problems.append(
                    f"R7 README 写 HEALTH_TIMEOUT 默认 {doc_seconds} 秒，"
                    f"scripts/smoke.sh 默认值是 {code_seconds} 秒"
                )

    # 3) load-test.js 阈值：README 失败率 / p95 ↔ k6 thresholds
    hit = runtime_single(LOAD_TEST_CLAIM, readme, "压测阈值", parse_problems)
    if hit:
        anchors += 1
        rate_hit = runtime_source_single(
            LOAD_TEST_RATE_CODE, load_code, "load-test.js http_req_failed 阈值", parse_problems
        )
        p95_hit = runtime_source_single(
            LOAD_TEST_P95_CODE, load_code, "load-test.js http_req_duration 阈值", parse_problems
        )
        doc_percent = float(hit.group(1))
        doc_p95 = int(hit.group(2))
        if rate_hit:
            values += 1
            code_rate = float(rate_hit.group(1))
            if abs(doc_percent / 100 - code_rate) > 1e-9:
                problems.append(
                    f"R7 README 写压测失败率低于 {hit.group(1)}%，"
                    f"scripts/load-test.js 阈值是 rate<{rate_hit.group(1)}"
                )
        if p95_hit:
            values += 1
            code_p95 = int(p95_hit.group(1))
            if doc_p95 != code_p95:
                problems.append(
                    f"R7 README 写压测 p95 低于 {doc_p95} ms，"
                    f"scripts/load-test.js 阈值是 p(95)<{code_p95}"
                )

    if anchors < MIN_RUNTIME_ANCHORS or values < MIN_RUNTIME_VALUES:
        parse_problems.append(
            f"R7 README 运行时承诺只核对到 {anchors} 个锚点 / {values} 个取值"
            f"（下限 {MIN_RUNTIME_ANCHORS} / {MIN_RUNTIME_VALUES}）"
        )
    return anchors, values


def demo_block(text: str) -> list[str]:
    """含「# 1. 创建支付」的那个 fenced bash 块，返回去行尾空白后的行。"""
    blocks = [m.group(1) for m in FENCE.finditer(text) if DEMO_MARK in m.group(1)]
    if len(blocks) != 1:
        return []
    return [line.rstrip() for line in blocks[0].strip("\n").splitlines()]


def usage_section(text: str) -> str:
    """README 的使用说明区间：从「## 开发」到「## 发布」；Roadmap 是历史记录不纳入。"""
    start_match = re.search(rf"^{re.escape(DEV_HEADING)}\s*$", text, re.M)
    end_match = re.search(rf"^{re.escape(RELEASE_HEADING)}", text, re.M)
    if start_match is None or end_match is None or end_match.start() <= start_match.start():
        return ""
    return text[start_match.start() : end_match.start()]


def resolve(method: str, path: str, ops: dict[tuple[str, str], dict[str, object]]):
    """按「方法 + 段数 + 字面段」在契约里找操作，再核对变量位置上的占位符名。

    返回 (entry, problem)。entry 为 None 且 problem 为 None 说明路径压根命中不了；
    entry 非空、problem 非空说明位置对了但占位符名与契约不一致。
    """
    segs = path.strip("/").split("/")
    for (m, _), entry in ops.items():
        if m != method:
            continue
        contract_path = str(entry["path"])
        csegs = contract_path.strip("/").split("/")
        if len(csegs) != len(segs):
            continue
        ok = True
        mismatch: str | None = None
        for got, want in zip(segs, csegs):
            if want.startswith("{") and want.endswith("}"):
                var = want[1:-1]
                holder = qs.HOLDER.fullmatch(got)
                if holder is not None and holder.group(1) != var and mismatch is None:
                    mismatch = (
                        f"R2 {method} {path} 的占位符 <{holder.group(1)}> 与契约路径变量 {{{var}}}"
                        f"（{contract_path}）不一致"
                    )
                # 具体示例值（如 PO-xxx）：是给人抄的样例编号，不要求同名
            elif got != want:
                ok = False
                break
        if ok:
            return entry, mismatch
    return None, None


def main() -> int:
    readme = README.read_text(encoding="utf-8")
    quickstart = QUICKSTART.read_text(encoding="utf-8")
    ops, _ = qs.contract()
    problems: list[str] = []
    parse_problems: list[str] = []

    # ---- R1 演示块同源 ----
    readme_block = demo_block(readme)
    quick_block = demo_block(quickstart)
    if not readme_block:
        problems.append("R1 README 里找不到含「# 1. 创建支付」的 fenced bash 块（或不止一块）")
    if not quick_block:
        problems.append("R1 quickstart 里找不到含「# 1. 创建支付」的 fenced bash 块（或不止一块）")
    if readme_block and quick_block and readme_block != quick_block:
        first = next(
            (i for i, (a, b) in enumerate(zip(readme_block, quick_block)) if a != b),
            min(len(readme_block), len(quick_block)),
        )
        left = readme_block[first] if first < len(readme_block) else "（缺）"
        right = quick_block[first] if first < len(quick_block) else "（缺）"
        problems.append(
            f"R1 README 与 quickstart 的演示块从第 {first + 1} 行起不同"
            f"（{len(readme_block)} / {len(quick_block)} 行）：README={left!r} quickstart={right!r}"
        )

    # ---- R2 / R3：README 全文 curl ----
    curls = qs.logical_curls(readme)
    api_requests = 0
    bodies = 0
    for cmd in curls:
        url_match = qs.CURL_URL.search(cmd)
        if url_match is None:
            problems.append(f"R2 这条 curl 取不到 URL（解析器问题）：{cmd.strip()[:100]}")
            continue
        parts = qs.URL_PARTS.match(url_match.group(0))
        if parts is None:
            problems.append(f"R2 URL 形态不认识：{url_match.group(0)}")
            continue
        path = (parts.group(3) or "/").split("?")[0].rstrip("/") or "/"
        if not path.startswith("/api"):
            continue
        api_requests += 1
        meth = qs.CURL_METHOD.search(cmd)
        method = (meth.group(1) if meth else "GET").upper()
        entry, problem = resolve(method, path, ops)
        if problem is not None:
            problems.append(problem)
        if entry is None:
            problems.append(f"R2 {method} {path} 在契约里找不到同一形状的操作")
            continue

        data = qs.CURL_DATA.search(cmd) or qs.CURL_DATA2.search(cmd)
        if data is None:
            continue
        bodies += 1
        raw = data.group(1)
        try:
            payload = json.loads(raw)
        except json.JSONDecodeError as exc:
            problems.append(f"R3 {method} {path} 的 -d 不是合法 JSON（{exc.msg}）：{raw[:90]}")
            continue
        schema = entry["schema"]
        if schema is None:
            problems.append(f"R3 {method} {path} 在契约里没有 requestBody schema，示例却带了 body")
            continue
        if not isinstance(payload, dict):
            problems.append(f"R3 {method} {path} 的 -d 不是 JSON 对象")
            continue
        props = set((schema.get("properties") or {}).keys())
        required = set(schema.get("required") or [])
        extra = sorted(set(payload.keys()) - props)
        missing = sorted(required - set(payload.keys()))
        if extra:
            problems.append(f"R3 {method} {path} 的 body 多出契约没有的键 {extra}")
        if missing:
            problems.append(f"R3 {method} {path} 的 body 缺契约必填键 {missing}")

    # ---- R4 端口 ----
    port_match = re.search(r"^server:\s*\n\s+port:\s*(\d+)", YML.read_text(encoding="utf-8"), re.M)
    port = port_match.group(1) if port_match else ""
    host_ports = qs.LOCAL_HOST_PATH.findall(readme)
    for seen, _ in host_ports:
        if seen != port:
            problems.append(f"R4 README 里写 localhost:{seen}，server.port 是 {port}")

    # ---- R5 ENV ----
    env_default = {
        env for env, _ in qs.ENV_PLACEHOLDER.findall(YML.read_text(encoding="utf-8"))
    }
    env_names = sorted(set(ENV_NAME.findall(readme)))
    for name in env_names:
        if name not in env_default:
            problems.append(f"R5 README 提到 {name}，application.yml 里没有 ${{{name}:...}} 这个占位符")

    # ---- R6 README 使用章节里的默认值 ----
    usage = usage_section(readme)
    if not usage:
        problems.append(f"R6 README 里找不到「{DEV_HEADING}」到「{RELEASE_HEADING}」的使用章节区间")
    yml_text = YML.read_text(encoding="utf-8")
    leaves, _ = cd.yml_leaves()
    leaf_defaults = {key: cd.effective_default(raw) for key, raw in leaves.items()}
    env_defaults: dict[str, set[str]] = {}
    for name, default in cd.placeholders(yml_text):
        if name.startswith(("YICHEN_", "STRIPE_")):
            env_defaults.setdefault(name, set()).add(default)

    def single_env_default(name: str) -> str | None:
        values = env_defaults.get(name)
        if not values:
            problems.append(f"R6 README 的默认值断言引用了 {name}，application.yml 里没有这个占位符")
            return None
        if len(values) != 1:
            problems.append(f"R6 {name} 在 application.yml 里有多个默认值 {sorted(values)}，无法单一比较")
            return None
        return next(iter(values))

    numeric_exports = NUMERIC_EXPORT.findall(usage)
    for name, written in numeric_exports:
        expected = single_env_default(name)
        if expected is not None and expected != written:
            problems.append(
                f"R6 README 配置样例 `export {name}={written}` 与 application.yml 默认值 {expected} 不一致"
            )

    env_default_claims = ENV_DEFAULT_CLAIM.findall(usage)
    for name, written in env_default_claims:
        expected = single_env_default(name)
        if expected is not None and expected != written:
            problems.append(
                f"R6 README 写 {name} 默认 {written}，与 application.yml 默认值 {expected} 不一致"
            )

    mib_claims = MIB_CLAIM.findall(usage)
    max_body_raw = leaf_defaults.get("yichen.security.max-request-body-bytes")
    if max_body_raw is None or not max_body_raw.isdigit():
        problems.append(
            "R6 application.yml 缺少整数字面量 yichen.security.max-request-body-bytes，"
            "无法核对请求体默认 MiB"
        )
    else:
        max_body = int(max_body_raw)
        for written in mib_claims:
            if abs(float(written) * 1024 * 1024 - max_body) > 1e-6:
                problems.append(
                    f"R6 README 写请求体默认 {written} MiB，application.yml 默认值是 "
                    f"{max_body} 字节（{max_body / (1024 * 1024):g} MiB）"
                )

    phrase_hits = 0
    for pattern, key in BOOL_DEFAULTS:
        matches = pattern.findall(usage)
        if len(matches) != 1:
            problems.append(
                f"R6 README 使用章节里布尔默认值锚点 /{pattern.pattern}/ 应恰好命中 1 处，实测 {len(matches)} 处"
            )
            continue
        phrase_hits += 1
        written = matches[0] if isinstance(matches[0], str) else matches[0][0]
        expected = BOOL_BY_WORD[written]
        actual = leaf_defaults.get(key)
        if actual != expected:
            problems.append(
                f"R6 README 写「默认{written}」（{key} 应为 {expected}），"
                f"但 application.yml 的 {key} 默认值是 {actual!r}"
            )
    for pattern, key in GATEWAY_DEFAULT_PATTERNS:
        matches = pattern.findall(usage)
        if len(matches) != 1:
            problems.append(
                f"R6 README 使用章节里默认渠道锚点 /{pattern.pattern}/ 应恰好命中 1 处，实测 {len(matches)} 处"
            )
            continue
        phrase_hits += 1
        written = matches[0] if isinstance(matches[0], str) else matches[0][0]
        actual = leaf_defaults.get(key)
        if actual != written:
            problems.append(
                f"R6 README 写默认渠道是 {written!r}，但 application.yml 的 {key} 默认值是 {actual!r}"
            )

    # ---- R7 运行时承诺（非 yml 常量，ADR 0248） ----
    runtime_anchors, runtime_values = check_runtime_claims(readme, problems, parse_problems)

    if parse_problems:
        print("[FAIL] R7 解析口径失效——先确认锚点与来源文件，不要当成业务缺口：")
        for item in parse_problems:
            print(f"  - {item}")
        return 2

    # ---- 自证下限 ----
    below: list[str] = []
    if len(readme_block) < MIN_DEMO_LINES:
        below.append(f"README 演示块只解析到 {len(readme_block)} 行（下限 {MIN_DEMO_LINES}）")
    if len(curls) < MIN_CURLS:
        below.append(f"README 的 curl 只解析到 {len(curls)} 条（下限 {MIN_CURLS}）")
    if api_requests < MIN_API_REQUESTS:
        below.append(f"README 的 /api 请求只解析到 {api_requests} 个（下限 {MIN_API_REQUESTS}）")
    if len(env_names) < MIN_ENVS:
        below.append(f"README 的 ENV 名只解析到 {len(env_names)} 个（下限 {MIN_ENVS}）")
    if len(host_ports) < MIN_HOST_PORTS:
        below.append(f"README 带路径的 localhost:PORT 只解析到 {len(host_ports)} 个（下限 {MIN_HOST_PORTS}）")
    if len(numeric_exports) < MIN_NUMERIC_EXPORTS:
        below.append(f"R6 README 数值 export 只解析到 {len(numeric_exports)} 处（下限 {MIN_NUMERIC_EXPORTS}）")
    if len(env_default_claims) < MIN_ENV_DEFAULT_CLAIMS:
        below.append(
            f"R6 README ENV 默认值断言只解析到 {len(env_default_claims)} 处（下限 {MIN_ENV_DEFAULT_CLAIMS}）"
        )
    if len(mib_claims) < MIN_MIB_CLAIMS:
        below.append(f"R6 README 请求体默认 MiB 断言只解析到 {len(mib_claims)} 处（下限 {MIN_MIB_CLAIMS}）")
    if phrase_hits < MIN_PHRASE_DEFAULTS:
        below.append(
            f"R6 README 措辞默认断言只命中 {phrase_hits} 条（下限 {MIN_PHRASE_DEFAULTS}）"
        )

    if below and not problems:
        print("[FAIL] 解析下限失守——先确认解析器，不要当成业务缺口：")
        for item in below:
            print(f"  - {item}")
        return 2

    if problems:
        print(f"[FAIL] README 的示例与 quickstart / 契约有 {len(problems)} 处不一致：")
        for item in problems:
            print(f"  - {item}")
        if below:
            print("  另有解析下限失守（可能是同一次变异导致的连带）：")
            for item in below:
                print(f"  - {item}")
        return 1

    print("[OK] README 的演示示例与 quickstart 同源、示例命中契约：")
    print(f"  演示块 {len(readme_block)} 行与 quickstart 逐行相同；curl {len(curls)} 条、/api 请求 {api_requests} 个命中契约")
    print(f"  内联 body {bodies} 处；带路径的 localhost:PORT {len(host_ports)} 个 = server.port = {port}")
    print(f"  ENV 名 {len(env_names)} 个全部在 application.yml 有占位符")
    print(
        "  R6 默认值一致：数值 export "
        f"{len(numeric_exports)} 处 / ENV 默认断言 {len(env_default_claims)} 处 / "
        f"请求体 MiB {len(mib_claims)} 处 / 措辞默认 {phrase_hits} 条"
    )
    print(
        f"  R7 运行时承诺一致：{runtime_anchors} 个锚点 / {runtime_values} 个取值"
        "（Stripe 容忍窗口 / HEALTH_TIMEOUT / 压测速率与 p95）"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())