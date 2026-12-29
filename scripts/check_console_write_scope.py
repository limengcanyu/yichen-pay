#!/usr/bin/env python3
"""校验控制台每个写入口都按登录商户收口，且归属判定只有一处（ADR 0205）。

背景：控制台三道防线各有守卫——谁能进（ADR 0204）、读到哪些商户（ADR 0196）、动手后有没有留痕
（ADR 0195）——中间缺一格：**写入口进来之后，改的是不是自己商户的数据**。ADR 0196 的 docstring
明写「只覆盖 GET」，ADR 0204 补的是门禁，于是写侧越权到今天没有任何静态检查。

失败方向：新增一个 AUTH 档写端点，作者忘了传 scope，商户就能改他商户的订阅、账单、结算、套餐，
而构建全绿——控制台集成测试几乎都用管理员账号（`tenantScope` 返回 null，切不切片结果一样）。

另一处：`ConsoleMerchantController` 曾有一份私有 `requireKeyOwner`，是 `tenantScope` 的重复实现
（管理员放行 + 商户比对），而且让「账号未绑定商户」在两处得到 404 与 403 两种答案。
ADR 0193 已经因为同类原因把两份 `requireMerchant` 收敛进 `ConsoleSupport`，这是同一个病没治完的那一半。

判定分六段（解析器复用 `check_console_tenant_scope.py`，与 ADR 0196 / 0204 共用同一套 Java 解析）：

  R1 归属覆盖：每个 AUTH 档写端点（白名单只有 `auth/logout`）的方法体必须出现
     `ConsoleSupport.tenantScope(` 或 `ConsoleSupport.requireOwnedApiKey(`；出现第三种写法
     （裸 `user.merchantId()` 自己比）也红——归属判定不得手写。
  R2 反向成对：ADMIN 档写端点不得出现 `requireOwnedApiKey(`（按登录商户判的判定放进管理员入口
     会把管理员锁在自己商户）；每个 `requireOwnedApiKey(` 调用点必须落在 AUTH 档写端点里。
  R3 切片被消费：`String scope = ConsoleSupport.tenantScope(user);` 的同名局部变量必须在方法体里
     再被引用——切片了却把 scope 扔掉、写操作照样落到全平台，是最难看出来的一种（ADR 0196 R5 的写侧版）。
  R4 单点实现：`tenantScope(` / `requireOwnedApiKey(` 的定义只允许在 `ConsoleSupport`；
     `ConsoleSupport` 之外不得出现 `private static ... requireKeyOwner(` 这类第三份，
     也不得出现 `user.merchantId().equals(` 手写比对。
  R5 越权出口：`requireOwnedApiKey` 必须抛 `NoSuchElementException`（→ 404，与不存在不可区分，
     不泄露他商户资源存在性），不得抛 `IllegalArgumentException` / `ResponseStatusException`；
     `ApiExceptionHandler` 必须把 `NoSuchElementException` 映射到 404。
  R6 自证计数（ADR 0165）：写端点 ≥ 45、AUTH 档 ≥ 25、需归属 ≥ 25、归属形态命中 ≥ 25、
     `requireOwnedApiKey` 调用 = 2、切片被消费 ≥ 20、matcher 总数 ≥ 50；任一侧退化都不许报 OK。

只读脚本，不修改任何文件。CI 在 console job 里运行。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

from check_console_tenant_scope import (  # noqa: E402
    ADMIN,
    AUTH,
    CONSOLE_DIR,
    PUBLIC,
    gate_of,
    read_endpoints,
    read_matchers,
    strip_comments,
)

WRITE_METHODS = ("POST", "PUT", "PATCH", "DELETE")
SUPPORT = CONSOLE_DIR / "ConsoleSupport.java"

# 允许不做归属校验的写入口：登出只动自己的会话，没有资源归属可言。
SCOPE_FREE: dict[str, str] = {
    "/api/console/auth/logout": "只失效本次会话，没有他商户资源可动",
}

SCOPE_CALLS = ("ConsoleSupport.tenantScope(", "ConsoleSupport.requireOwnedApiKey(")
OWNED_CALL = "ConsoleSupport.requireOwnedApiKey("
ASSIGN = re.compile(r"\b(?:String|var)\s+(\w+)\s*=\s*ConsoleSupport\.tenantScope\(\s*user\s*\)")

MIN_WRITES = 45
MIN_AUTH = 25
MIN_SCOPED = 25
MIN_ASSIGN_CONSUMED = 20
OWNED_CALLS = 2
MIN_MATCHERS = 50


def main() -> int:
    problems: list[str] = []
    endpoints = read_endpoints()
    matchers, dynamic = read_matchers()
    writes = [one for one in endpoints if one["http"] in WRITE_METHODS]

    scoped = [one for one in writes if one["path"] not in SCOPE_FREE]
    auth_scoped = [
        one for one in scoped if gate_of(matchers, str(one["http"]), str(one["path"]))[0] == AUTH
    ]
    admin_scoped = [
        one for one in scoped if gate_of(matchers, str(one["http"]), str(one["path"]))[0] == ADMIN
    ]

    # R1 归属覆盖
    covered = 0
    for one in auth_scoped:
        body = str(one["body"])
        where = f'{one["http"]} {one["path"]}'
        if any(call in body for call in SCOPE_CALLS):
            covered += 1
            if "user.merchantId()" in body:
                problems.append(
                    f"R1 {where} 一边走 ConsoleSupport、一边自己比 user.merchantId()："
                    "归属判定只允许一个来源（ADR 0205）")
            continue
        if "user.merchantId()" in body:
            problems.append(
                f"R1 {where} 手写 user.merchantId() 比对：归属判定必须经 ConsoleSupport.tenantScope / "
                "requireOwnedApiKey，否则同一语义会出现第二份实现（ADR 0205）")
        else:
            problems.append(
                f"R1 {where} 是登录即可写的入口，却没有按登录商户收口：商户能改他商户的数据，"
                "而管理员账号的测试看不出差别（ADR 0205）")

    for path, reason in sorted(SCOPE_FREE.items()):
        if not reason.strip():
            problems.append(f"R1 白名单 {path} 没有写明理由")
        hits = [one for one in writes if str(one["path"]) == path]
        if not hits:
            problems.append(f"R1 白名单 {path} 实际不是写端点，是死条目")
        elif gate_of(matchers, str(hits[0]["http"]), path)[0] != AUTH:
            problems.append(
                f"R1 白名单 {path} 不是 AUTH 档写端点：只有「只动自己会话」的写入口才配免归属，"
                "管理员入口免不做校验会让它彻底失去归属约束")

    # R2 反向成对
    for one in admin_scoped:
        if OWNED_CALL in str(one["body"]):
            problems.append(
                f'R2 ADMIN 档写端点 {one["http"]} {one["path"]} 用了按登录商户判的 requireOwnedApiKey：'
                "管理员会被锁在自己商户上，应当用 tenantScope（管理员返回 null 即全平台）")
    for one in writes:
        body = str(one["body"])
        if OWNED_CALL not in body:
            continue
        gate, _ = gate_of(matchers, str(one["http"]), str(one["path"]))
        if gate != AUTH:
            problems.append(
                f'R2 {one["http"]} {one["path"]} 调用了 requireOwnedApiKey，但门禁是 {gate}：'
                "按登录商户判的判定只能出现在 AUTH 档写入口里")

    # R3 切片被消费
    consumed = 0
    for one in scoped:
        body = str(one["body"])
        for name in ASSIGN.findall(body):
            refs = len(re.findall(rf"\b{re.escape(name)}\b", body))
            if refs < 2:
                problems.append(
                    f'R3 {one["http"]} {one["path"]} 把 tenantScope 赋给 {name} 之后再没用过：'
                    "切片被扔掉，写操作照样落到全平台（ADR 0196 R5 的写侧版）")
            else:
                consumed += 1

    # R4 单点实现
    for path in sorted(CONSOLE_DIR.glob("*.java")):
        text = strip_comments(path.read_text(encoding="utf-8"))
        if path.name == SUPPORT.name:
            continue
        for pattern, label in (
            (r"static\s+\w+\s+tenantScope\s*\(", "tenantScope"),
            (r"static\s+\w+\s+requireOwnedApiKey\s*\(", "requireOwnedApiKey"),
            (r"static\s+\w+\s+requireKeyOwner\s*\(", "requireKeyOwner"),
            (r"user\s*\.\s*merchantId\s*\(\s*\)\s*\.equals\s*\(", "user.merchantId().equals("),
        ):
            if re.search(pattern, text):
                problems.append(
                    f"R4 {path.name} 里又出现一份 {label}：归属判定只允许在 ConsoleSupport 定义一处"
                    "（ADR 0193 只收敛了 requireMerchant，ADR 0205 收敛归属）")

    # R5 越权出口
    support = strip_comments(SUPPORT.read_text(encoding="utf-8"))
    body_start = support.find("static void requireOwnedApiKey(")
    if body_start < 0:
        problems.append("R5 ConsoleSupport 里找不到 requireOwnedApiKey，脚本的锚点失效")
    else:
        tail = support[body_start:]
        close = tail.find("\n    }")
        body = tail[: close if close > 0 else len(tail)]
        if "throw new NoSuchElementException" not in body:
            problems.append(
                "R5 requireOwnedApiKey 抛的不是 NoSuchElementException：越权必须与不存在同样 404（ADR 0193）")
        for forbidden in ("IllegalArgumentException", "ResponseStatusException"):
            if forbidden in body:
                problems.append(
                    f"R5 requireOwnedApiKey 里出现 {forbidden}：越权出口只能是 404，"
                    "403 / 400 都会泄露「这个资源存在」")
        if "tenantScope(" not in body:
            problems.append("R5 requireOwnedApiKey 没有经 tenantScope 取范围：归属判定又分成两份了")

    handlers = sorted(CONSOLE_DIR.parent.rglob("ApiExceptionHandler.java"))
    handler_text = strip_comments(handlers[0].read_text(encoding="utf-8")) if handlers else ""
    if "NoSuchElementException.class" not in handler_text or "NOT_FOUND" not in handler_text:
        problems.append("R5 ApiExceptionHandler 没有把 NoSuchElementException 映射到 404")

    # R6 自证计数
    owned_calls = sum(str(one["body"]).count(OWNED_CALL) for one in writes)
    counts = {
        "写端点": (len(writes), MIN_WRITES),
        "AUTH 档写端点": (len(auth_scoped), MIN_AUTH),
        "需归属的写端点": (len(scoped), MIN_SCOPED),
        "有归属形态的写端点": (covered, MIN_SCOPED),
        "requireOwnedApiKey 调用": (owned_calls, OWNED_CALLS),
        "切片被消费": (consumed, MIN_ASSIGN_CONSUMED),
        "matcher 总数": (len(matchers), MIN_MATCHERS),
    }
    for label, (value, floor) in counts.items():
        if value < floor:
            problems.append(f"R6 {label}只解析到 {value}（下限 {floor}）：解析器退化了，不许报 OK")
    if owned_calls != OWNED_CALLS:
        problems.append(
            f"R6 requireOwnedApiKey 调用应为 {OWNED_CALLS} 处，实际 {owned_calls} 处："
            "新增或删除调用点时要同步改这条计数，否则守卫会静默失焦")

    if problems:
        for one in problems:
            print(f"[FAIL] {one}")
        print(f"[FAIL] 控制台写入口商户收口：{len(problems)} 处不一致（ADR 0205）")
        return 1

    print(
        f"[OK] 控制台写入口商户收口：{len(writes)} 个写端点里 AUTH 档 {len(auth_scoped)} 个全部按登录商户收口"
        f"（白名单 {len(SCOPE_FREE)} 个均已写明理由），{consumed} 处切片真的被消费，"
        f"requireOwnedApiKey 的 {owned_calls} 个调用点都在 AUTH 档、定义只在 ConsoleSupport；"
        f"越权出口是 404（{dynamic} 个动态路径 matcher 交给 check_actuator_path.py；ADR 0205）")
    return 0


if __name__ == "__main__":
    sys.exit(main())
