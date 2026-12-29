#!/usr/bin/env python3
"""校验控制台每个写入口都自己有一条门禁，兜底只承载读（ADR 0204）。

背景：`ConsoleSecurityConfig` 的授权表末尾原来是一条 catch-all：

    .requestMatchers("/api/console/**").authenticated()

对读接口这是合适的默认值（商户按租户切片，ADR 0196 的守卫保证）；对**写接口**它是最坏的默认值：
新增一个写端点，作者只要忘了写 matcher，它就自动对**所有登录用户**开放，构建全绿。
M156 实测：47 个写端点里 10 个没有自己的门禁、只靠这条兜底（登出、支付悬回查、套餐四件、
结算确认/单份出单/单批快照、Webhook 死信重试）——它们恰好都应该对商户开放，所以没人抱怨，
但同一机制下「本该给平台管理员的写端点」也会静默开放，而三条既有守卫都不覆盖：
租户切片守卫的 docstring 明写「只覆盖 GET」，路由守卫只管前端菜单，写审计守卫只管留痕。

另一处缺口：租户切片守卫的 R3「matcher 必须命中映射」是拿 GET 端点比对的——把方法写成 GET 的
写 matcher 会被它判为「活着」，而那个写端点仍在兜底（ADR 0196 事故在写侧的翻版）。

判定分六段（解析器复用 `check_console_tenant_scope.py`，两侧共用同一套 Java 解析）：

  R1 显式门禁：每个写端点（POST / PUT / PATCH / DELETE）必须命中至少一条**显式** matcher——
     把 catch-all 从表里剔掉后仍能命中。只靠兜底的写端点一律报红。
  R2 公开写端点：写端点的门禁不得是 permitAll；唯一例外 `POST /api/console/auth/login` 必须写在
     白名单里（僵尸白名单报错），且公开写端点**恰好一条**——多一条就说明有人把写入口放进了公开组。
  R3 兜底结构：catch-all 必须是 `denyAll()`，且必须存在 `GET /api/console/**` 与
     `HEAD /api/console/**` 的 `authenticated()` 两条。兜底退回 authenticated()、或 GET 行被删掉，都红。
  R4 写 matcher 必活：每条 `/api/console/` 开头、带方法的规则必须命中**同方法**的真实端点。方法写错
     （`POST /payments/*/close` 写成 GET）或路径拼错，都会让那条规则变成死规则、端点回落到 denyAll
     （403 的静默失效，配置本身看不出）。判定遍历**全部**带方法的规则而非只挑写方法——写成 GET 的
     写规则会从写侧视野里消失，正是要抓的那一种。
  R5 精确度优先：写端点被多条规则覆盖时，段数最多的那条决定门禁（Spring 按声明顺序匹配，精确规则
     必须写在宽规则之前才能生效）。断言最终门禁等于「最精确规则的门禁」；多条同段数却门禁不一致，
     说明配置本身有歧义，也红。
  R6 自证计数（ADR 0165）：写端点 ≥ 45、显式命中 ≥ 45、写 matcher ≥ 30、AUTH 档 ≥ 25、
     ADMIN 档 ≥ 15、matcher 总数 ≥ 50；任何一侧退化成 0 都不许报 OK。

只读脚本，不修改任何文件。CI 在 console job 里运行。
"""

from __future__ import annotations

import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

from check_console_tenant_scope import (  # noqa: E402
    ADMIN,
    AUTH,
    OTHER,
    PUBLIC,
    gate_of,
    path_matches,
    read_endpoints,
    read_matchers,
)

CATCH_ALL = "/api/console/**"
WRITE_METHODS = ("POST", "PUT", "PATCH", "DELETE")

# 允许公开的写端点：只有登录。多一条就是有人把写入口放进了 permitAll 组。
PUBLIC_WRITES: dict[str, str] = {
    "/api/console/auth/login": "登录端点本身必须匿名可达，否则没人能登录",
}

# 解析退化的下限（ADR 0165）：任一侧为 0 都不许报 OK。
MIN_WRITES = 45
MIN_EXPLICIT = 45
MIN_WRITE_MATCHERS = 30
MIN_AUTH = 25
MIN_ADMIN = 15
MIN_MATCHERS = 50


def segments(path: str) -> int:
    return len([one for one in path.split("/") if one])


def hits_of(matchers: list[dict], method: str, path: str) -> list[dict]:
    return [
        one
        for one in matchers
        if str(one["path"]) != CATCH_ALL
        and (one["method"] is None or one["method"] == method)
        and path_matches(str(one["path"]), path)
    ]


def main() -> int:
    problems: list[str] = []
    endpoints = read_endpoints()
    matchers, dynamic = read_matchers()
    writes = [one for one in endpoints if one["http"] in WRITE_METHODS]

    def where(one: dict) -> str:
        return f'{one["http"]} {one["path"]}'

    # R1 显式门禁
    explicit_counts: dict[str, int] = {}
    gates: dict[str, str] = {}
    for one in writes:
        method, path = str(one["http"]), str(one["path"])
        gate, _ = gate_of(matchers, method, path)
        gates[path + " " + method] = gate
        hits = hits_of(matchers, method, path)
        explicit_counts[path + " " + method] = len(hits)
        if not hits:
            problems.append(
                f"R1 {where(one)} 只靠 {CATCH_ALL} 兜底，配置里没有它自己的门禁："
                "新增写入口会同样静默对所有登录用户开放（ADR 0204）")

    # R2 公开写端点
    publics = [one for one in writes if gate_of(matchers, str(one["http"]), str(one["path"]))[0] == PUBLIC]
    for one in publics:
        if str(one["path"]) not in PUBLIC_WRITES:
            problems.append(f"R2 {where(one)} 是公开写端点，但不在白名单里：写入口不得 permitAll")
    for path, reason in sorted(PUBLIC_WRITES.items()):
        if not reason.strip():
            problems.append(f"R2 白名单 {path} 没有写明理由")
        if not any(str(one["path"]) == path for one in publics):
            problems.append(f"R2 白名单 {path} 实际不是公开写端点，是死条目")
    if len(publics) != len(PUBLIC_WRITES):
        found = ", ".join(where(one) for one in publics) or "无"
        problems.append(
            f"R2 公开写端点应恰好 {len(PUBLIC_WRITES)} 条，实际 {len(publics)} 条（{found}）")

    # R3 兜底结构
    catch = [one for one in matchers if str(one["path"]) == CATCH_ALL]
    get_catch = [one for one in catch if one["method"] == "GET"]
    head_catch = [one for one in catch if one["method"] == "HEAD"]
    any_catch = [one for one in catch if one["method"] is None]
    for name, found, want in (
        ("GET " + CATCH_ALL, get_catch, AUTH),
        ("HEAD " + CATCH_ALL, head_catch, AUTH),
    ):
        if not found:
            problems.append(f"R3 缺 {name} 的规则：控制台读接口会 403（ADR 0204 把读全放给登录用户）")
        elif found[0]["gate"] != want:
            problems.append(f"R3 {name} 是 {found[0]['raw']}，读接口应当 authenticated()")
    if not any_catch:
        problems.append(f"R3 缺不带方法的 {CATCH_ALL} 兜底：未声明的写方法会落到 anyRequest().permitAll()")
    else:
        tail = any_catch[-1]
        if tail["gate"] != OTHER or "denyAll" not in str(tail["raw"]):
            problems.append(
                f"R3 catch-all 是 {tail['raw']}，写入口漏声明就会静默开放；它必须是 denyAll()")

    # R4 写 matcher 必活：按路径的**同方法**映射判定。只遍历「方法本身就是写方法」的规则会漏掉
    # 「把 POST 写成 GET」的那条——它当场变成 GET 规则、从写侧视野里消失，端点却回落到兜底。
    write_matchers = [one for one in matchers if one["method"] in WRITE_METHODS]
    for one in matchers:
        method, path = one["method"], str(one["path"])
        if method is None or path == CATCH_ALL:
            continue
        if any(str(e["http"]) == method and path_matches(path, str(e["path"])) for e in endpoints):
            continue
        others = [e for e in endpoints if path_matches(path, str(e["path"]))]
        hint = ("，同路径的真实映射是 " + ", ".join(f'{e["http"]} {e["path"]}' for e in others)) if others else \
            "，也没有同路径的任何映射"
        problems.append(
            f"R4 {method} {path}（{one['raw']}）命中不到同方法的映射{hint}："
            "那条规则是死的，端点实际回落到兜底（方法写成 GET / 路径拼错都是这样）")

    # R5 精确度优先
    for one in writes:
        method, path = str(one["http"]), str(one["path"])
        hits = hits_of(matchers, method, path)
        if not hits:
            continue
        deepest = max(segments(str(h["path"])) for h in hits)
        winners = [h for h in hits if segments(str(h["path"])) == deepest]
        winner_gates = {str(h["gate"]) for h in winners}
        final_gate, final_raw = gate_of(matchers, method, path)
        if len(winner_gates) > 1:
            problems.append(
                f"R5 {where(one)} 被多条同样精确的规则覆盖且门禁不同（{sorted(winner_gates)}）："
                "语义由声明顺序决定，配置本身有歧义")
            continue
        expected = winner_gates.pop()
        if final_gate != expected:
            problems.append(
                f"R5 {where(one)} 最终门禁是 {final_gate}（{final_raw}），"
                f"但最精确的规则要求 {expected}：宽规则被写在了精确规则之前，语义被反转")

    # R6 自证计数
    dist: dict[str, int] = {}
    for gate in gates.values():
        dist[gate] = dist.get(gate, 0) + 1
    counts = {
        "写端点": (len(writes), MIN_WRITES),
        "显式命中的写端点": (sum(1 for n in explicit_counts.values() if n), MIN_EXPLICIT),
        "写 matcher": (len(write_matchers), MIN_WRITE_MATCHERS),
        "AUTH 档写端点": (dist.get(AUTH, 0), MIN_AUTH),
        "ADMIN 档写端点": (dist.get(ADMIN, 0), MIN_ADMIN),
        "matcher 总数": (len(matchers), MIN_MATCHERS),
    }
    for label, (value, floor) in counts.items():
        if value < floor:
            problems.append(f"R6 {label}只解析到 {value}（下限 {floor}）：解析器退化了，不许报 OK")

    if problems:
        for one in problems:
            print(f"[FAIL] {one}")
        print(f"[FAIL] 控制台写入口门禁：{len(problems)} 处不一致（ADR 0204）")
        return 1

    print(
        f"[OK] 控制台写入口门禁：{len(writes)} 个写端点全部有自己的显式规则"
        f"（AUTH {dist.get(AUTH, 0)}、ADMIN {dist.get(ADMIN, 0)}、公开 {dist.get(PUBLIC, 0)}），"
        f"{len(write_matchers)} 条写 matcher 都命中真实端点；兜底是 GET / HEAD authenticated() + denyAll()，"
        f"未声明的写方法一律拒绝（{dynamic} 个动态路径 matcher 交给 check_actuator_path.py；ADR 0204）")
    return 0


if __name__ == "__main__":
    sys.exit(main())
