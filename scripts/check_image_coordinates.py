#!/usr/bin/env python3
"""镜像坐标必须单一来源：PostgreSQL digest、Prometheus tag 与部署镜像固定 digest（ADR 0232）。

仓库里的镜像坐标是手抄的第二事实，改一边不会让构建失败：

  * `docker-compose.yml` 的 `postgres` 与 `scripts/smoke.sh` 的 `PG_IMAGE` 各写了一份
    `postgres:16-alpine@sha256:...`，smoke 注释还写着「与 docker-compose.yml 同一个 pinned digest：
    升级 PostgreSQL 时两处一起改」——只改一处时 smoke 跑的数据库换版本，CI 仍全绿；
  * `prom/prometheus:v3.17.0` 出现在 `docker-compose.yml`、CI 的两次 `docker run`、
    `docs/operations.md` 的两条本地命令与 `alerts_test.yml` 文件头注释里；tag 漂移时 CI / 文档的
    promtool 与 compose 里真正跑的 Prometheus 不是同一版本，规则在 A 版本通过不代表 B 版本认可；
  * `Dockerfile` 的两个基镜像与 compose 的 PostgreSQL / Prometheus / Grafana 都承诺固定 digest
    （`docs/security-audit.md` L-3），但去掉 `@sha256:`、写成短 digest 或给新外部服务只写浮动 tag
    都不会让任何检查变红。

判定五段：

  R1 PostgreSQL digest 一致：`docker-compose.yml` 的 `services.postgres.image` 与
     `scripts/smoke.sh` 的 `PG_IMAGE="${PG_IMAGE:-...}"` 默认值逐字相等，且是 `postgres:...@sha256:<64位>`；
  R2 Prometheus tag 一致：compose 的 `prometheus.image` 去掉 digest 后的 `prom/prometheus:<tag>`，
     必须等于 CI（恰好 2 处）、`docs/operations.md`（恰好 2 处）、`alerts_test.yml` 文件头注释
     （恰好 1 处）里的全部 `prom/prometheus:<tag>`；
  R3 部署镜像固定 digest：`Dockerfile` 的每个 `FROM` 镜像（≥ 2 个）与 compose 中所有非 `build`
     服务（≥ 3 个，当前 postgres / prometheus / grafana）都必须满足
     `<repo>:<tag>@sha256:<64 位十六进制>`；
  R4 自证下限（ADR 0165）：PostgreSQL 锚点 ≥ 2、Prometheus 引用 ≥ 6、compose 固定镜像 ≥ 3、
     Dockerfile 基镜像 ≥ 2、固定 digest 镜像合计 ≥ 5、安全审计镜像 tag 复述 ≥ 3；文件缺失 /
     YAML 解析失败 / 结构不支持 / 低于下限退出码 2，镜像不一致、未固定 digest、锚点命中 0 次或
     次数不对退出码 1；
  R5 安全审计文档复述（ADR 0242）：`docs/security-audit.md` 的 L-3 写明 Dockerfile 两个基镜像与
     compose PostgreSQL 的 tag；这些 tag 必须逐字等于 Dockerfile / compose 当前 tag 且各恰好 1 次，
     文档里不得残留不在部署坐标里的同仓库旧 tag。

只读脚本，不修改任何文件。第 75 个脚本 `check_image_coordinates.py`，CI 在 console job 里运行
（紧随 `check_request_body_defaults.py` 之后）。
退出码：0 全部一致；1 存在不一致；2 解析退化。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

import yaml

ROOT = Path(__file__).resolve().parent.parent
COMPOSE = ROOT / "docker-compose.yml"
DOCKERFILE = ROOT / "Dockerfile"
SMOKE = ROOT / "scripts/smoke.sh"
CI = ROOT / ".github/workflows/ci.yml"
OPS_DOC = ROOT / "docs/operations.md"
ALERTS_TEST = ROOT / "deploy/observability/alerts_test.yml"
SECURITY_AUDIT = ROOT / "docs/security-audit.md"

PINNED_IMAGE = re.compile(
    r"^[a-z0-9][a-z0-9._/-]*:[A-Za-z0-9_][A-Za-z0-9._-]*@sha256:[0-9a-f]{64}$"
)
PROM_TOKEN = re.compile(r"prom/prometheus:([A-Za-z0-9_][A-Za-z0-9._-]*)")
PROM_COORD = re.compile(r"^prom/prometheus:[A-Za-z0-9_][A-Za-z0-9._-]*$")
SMOKE_PG = re.compile(r'PG_IMAGE="\$\{PG_IMAGE:-(postgres:[^"}\n]+)\}"')
AUDIT_IMAGE_TOKEN = re.compile(
    r"(?<![\w/.-])(?:maven|eclipse-temurin|postgres):[A-Za-z0-9_][A-Za-z0-9_.-]*"
)

# Prometheus 镜像坐标在非 compose 文件里的现行引用数：ci 2、operations 2、alerts_test 注释 1
PROM_TEXT_EXPECTED = [
    (CI, "ci.yml", 2),
    (OPS_DOC, "docs/operations.md", 2),
    (ALERTS_TEST, "deploy/observability/alerts_test.yml", 1),
]

MIN_POSTGRES_FACTS = 2
MIN_PROM_REFS = 6
MIN_COMPOSE_PINNED = 3
MIN_DOCKER_IMAGES = 2
MIN_DIGEST_IMAGES = 5
MIN_DOC_IMAGE_TAGS = 3


def read_text(path: Path) -> str:
    if not path.exists():
        raise ValueError(f"文件不存在：{path.relative_to(ROOT)}")
    return path.read_text(encoding="utf-8")


def load_yaml(path: Path) -> object:
    try:
        return yaml.safe_load(read_text(path))
    except yaml.YAMLError as exc:
        raise ValueError(f"{path.name} YAML 解析失败：{exc}") from exc


def strip_digest(image: str) -> str:
    return image.split("@", 1)[0].strip()


def parse_dockerfile_images(text: str) -> list[str]:
    images: list[str] = []
    for raw_line in text.splitlines():
        line = raw_line.strip()
        if not line or line.startswith("#"):
            continue
        if not line.upper().startswith("FROM "):
            continue
        tokens = line.split()[1:]
        while tokens and tokens[0].startswith("--"):
            tokens.pop(0)
        if not tokens:
            raise ValueError("Dockerfile 的 FROM 指令缺少镜像名")
        images.append(tokens[0])
    return images


def main() -> int:
    try:
        compose = load_yaml(COMPOSE)
        dockerfile_text = read_text(DOCKERFILE)
        texts = {
            path: read_text(path)
            for path in [SMOKE, CI, OPS_DOC, ALERTS_TEST, SECURITY_AUDIT]
        }
        dockerfile_images = parse_dockerfile_images(dockerfile_text)
    except Exception as exc:  # noqa: BLE001 - 解析退化统一退出码 2
        print(f"[FAIL] 镜像坐标解析退化：{exc}")
        return 2

    problems: list[str] = []
    postgres_facts = 0
    prom_refs = 0
    compose_pinned = 0
    digest_images = 0
    doc_image_tags = 0

    try:
        if not isinstance(compose, dict) or not isinstance(compose.get("services"), dict):
            raise ValueError("docker-compose.yml 里没有 services")
        services = compose["services"]
        external_images: dict[str, str] = {}
        for name, svc in services.items():
            if not isinstance(svc, dict):
                raise ValueError(f"docker-compose.yml 服务 {name} 不是对象")
            if "build" in svc:
                continue
            image = svc.get("image")
            if not isinstance(image, str) or not image.strip():
                problems.append(f"docker-compose.yml 服务 {name} 缺少 image")
                continue
            external_images[name] = image.strip()
            if not PINNED_IMAGE.fullmatch(image.strip()):
                problems.append(
                    f"docker-compose.yml 服务 {name} 的镜像未固定合法 digest：{image.strip()!r}"
                )

        for required in ("postgres", "prometheus", "grafana"):
            if required not in external_images:
                problems.append(f"docker-compose.yml 缺少 {required} 服务的外部镜像锚点")
        compose_pinned = sum(
            1 for image in external_images.values() if PINNED_IMAGE.fullmatch(image)
        )

        # R1：PostgreSQL digest 与 smoke.sh 默认值逐字一致
        postgres_image = external_images.get("postgres")
        if postgres_image is not None:
            postgres_facts += 1
            if not postgres_image.startswith("postgres:"):
                problems.append(
                    f"docker-compose.yml postgres 镜像不是 postgres: 仓库：{postgres_image!r}"
                )
        smoke_pg = list(SMOKE_PG.finditer(texts[SMOKE]))
        if len(smoke_pg) != 1:
            problems.append(
                f"scripts/smoke.sh 的 PG_IMAGE 默认值应恰好命中 1 次，实际命中 {len(smoke_pg)} 次"
            )
        else:
            smoke_image = smoke_pg[0].group(1).strip()
            postgres_facts += 1
            if not smoke_image.startswith("postgres:"):
                problems.append(f"scripts/smoke.sh 的 PG_IMAGE 不是 postgres: 仓库：{smoke_image!r}")
            if postgres_image is not None and smoke_image != postgres_image:
                problems.append(
                    "scripts/smoke.sh 的 PG_IMAGE 默认值与 docker-compose.yml 的 postgres.image 不一致："
                    f"smoke={smoke_image!r}，compose={postgres_image!r}"
                )

        # R2：Prometheus tag 在 compose / CI / 运维文档 / 告警测试注释中一致
        prom_image = external_images.get("prometheus")
        expected_prom_coord: str | None = None
        if prom_image is not None:
            prom_coord = strip_digest(prom_image)
            if not PROM_COORD.fullmatch(prom_coord):
                problems.append(
                    f"docker-compose.yml prometheus 镜像坐标形状不支持：{prom_image!r}"
                )
            else:
                expected_prom_coord = prom_coord
                prom_refs += 1
        for path, label, expected_count in PROM_TEXT_EXPECTED:
            found = PROM_TOKEN.findall(texts[path])
            prom_refs += len(found)
            if len(found) != expected_count:
                problems.append(
                    f"{label} 的 prom/prometheus:<tag> 应恰好命中 {expected_count} 次，"
                    f"实际命中 {len(found)} 次：{found}"
                )
            if expected_prom_coord is not None:
                expected_tag = expected_prom_coord.split(":", 1)[1]
                for tag in found:
                    if tag != expected_tag:
                        problems.append(
                            f"{label} 的 prom/prometheus:{tag} 与 docker-compose.yml 的 "
                            f"{expected_prom_coord} 不一致"
                        )
        if expected_prom_coord is None and prom_image is not None:
            problems.append("无法从 docker-compose.yml 的 prometheus.image 提取镜像坐标")

        # R3：Dockerfile 的 FROM 与 compose 外部镜像全部固定 digest
        for image in dockerfile_images:
            digest_images += 1
            if not PINNED_IMAGE.fullmatch(image):
                problems.append(f"Dockerfile 的 FROM 镜像未固定合法 digest：{image!r}")
        digest_images += len(external_images)

        # R5：安全审计报告 L-3 复述的镜像 tag == Dockerfile / compose 当前 tag
        audit_tokens = [
            token
            for token in AUDIT_IMAGE_TOKEN.findall(texts[SECURITY_AUDIT])
            if not token.rsplit(":", 1)[1].isdigit()
        ]
        doc_image_tags = len(audit_tokens)
        expected_audit_tags: list[str] = [strip_digest(image) for image in dockerfile_images]
        if postgres_image is not None:
            expected_audit_tags.append(strip_digest(postgres_image))
        else:
            problems.append("无法从 docker-compose.yml 提取 postgres tag，无法校验安全审计文档")
        for tag in dict.fromkeys(expected_audit_tags):
            hits = audit_tokens.count(tag)
            if hits != 1:
                problems.append(
                    f"docs/security-audit.md 的镜像 tag `{tag}` 应恰好出现 1 次，实际 {hits} 次"
                )
        expected_set = set(expected_audit_tags)
        for token in audit_tokens:
            if token not in expected_set:
                problems.append(
                    f"docs/security-audit.md 残留不在部署坐标里的镜像 tag：`{token}`"
                )
    except ValueError as exc:
        print(f"[FAIL] 镜像坐标解析退化：{exc}")
        return 2

    if problems:
        print(f"[FAIL] 镜像坐标有 {len(problems)} 处不一致：")
        for problem in problems:
            print(f"  - {problem}")
        return 1

    degraded = (
        postgres_facts < MIN_POSTGRES_FACTS
        or prom_refs < MIN_PROM_REFS
        or compose_pinned < MIN_COMPOSE_PINNED
        or len(dockerfile_images) < MIN_DOCKER_IMAGES
        or digest_images < MIN_DIGEST_IMAGES
        or doc_image_tags < MIN_DOC_IMAGE_TAGS
    )
    if degraded:
        print(
            "[FAIL] 镜像坐标解析退化："
            f"PostgreSQL 锚点 {postgres_facts} 处（下限 {MIN_POSTGRES_FACTS}）、"
            f"Prometheus 引用 {prom_refs} 处（下限 {MIN_PROM_REFS}）、"
            f"compose 固定镜像 {compose_pinned} 个（下限 {MIN_COMPOSE_PINNED}）、"
            f"Dockerfile 基镜像 {len(dockerfile_images)} 个（下限 {MIN_DOCKER_IMAGES}）、"
            f"固定 digest 镜像合计 {digest_images} 个（下限 {MIN_DIGEST_IMAGES}）、"
            f"安全审计文档镜像 tag 复述 {doc_image_tags} 处（下限 {MIN_DOC_IMAGE_TAGS}）"
        )
        return 2

    print(
        "[OK] 镜像坐标单一来源："
        f"PostgreSQL {postgres_image}（smoke 同 digest）；"
        f"Prometheus {expected_prom_coord}（CI 2 + 运维文档 2 + 告警测试注释 1 + compose 1 = "
        f"{prom_refs} 处一致）；"
        f"Dockerfile {len(dockerfile_images)} 个基镜像 + compose {compose_pinned} 个外部镜像"
        f"（共 {digest_images} 个）均固定合法 sha256 digest；"
        f"安全审计报告复述 {doc_image_tags} 处镜像 tag 与部署坐标一致"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
