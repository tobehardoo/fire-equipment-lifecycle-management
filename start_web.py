"""启动消防器材应用的 Java、MCP、FastAPI 和 Vue 服务。"""

from __future__ import annotations

import argparse
from collections import deque
from dataclasses import dataclass
import os
import re
import secrets
import signal
import shutil
import socket
import subprocess
import sys
import threading
import time
from pathlib import Path
from typing import IO, Mapping, Sequence
from urllib.error import HTTPError, URLError
from urllib.request import urlopen


PROJECT_ROOT = Path(__file__).resolve().parent
SRC_DIR = PROJECT_ROOT / "src"
FRONTEND_DIR = PROJECT_ROOT / "frontend"
JAVA_BACKEND_DIR = PROJECT_ROOT / "java-backend"
LOG_DIR = PROJECT_ROOT / "logs"

# 与 agent/config.py 读同一份 .env。必须在构造子进程环境之前执行：
# Python 子服务会各自加载 .env，但 Java 子进程（mvn）只能继承本进程的
# os.environ，若这里不加载，SPRING_DATASOURCE_* 等云端连接变量会丢失。
from dotenv import load_dotenv  # noqa: E402

load_dotenv(PROJECT_ROOT / ".env")

def _detect_python() -> Path:
    """优先用显式环境变量，其次探测项目的 .venv。"""
    configured = os.environ.get("PYWEB_PYTHON")
    if configured:
        return Path(configured)
    candidates = [
        PROJECT_ROOT / ".venv" / "Scripts" / "python.exe",
        PROJECT_ROOT / ".venv" / "bin" / "python",
    ]
    for candidate in candidates:
        if candidate.exists():
            return candidate
    # 都没找到时返回首选路径，由调用方给出清楚的报错
    return candidates[0]


PYTHON_EXE = _detect_python()

BACKEND_HOST = os.environ.get("MYAGENT_BACKEND_HOST", "127.0.0.1")
BACKEND_PORT = int(os.environ.get("MYAGENT_BACKEND_PORT", "18000"))
FRONTEND_HOST = os.environ.get("MYAGENT_FRONTEND_HOST", "127.0.0.1")
# 三个前端：admin、agent 与大厅大屏。旧单应用端口 19000 不再使用。
ADMIN_PORT = int(os.environ.get("MYAGENT_ADMIN_PORT", "4001"))
AGENT_PORT = int(os.environ.get("MYAGENT_AGENT_PORT", "4100"))
DISPLAY_PORT = int(os.environ.get("MYAGENT_DISPLAY_PORT", "4200"))
JAVA_BACKEND_HOST = os.environ.get("MYAGENT_JAVA_BACKEND_HOST", "127.0.0.1")
JAVA_BACKEND_PORT = int(os.environ.get("MYAGENT_JAVA_BACKEND_PORT", "18080"))
JAVA_MAVEN_COMMAND = os.environ.get(
    "MYAGENT_JAVA_MAVEN_COMMAND",
    "mvn.cmd" if os.name == "nt" else "mvn",
)
MCP_HOST = os.environ.get("MYAGENT_MCP_HOST", "127.0.0.1")
MCP_PORT = int(os.environ.get("MYAGENT_MCP_PORT", "18081"))
MCP_PATH = os.environ.get("MYAGENT_MCP_PATH", "/mcp")
ASYNC_AGENT_HOST = os.environ.get(
    "MYAGENT_ASYNC_AGENT_HOST",
    os.environ.get("MYAGENT_ASYNC_CHART_HOST", "127.0.0.1"),
)
ASYNC_AGENT_PORT = int(
    os.environ.get(
        "MYAGENT_ASYNC_AGENT_PORT",
        os.environ.get("MYAGENT_ASYNC_CHART_PORT", "18082"),
    )
)

# Vite 输出包含 Unicode 箭头；Windows PowerShell 的默认 GBK 输出会导致
# 日志转发线程崩溃，因此由启动器统一使用 UTF-8 转发子进程日志。
if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
if hasattr(sys.stderr, "reconfigure"):
    sys.stderr.reconfigure(encoding="utf-8", errors="replace")


def build_python_env() -> dict[str, str]:
    """构建后端和前端进程共用的环境变量。"""
    environment = os.environ.copy()
    internal_token = environment.get("FIRESAFETY_MCP_TOKEN") or secrets.token_urlsafe(32)
    environment["FIRESAFETY_MCP_TOKEN"] = internal_token
    # 本地统一启动器默认展示示例场景；云端 Compose 保持显式关闭。
    environment.setdefault("PUBLIC_DISPLAY_SAMPLE_ENABLED", "true")
    # Python 和 LangGraph 会再次读取 .env，选择统一启动器已经分发的值。
    environment["FIRESAFETY_LAUNCH_MCP_TOKEN"] = internal_token
    environment["FIRESAFETY_AUTH_ORIGIN"] = f"http://{BACKEND_HOST}:{BACKEND_PORT}"
    environment.setdefault("FIRESAFETY_AUTH_READ_TIMEOUT_SECONDS", "30")
    node_dir = Path(os.environ.get("ProgramFiles", r"C:\Program Files")) / "nodejs"
    if node_dir.exists():
        environment["PATH"] = os.pathsep.join(
            (str(node_dir), environment.get("PATH", ""))
        )
    existing_pythonpath = environment.get("PYTHONPATH")
    pythonpath_entries = [str(SRC_DIR)]
    if existing_pythonpath:
        pythonpath_entries.append(existing_pythonpath)
    environment["PYTHONPATH"] = os.pathsep.join(pythonpath_entries)
    environment["PYTHONUTF8"] = "1"
    environment["PYTHONIOENCODING"] = "utf-8"
    # langgraph-cli 的 ConsoleRenderer 在 Windows 上启用颜色时依赖 colorama；
    # 服务日志不需要颜色，显式关闭以保持项目环境的最小依赖集。
    environment["LOG_COLOR"] = "false"
    async_agent_url = f"http://{ASYNC_AGENT_HOST}:{ASYNC_AGENT_PORT}"
    environment["MYAGENT_ASYNC_AGENT_PROTOCOL_URL"] = async_agent_url
    # 保留旧变量，避免已有本地启动脚本在迁移期间失效。
    environment["MYAGENT_ASYNC_CHART_URL"] = async_agent_url
    environment.setdefault(
        "JAVA_API_BASE_URL",
        f"http://{JAVA_BACKEND_HOST}:{JAVA_BACKEND_PORT}/api",
    )
    return environment


@dataclass
class ManagedService:
    """记录托管子进程及其独立日志文件路径。"""

    name: str
    process: subprocess.Popen[str]
    log_path: Path
    output_thread: threading.Thread | None = None


def service_log_path(name: str, log_dir: Path = LOG_DIR) -> Path:
    """将服务名映射为稳定的日志文件路径。"""
    slug = re.sub(r"[^a-z0-9]+", "-", name.lower()).strip("-") or "service"
    return log_dir / f"{slug}.log"


def tail_log_lines(log_path: Path, max_lines: int = 30) -> list[str]:
    """读取服务日志文件的最后 max_lines 行，用于失败定位。"""
    if not log_path.exists():
        return []
    with log_path.open("r", encoding="utf-8", errors="replace") as handle:
        return [line.rstrip("\r\n") for line in deque(handle, maxlen=max_lines)]


def print_failure_tail(name: str, log_path: Path, max_lines: int = 30) -> None:
    """在控制台输出失败服务的尾部日志及完整日志路径。"""
    print(f"[{name}] 完整日志: {log_path}", file=sys.stderr, flush=True)
    tail = tail_log_lines(log_path, max_lines=max_lines)
    if not tail:
        return
    print(f"[{name}] 最近 {len(tail)} 行日志:", file=sys.stderr, flush=True)
    for line in tail:
        print(f"  | {line}", file=sys.stderr, flush=True)


def stream_process_output(
    process: subprocess.Popen[str],
    name: str,
    log_file: IO[str] | None = None,
    verbose: bool = False,
) -> None:
    """读取子进程输出写入日志文件，仅在 verbose 模式下同步输出到控制台。"""
    try:
        if process.stdout is None:
            return
        for line in process.stdout:
            if log_file is not None:
                log_file.write(line)
                log_file.flush()
            if verbose:
                print(f"[{name}] {line.rstrip()}", flush=True)
    finally:
        if log_file is not None:
            log_file.close()


def start_process(
    name: str,
    command: Sequence[str],
    cwd: Path,
    environment: dict[str, str],
    *,
    log_dir: Path = LOG_DIR,
    verbose: bool = False,
) -> ManagedService:
    """启动一个服务，将完整日志写入独立文件并在线程中转发其输出。"""
    log_dir.mkdir(parents=True, exist_ok=True)
    log_path = service_log_path(name, log_dir=log_dir)
    log_file = log_path.open("w", encoding="utf-8", errors="replace")
    log_file.write(f"[{name}] Starting: {' '.join(command)}\n")
    log_file.flush()
    if verbose:
        print(f"[{name}] Starting: {' '.join(command)}", flush=True)
    try:
        process = subprocess.Popen(
            list(command),
            cwd=str(cwd),
            env=environment,
            stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT,
            text=True,
            encoding="utf-8",
            errors="replace",
            bufsize=1,
        )
    except Exception:
        log_file.close()
        raise
    output_thread = threading.Thread(
        target=stream_process_output,
        args=(process, name, log_file, verbose),
        daemon=True,
    )
    output_thread.start()
    return ManagedService(name=name, process=process, log_path=log_path, output_thread=output_thread)


def wait_for_http(url: str, process: subprocess.Popen[str], timeout: float = 60) -> bool:
    """等待服务响应，或在服务进程退出时结束等待。"""
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        if process.poll() is not None:
            return False
        try:
            with urlopen(url, timeout=2) as response:
                if 200 <= response.status < 500:
                    return True
        except HTTPError as exc:
            # Streamable HTTP 的 MCP 端点对普通 GET 可能返回 406，
            # 但这已经证明服务成功监听并能处理请求。
            if 200 <= exc.code < 500:
                return True
        except (URLError, OSError):
            time.sleep(0.5)
    return False


def is_tcp_listening(host: str, port: int, timeout: float = 0.5) -> bool:
    """检查目标 TCP 端口是否已处于监听状态。"""
    try:
        with socket.create_connection((host, port), timeout=timeout):
            return True
    except OSError:
        return False


def wait_for_tcp(host: str, port: int, process: subprocess.Popen[str], timeout: float = 20.0) -> bool:
    """等待本地转发端口就绪，或子进程提前退出时立即返回 False。"""
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        if process.poll() is not None:
            return False
        if is_tcp_listening(host, port):
            return True
        time.sleep(0.3)
    return False


def hybrid_ssh_tunnel_command(env: Mapping[str, str] | None = None) -> list[str] | None:
    """按环境变量构建混合云 SSH 端口转发命令（仅使用公钥认证，不接受密码）。"""
    source = os.environ if env is None else env
    enabled = source.get("HYBRID_SSH_ENABLED", "false").strip().lower() in {"1", "true", "yes", "on"}
    host = source.get("HYBRID_SSH_HOST", "").strip()
    if not enabled or not host:
        return None
    user = source.get("HYBRID_SSH_USER", "root").strip() or "root"
    port = source.get("HYBRID_SSH_PORT", "22").strip() or "22"
    db_local = source.get("HYBRID_SSH_DB_LOCAL_PORT", "15432").strip() or "15432"
    sb_local = source.get("HYBRID_SSH_SANDBOX_LOCAL_PORT", "18083").strip() or "18083"
    minio_local = source.get("HYBRID_SSH_MINIO_LOCAL_PORT", "").strip()
    forward_db = source.get("HYBRID_SSH_FORWARD_DB", "true").strip().lower() in {"1", "true", "yes", "on"}
    command = [
        "ssh",
        "-N",
        "-o",
        "BatchMode=yes",
        "-o",
        "ExitOnForwardFailure=yes",
        "-o",
        "TCPKeepAlive=yes",
        "-o",
        "ServerAliveInterval=15",
        "-o",
        "ServerAliveCountMax=3",
        "-p",
        port,
    ]
    key_path = source.get("HYBRID_SSH_KEY_PATH", "").strip()
    if key_path:
        command.extend(["-i", str(Path(key_path).expanduser())])
    known_hosts = source.get("HYBRID_SSH_KNOWN_HOSTS", "").strip()
    if known_hosts:
        command.extend(["-o", f"UserKnownHostsFile={Path(known_hosts).expanduser()}"])
    if forward_db:
        command.extend(["-L", f"127.0.0.1:{db_local}:127.0.0.1:5432"])
    if minio_local:
        command.extend(["-L", f"127.0.0.1:{minio_local}:127.0.0.1:9000"])
    command.extend([
        "-L",
        f"127.0.0.1:{sb_local}:127.0.0.1:18083",
        f"{user}@{host}",
    ])
    return command


def ensure_port_available(host: str, port: int, service_name: str) -> None:
    """确认服务目标端口可绑定。

    启动前检查可避免旧进程占用端口时，健康检查误命中旧服务而把新服务误判为启动成功。
    调用者需在创建任何子进程前执行此检查。
    """
    try:
        with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as probe:
            # Windows 上 SO_REUSEADDR 会允许探测 socket 复用已监听端口，
            # 进而造成端口冲突检查假阴性，因此这里必须保持默认值。
            probe.bind((host, port))
    except OSError as exc:
        if isinstance(exc, PermissionError) or exc.errno in {13, 10013}:
            raise RuntimeError(
                f"{service_name} 端口 {host}:{port} 被系统拒绝绑定。"
                "该端口可能处于 Windows 保留范围，请设置对应服务的端口变量后重试。"
            ) from exc
        raise RuntimeError(
            f"{service_name} 端口 {host}:{port} 已被占用。"
            "请先结束旧的 start_web.py、uvicorn 或 Vite 进程，"
            "或设置对应服务的端口变量使用其他端口。"
        ) from exc


def terminate_processes(processes: Sequence[subprocess.Popen[str]]) -> None:
    """
    停止本启动器拥有的服务进程树，并等待直接子进程退出。

    Windows 的 npm 和 Python 启动器会创建后代进程；只终止包装进程会让
    端口继续被占用。按记录的 PID 清理树，避免影响机器上的其他同名服务。
    """
    for process in reversed(processes):
        if process.poll() is None:
            if os.name == "nt":
                subprocess.run(
                    ["taskkill", "/PID", str(process.pid), "/T", "/F"],
                    stdout=subprocess.DEVNULL,
                    stderr=subprocess.DEVNULL,
                    check=False,
                    timeout=15,
                )
            else:
                process.terminate()
    for process in reversed(processes):
        if process.poll() is None:
            try:
                process.wait(timeout=5)
            except subprocess.TimeoutExpired:
                process.kill()


def backend_command() -> list[str]:
    """构建后端启动命令，并在 Windows 下保持 Selector 事件循环。"""
    policy_setup = (
        "asyncio.set_event_loop_policy(asyncio.WindowsSelectorEventLoopPolicy()); "
        if os.name == "nt" else ""
    )
    runner = (
        "import asyncio; "
        f"{policy_setup}"
        "import uvicorn; "
        f"uvicorn.run('api.chat:app', host='{BACKEND_HOST}', port={BACKEND_PORT}, loop='none')"
    )
    return [str(PYTHON_EXE), "-c", runner]


def java_backend_command() -> list[str]:
    """构建 Java Spring Boot 后端的 Maven 启动命令。"""
    return [
        JAVA_MAVEN_COMMAND,
        "-f",
        str(JAVA_BACKEND_DIR / "pom.xml"),
        "spring-boot:run",
        f"-Dspring-boot.run.arguments=--server.address={JAVA_BACKEND_HOST} --server.port={JAVA_BACKEND_PORT}",
    ]


def mcp_command() -> list[str]:
    """构建 Java ERP MCP 适配服务的启动命令。"""
    return [str(PYTHON_EXE), "-m", "mcp_server.server_main"]


def async_agent_protocol_command() -> list[str]:
    """构建承载已注册异步子 Agent 的 Agent Protocol 启动命令。"""
    return [
        str(PYTHON_EXE),
        "-m",
        "langgraph_cli",
        "dev",
        "--config",
        "langgraph.json",
        "--host",
        ASYNC_AGENT_HOST,
        "--port",
        str(ASYNC_AGENT_PORT),
        "--n-jobs-per-worker",
        "10",
        "--allow-blocking",
        "--no-browser",
        "--no-reload",
    ]


def parse_args(argv: Sequence[str] | None = None) -> argparse.Namespace:
    """解析启动器命令行参数。"""
    parser = argparse.ArgumentParser(description="消防器材全生命周期管理系统本地启动器")
    parser.add_argument(
        "-v",
        "--verbose",
        action="store_true",
        default=os.environ.get("START_WEB_VERBOSE", "").strip().lower() in {"1", "true", "yes", "on"},
        help="将子服务完整日志同时输出到控制台（默认仅写入 logs/ 目录）",
    )
    return parser.parse_args(argv)


def format_startup_summary(
    *,
    ssh_enabled: bool = False,
    sandbox_port: str | None = None,
    minio_port: str | None = None,
    log_dir: Path = LOG_DIR,
) -> str:
    """格式化固定展示在控制台最底部的核心功能端口号面板。"""
    lines = [
        "",
        "=" * 68,
        "  消防器材全生命周期管理系统 - 已就绪（核心功能端口汇总）",
        "=" * 68,
        "  [前端访问入口]",
        f"    - 后台管理 (Admin)     : http://{FRONTEND_HOST}:{ADMIN_PORT}/admin/   (端口 {ADMIN_PORT})",
        f"    - 智能助手 (Agent)     : http://{FRONTEND_HOST}:{AGENT_PORT}/         (端口 {AGENT_PORT})",
        f"    - 公共大屏 (Display)   : http://{FRONTEND_HOST}:{DISPLAY_PORT}/display/ (端口 {DISPLAY_PORT})",
        "  [后端与 AI 引擎]",
        f"    - FastAPI 对话与认证   : http://{BACKEND_HOST}:{BACKEND_PORT}         (端口 {BACKEND_PORT})",
        f"    - Java ERP 业务后端    : http://{JAVA_BACKEND_HOST}:{JAVA_BACKEND_PORT}         (端口 {JAVA_BACKEND_PORT})",
        f"    - Java ERP MCP 服务    : http://{MCP_HOST}:{MCP_PORT}{MCP_PATH}     (端口 {MCP_PORT})",
        f"    - Async Agent Protocol : http://{ASYNC_AGENT_HOST}:{ASYNC_AGENT_PORT}         (端口 {ASYNC_AGENT_PORT})",
    ]
    if ssh_enabled:
        tunnel_parts = [f"OpenSandbox {sandbox_port or '18083'}"]
        if minio_port:
            tunnel_parts.append(f"MinIO {minio_port}")
        lines.append("  [云端 SSH 隧道]")
        lines.append(f"    - 本地转发端口         : {', '.join(tunnel_parts)}")
    lines.extend([
        "  [运行日志与控制]",
        f"    - 服务日志目录         : {log_dir}  (全量落盘，排障请查看对应 .log)",
        "    - 实时日志模式         : 启动时追加 --verbose 可在控制台实时透传日志",
        "    - 停止全部服务         : 按 Ctrl+C",
        "=" * 68,
    ])
    return "\n".join(lines)


def _start_and_wait_http(
    step: str,
    name: str,
    command: Sequence[str],
    cwd: Path,
    environment: dict[str, str],
    ready_url: str,
    port: int,
    services: list[ManagedService],
    *,
    timeout: float = 60,
    verbose: bool = False,
) -> ManagedService:
    """以精简进度输出启动服务并等待 HTTP 就绪，失败时打印尾部日志并抛出异常。"""
    started_at = time.monotonic()
    print(f"[{step}] 启动 {name} (:{port}) ...", end=" ", flush=True)
    service = start_process(name, command, cwd, environment, verbose=verbose)
    services.append(service)
    if not wait_for_http(ready_url, service.process, timeout=timeout):
        print("失败", flush=True)
        print_failure_tail(name, service.log_path)
        raise RuntimeError(f"{name} failed to become ready.")
    elapsed = time.monotonic() - started_at
    print(f"就绪 ({elapsed:.1f}s)", flush=True)
    return service


def main(argv: Sequence[str] | None = None) -> int:
    """启动 Java、MCP、Python 后端和前端，直到收到中断信号。"""
    args = parse_args(argv)
    verbose = bool(args.verbose)

    if not PYTHON_EXE.exists():
        print(f"Python environment not found: {PYTHON_EXE}", file=sys.stderr)
        return 1
    if not (FRONTEND_DIR / "package.json").exists():
        print(f"Frontend project not found: {FRONTEND_DIR}", file=sys.stderr)
        return 1
    if not (JAVA_BACKEND_DIR / "pom.xml").exists():
        print(f"Java backend project not found: {JAVA_BACKEND_DIR}", file=sys.stderr)
        return 1
    if shutil.which(JAVA_MAVEN_COMMAND) is None and not Path(JAVA_MAVEN_COMMAND).exists():
        print(
            f"Maven command not found: {JAVA_MAVEN_COMMAND}. "
            "请安装 Maven，或设置 MYAGENT_JAVA_MAVEN_COMMAND。",
            file=sys.stderr,
        )
        return 1

    try:
        ensure_port_available(BACKEND_HOST, BACKEND_PORT, "FastAPI")
        ensure_port_available(FRONTEND_HOST, ADMIN_PORT, "Admin 前端")
        ensure_port_available(FRONTEND_HOST, AGENT_PORT, "Agent 前端")
        ensure_port_available(FRONTEND_HOST, DISPLAY_PORT, "大厅大屏")
        ensure_port_available(JAVA_BACKEND_HOST, JAVA_BACKEND_PORT, "Java ERP 后端")
        ensure_port_available(MCP_HOST, MCP_PORT, "Java ERP MCP")
        ensure_port_available(ASYNC_AGENT_HOST, ASYNC_AGENT_PORT, "异步子 Agent Protocol")
    except RuntimeError as exc:
        print(exc, file=sys.stderr)
        return 1

    environment = build_python_env()
    services: list[ManagedService] = []

    def handle_signal(signum: int, _frame: object) -> None:
        print(f"\nReceived signal {signum}; stopping services...", flush=True)
        terminate_processes([item.process for item in services])
        raise SystemExit(0)

    signal.signal(signal.SIGINT, handle_signal)
    if hasattr(signal, "SIGTERM"):
        signal.signal(signal.SIGTERM, handle_signal)

    try:
        ssh_service: ManagedService | None = None
        tunnel_cmd = hybrid_ssh_tunnel_command()
        if tunnel_cmd is not None:
            forward_db = os.environ.get("HYBRID_SSH_FORWARD_DB", "true").strip().lower() in {"1", "true", "yes", "on"}
            probe_port = int(
                os.environ.get("HYBRID_SSH_DB_LOCAL_PORT", "15432")
                if forward_db
                else os.environ.get("HYBRID_SSH_SANDBOX_LOCAL_PORT", "18083")
            )
            if is_tcp_listening("127.0.0.1", probe_port):
                print(f"[0/7] 复用已存在的 Cloud SSH Tunnel (:{probe_port})", flush=True)
            else:
                if shutil.which("ssh") is None:
                    print("OpenSSH (ssh) not found; cannot establish hybrid SSH tunnel.", file=sys.stderr)
                    return 1
                print(f"[0/7] 启动 Cloud SSH Tunnel (:{probe_port}) ...", end=" ", flush=True)
                ssh_service = start_process("Cloud SSH Tunnel", tunnel_cmd, PROJECT_ROOT, environment, verbose=verbose)
                services.append(ssh_service)
                if not wait_for_tcp("127.0.0.1", probe_port, ssh_service.process, timeout=20):
                    print("失败", flush=True)
                    print_failure_tail("Cloud SSH Tunnel", ssh_service.log_path)
                    return 1
                print("就绪", flush=True)

        _start_and_wait_http(
            "1/7",
            "Java ERP Backend",
            java_backend_command(),
            JAVA_BACKEND_DIR,
            environment,
            f"http://{JAVA_BACKEND_HOST}:{JAVA_BACKEND_PORT}/",
            JAVA_BACKEND_PORT,
            services,
            timeout=120,
            verbose=verbose,
        )
        _start_and_wait_http(
            "2/7",
            "Java ERP MCP",
            mcp_command(),
            PROJECT_ROOT,
            environment,
            f"http://{MCP_HOST}:{MCP_PORT}{MCP_PATH}",
            MCP_PORT,
            services,
            verbose=verbose,
        )
        _start_and_wait_http(
            "3/7",
            "Async Agent Protocol",
            async_agent_protocol_command(),
            PROJECT_ROOT,
            environment,
            f"http://{ASYNC_AGENT_HOST}:{ASYNC_AGENT_PORT}/ok",
            ASYNC_AGENT_PORT,
            services,
            timeout=120,
            verbose=verbose,
        )
        _start_and_wait_http(
            "4/7",
            "FastAPI Backend",
            backend_command(),
            PROJECT_ROOT,
            environment,
            f"http://{BACKEND_HOST}:{BACKEND_PORT}/auth/health",
            BACKEND_PORT,
            services,
            verbose=verbose,
        )

        npm_command = shutil.which("npm") or shutil.which("npm.cmd")
        if not npm_command:
            print("npm not found in PATH", file=sys.stderr)
            return 1
        # Vite 配置读取 ADMIN_PORT / AGENT_PORT；这里必须把 start_web 的端口传下去。
        environment["ADMIN_PORT"] = str(ADMIN_PORT)
        environment["AGENT_PORT"] = str(AGENT_PORT)
        environment["DISPLAY_PORT"] = str(DISPLAY_PORT)
        environment["VITE_DISPLAY_PORT"] = str(DISPLAY_PORT)
        # 两个 Vite 的 /api 代理读 JAVA_BACKEND_PORT；不传就会在改端口后仍指 18080
        environment["JAVA_BACKEND_PORT"] = str(JAVA_BACKEND_PORT)

        _start_and_wait_http(
            "5/7",
            "Admin Frontend",
            [npm_command, "run", "dev:admin"],
            FRONTEND_DIR,
            environment,
            f"http://{FRONTEND_HOST}:{ADMIN_PORT}/admin/",
            ADMIN_PORT,
            services,
            verbose=verbose,
        )
        _start_and_wait_http(
            "6/7",
            "Public Display",
            [npm_command, "run", "dev:display"],
            FRONTEND_DIR,
            environment,
            f"http://{FRONTEND_HOST}:{DISPLAY_PORT}/display/",
            DISPLAY_PORT,
            services,
            verbose=verbose,
        )
        _start_and_wait_http(
            "7/7",
            "Agent Frontend",
            [npm_command, "run", "dev:agent"],
            FRONTEND_DIR,
            environment,
            f"http://{FRONTEND_HOST}:{AGENT_PORT}/",
            AGENT_PORT,
            services,
            verbose=verbose,
        )

        print(
            format_startup_summary(
                ssh_enabled=tunnel_cmd is not None,
                sandbox_port=os.environ.get("HYBRID_SSH_SANDBOX_LOCAL_PORT", "18083"),
                minio_port=os.environ.get("HYBRID_SSH_MINIO_LOCAL_PORT", ""),
            ),
            flush=True,
        )
        # SSH 隧道偶发闪断时自动重连，不拖垮本地前后端服务；核心服务异常退出时打印尾部日志
        while True:
            for item in services:
                if item is ssh_service:
                    continue
                exit_code = item.process.poll()
                if exit_code is not None:
                    print(f"\n[{item.name}] 运行期异常退出 (code={exit_code})", file=sys.stderr, flush=True)
                    print_failure_tail(item.name, item.log_path)
                    return 1
            if ssh_service is not None and tunnel_cmd is not None and ssh_service.process.poll() is not None:
                print("[Cloud SSH Tunnel] 连接断开，3 秒后自动重连...", flush=True)
                time.sleep(3)
                services.remove(ssh_service)
                ssh_service = start_process("Cloud SSH Tunnel", tunnel_cmd, PROJECT_ROOT, environment, verbose=verbose)
                services.append(ssh_service)
            time.sleep(1)
    except RuntimeError as exc:
        print(f"Startup aborted: {exc}", file=sys.stderr, flush=True)
        return 1
    except KeyboardInterrupt:
        return 0
    finally:
        terminate_processes([item.process for item in services])


if __name__ == "__main__":
    raise SystemExit(main())
