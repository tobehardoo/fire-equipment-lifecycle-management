#!/usr/bin/env bash
# 混合拓扑云主机（阿里云 99 元 2C2G）环境初始化。幂等，可重复执行。
# 只负责环境（Docker、swap、时区、Postgres 证书、目录），不启动任何业务服务。
# 用法：scp deploy/hybrid/install.sh root@<IP>:/tmp/ && ssh root@<IP> 'bash /tmp/install.sh'
set -euo pipefail

REMOTE_DIR="${REMOTE_DIR:-/opt/firesafety}"
SWAP_SIZE_GB="${SWAP_SIZE_GB:-2}"

log() { printf '[install] %s\n' "$*"; }
die() { printf '[install] ERROR: %s\n' "$*" >&2; exit 1; }

[ "$(id -u)" -eq 0 ] || die "请以 root 运行：sudo bash install.sh"

log "系统：$(. /etc/os-release && echo "${PRETTY_NAME}")"
log "内存：$(free -m | awk '/Mem:/{printf "%s MiB", $2}')"
log "磁盘：$(df -h / | awk 'NR==2{print $2" 总 / "$4" 可用"}')"

# ---------- 时区 ----------
if [ "$(timedatectl show -p Timezone --value 2>/dev/null)" != "Asia/Shanghai" ]; then
    timedatectl set-timezone Asia/Shanghai
    log "时区已设为 Asia/Shanghai"
fi

# ---------- swap ----------
# 2G 内存不足以承载 Postgres + OpenSandbox + 沙箱容器峰值，swap 是硬要求。
if ! swapon --show | grep -q '/swapfile'; then
    log "创建 ${SWAP_SIZE_GB}G swap"
    fallocate -l "${SWAP_SIZE_GB}G" /swapfile
    chmod 600 /swapfile
    mkswap /swapfile >/dev/null
    swapon /swapfile
    grep -q '^/swapfile' /etc/fstab || echo '/swapfile none swap sw 0 0' >> /etc/fstab
    printf 'vm.swappiness=10\nvm.vfs_cache_pressure=50\n' > /etc/sysctl.d/99-firesafety.conf
    sysctl -p /etc/sysctl.d/99-firesafety.conf >/dev/null
else
    log "swap 已存在，跳过"
fi

# ---------- Docker ----------
if ! command -v docker >/dev/null 2>&1; then
    log "安装 Docker（阿里云内网源）"
    apt-get update -qq
    apt-get install -y -qq ca-certificates curl gnupg >/dev/null

    install -m 0755 -d /etc/apt/keyrings
    if [ ! -f /etc/apt/keyrings/docker.gpg ]; then
        curl -fsSL https://mirrors.aliyun.com/docker-ce/linux/ubuntu/gpg \
            | gpg --dearmor -o /etc/apt/keyrings/docker.gpg
        chmod a+r /etc/apt/keyrings/docker.gpg
    fi

    CODENAME="$(. /etc/os-release && echo "${VERSION_CODENAME}")"
    ARCH="$(dpkg --print-architecture)"
    printf 'deb [arch=%s signed-by=/etc/apt/keyrings/docker.gpg] https://mirrors.aliyun.com/docker-ce/linux/ubuntu %s stable\n' \
        "$ARCH" "$CODENAME" > /etc/apt/sources.list.d/docker.list

    apt-get update -qq
    apt-get install -y -qq docker-ce docker-ce-cli containerd.io \
        docker-buildx-plugin docker-compose-plugin >/dev/null

    systemctl enable --now docker
    log "Docker 已安装：$(docker --version)"
else
    log "Docker 已存在：$(docker --version)"
fi

# ---------- Docker 守护进程配置 ----------
if [ ! -f /etc/docker/daemon.json ]; then
    mkdir -p /etc/docker
    cat > /etc/docker/daemon.json <<'JSON'
{
  "registry-mirrors": ["https://docker.m.daocloud.io"],
  "log-driver": "json-file",
  "log-opts": { "max-size": "10m", "max-file": "3" }
}
JSON
    systemctl restart docker
    log "已写入 /etc/docker/daemon.json 并重启 Docker"
else
    log "/etc/docker/daemon.json 已存在，保持原样。请确认包含 log-opts 上限。"
fi

# ---------- Postgres 自签证书 ----------
# 本地连接统一 sslmode=require（加密不验签），自签证书即可满足。
# Compose 从部署目录的上一级挂载 certs，在容器内设置 postgres 所需的文件权限。
CERT_DIR="$REMOTE_DIR/certs"
install -d -m 0700 "$CERT_DIR"
if [ ! -f "$CERT_DIR/server.crt" ]; then
    log "生成 Postgres 自签证书（10 年有效期）"
    openssl req -new -x509 -days 3650 -nodes -subj "/CN=firesafety-db" \
        -keyout "$CERT_DIR/server.key" -out "$CERT_DIR/server.crt" >/dev/null 2>&1
    chmod 600 "$CERT_DIR/server.key"
    chmod 644 "$CERT_DIR/server.crt"
fi

# ---------- 目录 ----------
mkdir -p "$REMOTE_DIR"
log "部署目录：$REMOTE_DIR"

# ---------- 防火墙提示 ----------
if command -v ufw >/dev/null 2>&1 && ufw status 2>/dev/null | grep -q 'Status: active'; then
    log "检测到 ufw 已启用，请确认已放行 22 与 5432（限制来源 IP）："
    log "  ufw allow 22/tcp && ufw allow from <家庭出口IP> to any port 5432 proto tcp"
fi

cat <<'EOF'

[install] 环境就绪。后续步骤：
  1. 上传 deploy/hybrid/（compose.yml、init/、.env）到 /opt/firesafety/deploy-hybrid/
  2. cd /opt/firesafety/deploy-hybrid && cp .env.example .env && 填写强密码
  3. docker compose up -d
  4. OpenSandbox 服务端安装见 deploy/hybrid/DEPLOY.md 第 4 节

安全组提醒（阿里云轻量控制台 → 防火墙）：
  只放行 22（建议限制来源 IP）、5432（必须限制来源为家庭/校园出口 IP）、18083（同上）。
  这两个端口经公网暴露：5432 是数据库面，18083 是代码执行面。

EOF
