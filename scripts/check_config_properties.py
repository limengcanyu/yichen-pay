#!/usr/bin/env python3
"""`@ConfigurationProperties` 的每个字段都要在 application.yml 里有对应的键，且默认值一致（ADR 0153）。

背景：ADR 0143 只守了「yml → 代码」一个方向（写进 yml 的键必须有人读）。反方向——配置类的字段 →
yml 的键——没人看：

- 字段在 yml 里没有键时，Spring 拿字段初始化器（或 Java 隐式默认值）活着，**不报任何错**。
  `yichen.ledger.integrity.*` 就是这样：`docs/operations.md` 写着「巡检默认关闭
  （`yichen.ledger.integrity.enabled=false`）」，而 application.yml 里连这段都没有；
- 字段默认值与 yml `${ENV:默认值}` 的默认值是两份独立的真相，改一处忘另一处时，
  「yml 有键」与「键被 profile 覆盖 / 被删」两条路径给出不同行为，且只有后者静默生效；
- 同一前缀若有两个 `@ConfigurationProperties` 类，不属于自己的键按 `ignoreUnknownFields` 静默丢弃。

三件事：字段 → yml 键存在；字段默认值 ↔ yml 默认值一致；同一前缀只许一个配置类。

退出码：0 全部对齐；1 存在缺失 / 不一致 / 前缀冲突。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
RESOURCES = ROOT / "yichen-pay-app/src/main/resources"
JAVA_ROOTS = [ROOT / "yichen-pay-app/src/main", ROOT / "yichen-pay-core/src/main"]

CONFIG_PROPS = re.compile(r'@ConfigurationProperties\(\s*(?:prefix\s*=\s*)?"([^"]+)"')
CLASS_DECL = re.compile(r"\bclass\s+(\w+)[^{]*\{")
# private 字段；跳过 static（常量不是配置项）。group3 是初始化器，可能为 None
FIELD = re.compile(
    r"private\s+(?:(static)\s+)?(?:final\s+)?([\w.<>\[\], ?]+?)\s+(\w+)\s*(?:=\s*([^;]+))?;"
)
PLACEHOLDER = re.compile(r"\$\{(yichen\.[A-Za-z0-9._-]+)")
CONDITIONAL = re.compile(r"@ConditionalOnProperty\((.*?)\)", re.DOTALL)
ATTR = re.compile(r'(prefix|name|value)\s*=\s*"([^"]+)"')
CAMEL = re.compile(r"(?<!^)(?=[A-Z])")

PRIMITIVE_DEFAULTS = {
    "boolean": "false",
    "int": "0",
    "long": "0",
    "short": "0",
    "byte": "0",
    "double": "0",
    "float": "0",
}

# 允许字段在 application.yml 里没有键；必须写理由，且未命中差异时报失效
ALLOWED_MISSING: dict[str, str] = {}

MIN_CLASSES = 4
MIN_FIELDS = 20
MIN_YML_KEYS = 50


def kebab(name: str) -> str:
    """`maxAttempts` 与 `max-attempts` 是同一个键：Spring 的 relaxed binding 两种都接受。"""
    return CAMEL.sub("-", name).lower()


def yml_leaves() -> dict[str, str]:
    """返回 `叶子键 -> 原始值`；口径与 ADR 0143 的 check_config_keys.py 一致。"""
    leaves: dict[str, str] = {}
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
                leaves[".".join(k for _, k in stack)] = rest.strip()
    return leaves


def placeholder_default(value: str) -> str | None:
    """取 `${NAME:默认}` 的默认值；无默认值返回 None，纯字面量返回自身。"""
    text = value.strip()
    if len(text) >= 2 and text[0] == text[-1] and text[0] in "\"'":
        text = text[1:-1].strip()
    if not text.startswith("${"):
        return text
    depth = 0
    end = -1
    for index, char in enumerate(text):
        if char == "{":
            depth += 1
        elif char == "}":
            depth -= 1
            if depth == 0:
                end = index
                break
    if end < 0:
        return None
    inner = text[2:end]
    # 顶层冒号之后才是默认值；名字里不会有冒号，直接按第一个冒号切
    _, sep, default = inner.partition(":")
    if not sep:
        return None
    return placeholder_default(default)


def normalise(value: str) -> str:
    text = value.strip()
    if len(text) >= 2 and text[0] == text[-1] and text[0] in "\"'":
        text = text[1:-1]
    lowered = text.lower()
    if lowered in ("true", "false"):
        return lowered
    return text


def class_body(text: str, start: int) -> tuple[str, int]:
    """从 `{` 之后开始取到与之配对的 `}`，返回 (body, 结束位置)。"""
    depth = 1
    index = start
    while depth and index < len(text):
        if text[index] == "{":
            depth += 1
        elif text[index] == "}":
            depth -= 1
        index += 1
    return text[start:index - 1], index


def own_fields(body: str) -> list[tuple[str, str, str | None]]:
    """取本层字段，跳过嵌套类自己的 body（它的字段属于下一层）。"""
    fields: list[tuple[str, str, str | None]] = []
    cursor = 0
    while cursor < len(body):
        match = CLASS_DECL.search(body, cursor)
        if not match:
            fields += scan_fields(body[cursor:])
            break
        fields += scan_fields(body[cursor:match.start()])
        _, cursor = class_body(body, match.end())
    return fields


def scan_fields(chunk: str) -> list[tuple[str, str, str | None]]:
    found: list[tuple[str, str, str | None]] = []
    for match in FIELD.finditer(chunk):
        if match.group(1):
            continue
        found.append((match.group(2).strip(), match.group(3), match.group(4)))
    return found


def nested_classes(text: str) -> dict[str, str]:
    classes: dict[str, str] = {}
    for match in CLASS_DECL.finditer(text):
        classes[match.group(1)], _ = class_body(text, match.end())
    return classes


def read_referenced_keys() -> set[str]:
    """`@Value` / `@ConditionalOnProperty` 精确读到的键（kebab 化），与 ADR 0143 同一口径。"""
    keys: set[str] = set()
    for root in JAVA_ROOTS:
        for path in sorted(root.rglob("*.java")):
            text = path.read_text(encoding="utf-8")
            for match in PLACEHOLDER.finditer(text):
                keys.add(kebab(match.group(1)))
            for body in CONDITIONAL.findall(text):
                prefix = ""
                names: list[str] = []
                for attr, value in ATTR.findall(body):
                    if attr == "prefix":
                        prefix = value
                    else:
                        names.extend(part.strip().strip("{}").strip() for part in value.split(","))
                for name in filter(None, names):
                    keys.add(kebab(f"{prefix}.{name}" if prefix else name))
    return keys


def expand(class_name: str, path: str, classes: dict[str, str], out: list, skipped: list) -> None:
    for type_name, name, init in own_fields(classes[class_name]):
        key = f"{path}.{kebab(name)}"
        inner = type_name.split("<")[0].strip()
        if inner in classes and inner != class_name:
            expand(inner, key, classes, out, skipped)
            continue
        # init 为 None＝没有初始化器，不能当成空串：boolean / 整型要按 Java 隐式默认值参与比对
        text = None if init is None else init.strip()
        out.append((key, inner, text))
        if text is None and inner not in PRIMITIVE_DEFAULTS:
            skipped.append((key, inner))


def field_default(type_name: str, init: str | None) -> str | None:
    """两侧都显式才有得比：`String` / 对象无初始化器是 null，与空串不可比。"""
    if init is None:
        return PRIMITIVE_DEFAULTS.get(type_name)
    text = init.strip()
    if re.fullmatch(r"-?\d+", text) or re.fullmatch(r"true|false", text):
        return normalise(text)
    if re.fullmatch(r'"[^"\\]*"', text) or re.fullmatch(r"'[^'\\]*'", text):
        return normalise(text)
    return None


def main() -> int:
    classes: dict[str, str] = {}
    prefixes: dict[str, str] = {}
    conflicts: list[str] = []
    for root in JAVA_ROOTS:
        for path in sorted(root.rglob("*.java")):
            text = path.read_text(encoding="utf-8")
            match = CONFIG_PROPS.search(text)
            if not match:
                continue
            prefix = match.group(1)
            if prefix in prefixes and prefixes[prefix] != path.name:
                conflicts.append(f"{path.name} 与 {prefixes[prefix]} 都用 prefix={prefix}")
            prefixes[prefix] = path.name
            for name, body in nested_classes(text).items():
                classes.setdefault(name, body)
            root_class = re.search(r"public\s+class\s+(\w+)", text) or CLASS_DECL.search(text)
            classes[f"__root__{path.stem}"] = (root_class.group(1), prefix)

    roots = [(name[8:], value[0], value[1]) for name, value in classes.items()
             if isinstance(value, tuple) and name.startswith("__root__")]
    if len(roots) < MIN_CLASSES:
        sys.exit(f"[FAIL] 只解析到 {len(roots)} 个 @ConfigurationProperties 类（守卫 {MIN_CLASSES}）：正则或写法变了？")

    fields: list[tuple[str, str, str]] = []
    skipped: list[tuple[str, str]] = []
    for _, root_class, prefix in sorted(roots):
        expand(root_class, prefix, classes, fields, skipped)
    if len(fields) < MIN_FIELDS:
        sys.exit(f"[FAIL] 只展开到 {len(fields)} 个配置键（守卫 {MIN_FIELDS}）：嵌套展开逻辑可能失效")

    leaves = {k: v for k, v in yml_leaves().items() if k.startswith("yichen.")}
    if len(leaves) < MIN_YML_KEYS:
        sys.exit(f"[FAIL] application.yml 只解析到 {len(leaves)} 个 yichen.* 叶子键（守卫 {MIN_YML_KEYS}）")

    problems: list[str] = []
    used_allow: set[str] = set()
    for key, type_name, init in fields:
        if key in leaves:
            continue
        if key in ALLOWED_MISSING:
            used_allow.add(key)
            continue
        problems.append(f"  缺键：{key}（{type_name}，代码默认 {field_default(type_name, init) or '无'}）")

    compared = 0
    for key, type_name, init in fields:
        if key not in leaves:
            continue
        declared = field_default(type_name, init)
        configured = placeholder_default(leaves[key])
        if declared is None or configured is None:
            continue
        compared += 1
        if normalise(declared) != normalise(configured):
            problems.append(
                f"  默认值不一致：{key} 代码={normalise(declared)} yml={normalise(configured)}（{leaves[key]}）"
            )

    problems += [f"  前缀冲突：{item}" for item in conflicts]

    referenced = read_referenced_keys()
    field_keys = {key for key, _, _ in fields}
    prefix_list = [prefix for _, _, prefix in roots]
    extra = []
    under_prefix = 0
    for key in sorted(leaves):
        if key in field_keys:
            continue
        owner = max((p for p in prefix_list if key.startswith(p + ".")), key=len, default=None)
        if not owner:
            continue
        under_prefix += 1
        if key not in referenced:
            extra.append(f"  {key} 落在 {owner} 前缀下，既不是字段也没被 @Value 读到")

    stale = sorted(set(ALLOWED_MISSING) - used_allow)
    if stale:
        problems.append(f"  豁免已失效（豁免的键现在 yml 里有了，请删掉豁免）：{', '.join(stale)}")
    problems += extra

    if problems:
        print(f"[FAIL] @ConfigurationProperties 与 application.yml 有 {len(problems)} 处不一致：")
        for line in problems:
            print(line)
        print("\n补 yml 键（带 ${ENV:默认}）或修默认值；确需例外写进 ALLOWED_MISSING 并说明理由")
        return 1

    print(
        f"[OK] {len(roots)} 个 @ConfigurationProperties 类展开 {len(fields)} 个键，"
        f"全部在 application.yml 有对应键；默认值比对了 {compared} 组全部一致"
        f"（{len(skipped)} 个键因字段无初始化器且非基本类型，只查存在性不比默认值）；"
        f"前缀互不重复；前缀下另有 {under_prefix} 个非字段键（@Scheduled / @Value 用）均由 @Value 精确读到"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
