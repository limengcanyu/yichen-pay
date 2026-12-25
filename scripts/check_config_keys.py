#!/usr/bin/env python3
"""application.yml 里写的每个 `yichen.*` 配置项都必须有代码读它（ADR 0143）。

背景：Spring 对「配置项写了但没人读」不报错——`yichen.refund.lock-timeout-ms` 拼成 `lock-timeout`
之后，`@Value("${yichen.refund.lock-timeout-ms:3000}")` 照样拿到默认值 3000，或者某个新加的 `@Value`
引用了并不存在的键、靠默认值活着，于是「改了 yml 却没效果」，单测 / 集成测试 / mkdocs 全都不失败。

校验只做一个方向：**yml → 代码**。代码里引用了 yml 没写的键是正常的（几乎每个 `@Value` 都带默认值，
并且测试会用 properties 覆盖），反向校验会逼着把所有默认值抄进 yml。

退出码：0 全部可解释；1 存在没人读的键。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
RESOURCES = ROOT / "yichen-pay-app/src/main/resources"
JAVA_ROOTS = [ROOT / "yichen-pay-app/src/main", ROOT / "yichen-pay-core/src/main"]

# ${yichen.x.y:默认值} / 嵌套 ${a:${yichen.x:c}} —— 只认 yichen 前缀，默认值部分靠 `:` 截断
PLACEHOLDER = re.compile(r"\$\{(yichen\.[A-Za-z0-9._-]+)")
CONDITIONAL = re.compile(r"@ConditionalOnProperty\((.*?)\)", re.DOTALL)
ATTR = re.compile(r'(prefix|name|value)\s*=\s*"([^"]+)"')
CONFIG_PROPS = re.compile(r'@ConfigurationProperties\(\s*prefix\s*=\s*"([^"]+)"')
FIELD = re.compile(r"private\s+(?:final\s+)?[\w.<>\[\], ]+?\s+(\w+)\s*(?:=|;)")
CAMEL = re.compile(r"(?<!^)(?=[A-Z])")


def kebab(name: str) -> str:
    """`maxAttempts` 与 `max-attempts` 是同一个键：Spring 的 relaxed binding 两种都接受。"""
    return CAMEL.sub("-", name).lower()


def yml_leaves() -> list[tuple[str, str]]:
    """返回 (文件, 叶子键) 列表；只认 `key: value` 形式的叶子，跳过注释、列表项与多行块。"""
    leaves: list[tuple[str, str]] = []
    for path in sorted(RESOURCES.glob("application*.yml")):
        stack: list[tuple[int, str]] = []
        for raw in path.read_text(encoding="utf-8").split("\n"):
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
            if rest.strip():
                leaves.append((path.name, ".".join(k for _, k in stack)))
    return leaves


def java_sources() -> list[Path]:
    files: list[Path] = []
    for root in JAVA_ROOTS:
        files.extend(sorted(root.rglob("*.java")))
    return files


def read_keys() -> tuple[set[str], set[str], list[tuple[str, frozenset[str]]]]:
    """返回 (精确键集合, 无默认值的键集合, [(prefix, 字段集合)])；键名都已 kebab 化。"""
    exact: set[str] = set()
    no_default: set[str] = set()
    properties: list[tuple[str, frozenset[str]]] = []
    for path in java_sources():
        text = path.read_text(encoding="utf-8")
        for match in PLACEHOLDER.finditer(text):
            exact.add(match.group(1))
            # `${yichen.x}` 后面紧跟 `}` 说明没有写默认值：yml 里缺这个键，启动就会
            # `Could not resolve placeholder` 直接失败（`${yichen.x:}` 的空默认值不算）
            if text[match.end():match.end() + 1] == "}":
                no_default.add(match.group(1))
        for body in CONDITIONAL.findall(text):
            # prefix + name 要拼起来；name 可能是 {"a","b"}，ATTR 已经去过引号，这里只按逗号拆
            prefix = ""
            names: list[str] = []
            for attr, value in ATTR.findall(body):
                if attr == "prefix":
                    prefix = value
                else:
                    names.extend(part.strip().strip("{}").strip() for part in value.split(","))
            for name in filter(None, names):
                exact.add(f"{prefix}.{name}" if prefix else name)
        for prefix in CONFIG_PROPS.findall(text):
            fields = {kebab(name) for name in FIELD.findall(text)}
            properties.append((prefix, frozenset(fields)))
    return {kebab(k) for k in exact}, {kebab(k) for k in no_default}, [
        (kebab(p), f) for p, f in properties
    ]


def explain(key: str, properties: list[tuple[str, frozenset[str]]]) -> bool:
    """`@ConfigurationProperties` 的键按「每一段都能对上该类的一个字段」判定。"""
    for prefix, fields in properties:
        if not key.startswith(prefix + "."):
            continue
        rest = key[len(prefix) + 1:]
        if all(part in fields for part in rest.split(".")):
            return True
    return False


def main() -> int:
    leaves = [(f, kebab(k)) for f, k in yml_leaves() if k.startswith("yichen.")]
    if not leaves:
        sys.exit(f"[FAIL] {RESOURCES.relative_to(ROOT)} 里没有解析到任何 yichen.* 叶子键（格式变了？）")

    exact, no_default, properties = read_keys()
    if not exact and not properties:
        sys.exit("[FAIL] Java 源码里没有解析到任何配置读取点（正则或写法变了？）")

    defined = {k for _, k in leaves}
    unresolved = sorted(no_default - defined)
    orphans = [(f, k) for f, k in leaves if k not in exact and not explain(k, properties)]
    if unresolved:
        print(f"[FAIL] {len(unresolved)} 个占位符没有默认值，yml 里也没定义（启动会解析失败）：")
        for key in unresolved:
            print(f"  - {key}")
        print("\n在 application.yml 补上该键（可以绑定到环境变量，例如 ${ENV_NAME:}）")
        return 1
    if orphans:
        print(f"[FAIL] {len(orphans)} 个 yml 配置项没有代码读它：")
        for file, key in orphans:
            print(f"  - {file}: {key}")
        print("\n确认读取点：grep -rn 'yichen\\.' yichen-pay-app/src/main/java | grep -E '@Value|ConditionalOnProperty'")
        return 1

    print(
        f"[OK] {len(leaves)} 个 yml 叶子键全部可溯源："
        f"占位符/条件注解 {len(exact)} 个键，`@ConfigurationProperties` {len(properties)} 个前缀；"
        f"{len(no_default)} 个无默认值占位符都在 yml 里有定义"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
