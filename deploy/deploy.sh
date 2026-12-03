#!/usr/bin/env bash
# 构建并发布到云主机。在本地仓库根目录执行。
# 用法：./deploy/deploy.sh <user>@<公网IP> [--skip-build]
set -euo pipefail

TARGET="${1:-}"
SKIP_BUILD="${2:-}"
REMOTE_DIR="${REMOTE_DIR:-/opt/firesafety}"
JAR_GLOB="java-backend/target/fire-safety-equipment-*.jar"

log() { printf '[deploy] %s\n' "$*"; }
die() { printf '[deploy] ERROR: %s\n' "$*" >&2; exit 1; }

[ -n "$TARGET" ] || die "用法：./deploy/deploy.sh <user>@<公网IP> [--skip-build]"
[ -f deploy/compose.yml ] || die "请在仓库根目录执行"

if [ "$SKIP_BUILD" != "--skip-build" ]; then
    log "构建前端"
    (cd frontend && npm run build)

    log "打包 Java 后端"
    mvn -f java-backend/pom.xml -DskipTests -q package

    mkdir -p deploy/artifacts
    rm -f deploy/artifacts/*.jar
    # shellcheck disable=SC2086
    cp $JAR_GLOB deploy/artifacts/app.jar
    log "jar 已就绪：$(du -h deploy/artifacts/app.jar | cut -f1)"
else
    [ -d frontend/apps/agent/dist ] || die "--skip-build 需要已存在的 frontend/apps/agent/dist"
    [ -d frontend/apps/admin/dist ] || die "--skip-build 需要已存在的 frontend/apps/admin/dist"
    [ -d frontend/apps/display/dist ] || die "--skip-build 需要已存在的 frontend/apps/display/dist"
    [ -f deploy/artifacts/app.jar ] || die "--skip-build 需要已存在的 deploy/artifacts/app.jar"
    log "跳过构建，沿用现有产物"
fi

log "打包部署内容"
STAGE="$(mktemp -d)"
mkdir -p "$STAGE/deploy" "$STAGE/frontend"
cp deploy/compose.yml "$STAGE/deploy/"
cp -r deploy/docker deploy/nginx deploy/init deploy/artifacts "$STAGE/deploy/"
mkdir -p "$STAGE/frontend/apps/agent" "$STAGE/frontend/apps/admin" "$STAGE/frontend/apps/display"
cp -r frontend/apps/agent/dist "$STAGE/frontend/apps/agent/dist"
cp -r frontend/apps/admin/dist "$STAGE/frontend/apps/admin/dist"
cp -r frontend/apps/display/dist "$STAGE/frontend/apps/display/dist"
cp -r src sandbox "$STAGE/"
cp langgraph.json requirements.txt .dockerignore "$STAGE/"

TARBALL=/tmp/firesafety-deploy.tar.gz
tar czf "$TARBALL" -C "$STAGE" .
rm -rf "$STAGE"

log "上传到 $TARGET（$(du -h "$TARBALL" | cut -f1)）"
scp -q "$TARBALL" "$TARGET:/tmp/firesafety-deploy.tar.gz"

log "远端解包并启动"
ssh "$TARGET" bash -s <<REMOTE
set -euo pipefail
mkdir -p "$REMOTE_DIR"
tar xzf /tmp/firesafety-deploy.tar.gz -C "$REMOTE_DIR"
cd "$REMOTE_DIR/deploy"

if [ ! -f .env ]; then
    echo "[deploy] 缺少 $REMOTE_DIR/deploy/.env"
    echo "[deploy] 请先执行：scp deploy/.env.example $TARGET:$REMOTE_DIR/deploy/.env  然后填入密钥"
    exit 1
fi

docker compose config -q
docker compose up -d --build --wait --wait-timeout 180
docker compose ps
REMOTE

log "完成。验证："
log "  curl -sI http://${TARGET#*@}/ | head -1"
log "  curl -sI http://${TARGET#*@}/admin/ | head -1"
log "  curl -sI http://${TARGET#*@}/display/ | head -1"
log "  ssh $TARGET 'cd $REMOTE_DIR/deploy && docker compose logs --tail=50 api'"
