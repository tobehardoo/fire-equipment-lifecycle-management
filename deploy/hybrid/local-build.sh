#!/usr/bin/env bash
# 本地应用栈构建：打包 jar 并构建两个镜像。在本地仓库根目录执行。
# 用法：./deploy/hybrid/local-build.sh [--skip-jar]
#   --skip-jar 复用已有 deploy/artifacts/app.jar，只重建镜像层。
set -euo pipefail

SKIP_JAR="${1:-}"
JAR_GLOB="java-backend/target/fire-safety-equipment-*.jar"

log() { printf '[local-build] %s\n' "$*"; }
die() { printf '[local-build] ERROR: %s\n' "$*" >&2; exit 1; }

[ -f deploy/hybrid/local.yml ] || die "请在仓库根目录执行"
[ -f deploy/hybrid/.env ] || die "请先配置 deploy/hybrid/.env"

if [ "$SKIP_JAR" != "--skip-jar" ]; then
    log "打包 Java 后端（-DskipTests）"
    mvn -f java-backend/pom.xml -DskipTests -q package

    mkdir -p deploy/artifacts
    rm -f deploy/artifacts/*.jar
    # shellcheck disable=SC2086
    cp $JAR_GLOB deploy/artifacts/app.jar
    log "jar 已就绪：$(du -h deploy/artifacts/app.jar | cut -f1)"
else
    [ -f deploy/artifacts/app.jar ] || die "--skip-jar 需要已存在的 deploy/artifacts/app.jar"
fi

log "构建镜像（firesafety-java / firesafety-api，Python 依赖层有缓存）"
docker compose --env-file deploy/hybrid/.env -f deploy/hybrid/local.yml build python-base java-backend
log "完成。启动：docker compose --env-file deploy/hybrid/.env -f deploy/hybrid/local.yml up -d"
