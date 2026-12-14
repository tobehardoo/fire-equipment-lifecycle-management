"""验证统一启动脚本在端口冲突时不会启动错误的子服务。"""

from __future__ import annotations

import os
import socket
import subprocess
import sys
import tempfile
import time
import unittest
from pathlib import Path
from unittest.mock import MagicMock, patch
from urllib.error import HTTPError

from start_web import (
    _detect_python,
    async_agent_protocol_command,
    build_python_env,
    ensure_port_available,
    format_startup_summary,
    hybrid_ssh_tunnel_command,
    java_backend_command,
    parse_args,
    service_log_path,
    start_process,
    tail_log_lines,
    terminate_processes,
    wait_for_http,
)


class PythonDetectionTests(unittest.TestCase):
    def test_ignores_old_virtualenv_directory(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            project_root = Path(directory)
            legacy_python = project_root / "myagent" / "Scripts" / "python.exe"
            legacy_python.parent.mkdir(parents=True)
            legacy_python.touch()
            with patch.dict(os.environ, {"PYWEB_PYTHON": ""}), patch(
                "start_web.PROJECT_ROOT", project_root
            ):
                self.assertEqual(
                    _detect_python(), project_root / ".venv" / "Scripts" / "python.exe"
                )


class EnsurePortAvailableTests(unittest.TestCase):
    """覆盖启动前端口检查的核心行为。"""

    def test_raises_when_port_is_already_listening(self) -> None:
        """端口被占用时应在启动子进程前提供明确错误。"""
        with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as listener:
            listener.bind(("127.0.0.1", 0))
            listener.listen()
            occupied_port = listener.getsockname()[1]

            with self.assertRaisesRegex(RuntimeError, str(occupied_port)):
                ensure_port_available("127.0.0.1", occupied_port, "测试服务")

    @patch("start_web.socket.socket")
    def test_reports_system_port_reservation_separately(self, socket_mock) -> None:
        """系统拒绝绑定时不能误报为旧进程占用端口。"""
        probe = socket_mock.return_value.__enter__.return_value
        probe.bind.side_effect = PermissionError(13, "Permission denied")

        with self.assertRaisesRegex(RuntimeError, "系统拒绝绑定"):
            ensure_port_available("127.0.0.1", 4500, "Vue")

    @patch("start_web.urlopen")
    def test_http_406_counts_as_service_ready(self, urlopen_mock) -> None:
        """MCP 端点普通 GET 返回 406 时仍应视为服务已监听。"""
        urlopen_mock.side_effect = HTTPError(
            "http://127.0.0.1:18081/mcp",
            406,
            "Not Acceptable",
            None,
            None,
        )

        process = MagicMock()
        process.poll.return_value = None
        self.assertTrue(wait_for_http("http://127.0.0.1:18081/mcp", process))

    def test_async_agent_command_uses_the_local_agent_protocol_runtime(self) -> None:
        """异步子 Agent 图必须由本地 LangGraph CLI 使用项目配置启动。"""
        command = async_agent_protocol_command()

        self.assertIn("langgraph_cli", command)
        self.assertIn("langgraph.json", command)
        self.assertIn("--no-browser", command)
        self.assertEqual(
            build_python_env()["MYAGENT_ASYNC_AGENT_PROTOCOL_URL"],
            "http://127.0.0.1:18082",
        )
        self.assertEqual(build_python_env()["LOG_COLOR"], "false")

    def test_shared_internal_key_is_generated_for_blank_config(self) -> None:
        with patch.dict(os.environ, {"FIRESAFETY_MCP_TOKEN": ""}):
            environment = build_python_env()
        self.assertGreaterEqual(len(environment["FIRESAFETY_MCP_TOKEN"]), 32)
        self.assertEqual(environment["FIRESAFETY_LAUNCH_MCP_TOKEN"], environment["FIRESAFETY_MCP_TOKEN"])

    def test_longer_auth_read_timeout_defaults_to_thirty_seconds(self) -> None:
        with patch.dict(os.environ, clear=True):
            environment = build_python_env()
        self.assertEqual(environment["FIRESAFETY_AUTH_READ_TIMEOUT_SECONDS"], "30")

    def test_explicit_auth_read_timeout_overrides_launcher_default(self) -> None:
        with patch.dict(os.environ, {"FIRESAFETY_AUTH_READ_TIMEOUT_SECONDS": "12"}):
            environment = build_python_env()
        self.assertEqual(environment["FIRESAFETY_AUTH_READ_TIMEOUT_SECONDS"], "12")

    def test_java_backend_command_uses_maven_project_and_configured_port(self) -> None:
        """Java 后端命令必须从迁移后的 Maven 项目启动并传入服务端口。"""
        command = java_backend_command()
        command_text = " ".join(command)

        self.assertIn("spring-boot:run", command)
        self.assertIn("java-backend", command_text)
        self.assertIn("pom.xml", command_text)
        self.assertIn(
            "-Dspring-boot.run.arguments=--server.address=127.0.0.1 --server.port=18080",
            command,
        )
        self.assertEqual(
            build_python_env()["JAVA_API_BASE_URL"],
            "http://127.0.0.1:18080/api",
        )

    @unittest.skipUnless(os.name == "nt", "Windows 进程树清理")
    def test_stop_terminates_a_descendant_listener(self) -> None:
        """
        停止父进程后，孙进程占用的端口也必须释放。
        """
        with socket.socket() as probe:
            probe.bind(("127.0.0.1", 0))
            port = probe.getsockname()[1]
        child_code = (
            "import socket,time; s=socket.socket(); "
            f"s.bind(('127.0.0.1',{port})); s.listen(); time.sleep(60)"
        )
        parent_code = (
            "import subprocess,sys,time; "
            f"subprocess.Popen([sys.executable,'-c',{child_code!r}]); time.sleep(60)"
        )
        process = subprocess.Popen([sys.executable, "-c", parent_code])
        try:
            deadline = time.monotonic() + 10
            while time.monotonic() < deadline:
                with socket.socket() as probe:
                    if probe.connect_ex(("127.0.0.1", port)) == 0:
                        break
                time.sleep(0.05)
            else:
                self.fail("受控子进程未开始监听")
            terminate_processes([process])
            ensure_port_available("127.0.0.1", port, "受控测试服务")
        finally:
            terminate_processes([process])

    def test_hybrid_ssh_tunnel_command_disabled_by_default(self) -> None:
        self.assertIsNone(hybrid_ssh_tunnel_command({}))
        self.assertIsNone(hybrid_ssh_tunnel_command({"HYBRID_SSH_ENABLED": "true"}))

    def test_hybrid_ssh_tunnel_command_builds_key_only_forwarding(self) -> None:
        cmd = hybrid_ssh_tunnel_command({
            "HYBRID_SSH_ENABLED": "true",
            "HYBRID_SSH_HOST": "8.134.88.61",
            "HYBRID_SSH_USER": "root",
            "HYBRID_SSH_PORT": "22",
            "HYBRID_SSH_KEY_PATH": "~/.ssh/deepseekagent_ecs_ed25519",
            "HYBRID_SSH_KNOWN_HOSTS": "~/.ssh/deepseekagent_ecs_known_hosts",
            "HYBRID_SSH_DB_LOCAL_PORT": "15432",
            "HYBRID_SSH_SANDBOX_LOCAL_PORT": "18083",
        })
        self.assertIsNotNone(cmd)
        assert cmd is not None
        self.assertIn("BatchMode=yes", cmd)
        self.assertIn("127.0.0.1:15432:127.0.0.1:5432", cmd)
        self.assertIn("127.0.0.1:18083:127.0.0.1:18083", cmd)
        self.assertEqual(cmd[-1], "root@8.134.88.61")

    def test_hybrid_ssh_tunnel_supports_minio_without_db_forwarding(self) -> None:
        cmd = hybrid_ssh_tunnel_command({
            "HYBRID_SSH_ENABLED": "true",
            "HYBRID_SSH_HOST": "8.134.88.61",
            "HYBRID_SSH_FORWARD_DB": "false",
            "HYBRID_SSH_MINIO_LOCAL_PORT": "19000",
            "HYBRID_SSH_SANDBOX_LOCAL_PORT": "18083",
        })
        self.assertIsNotNone(cmd)
        assert cmd is not None
        self.assertNotIn("127.0.0.1:15432:127.0.0.1:5432", cmd)
        self.assertIn("127.0.0.1:19000:127.0.0.1:9000", cmd)
        self.assertIn("127.0.0.1:18083:127.0.0.1:18083", cmd)

    def test_start_process_writes_full_output_to_service_log_file(self) -> None:
        """子进程输出应完整写入各自日志文件，且支持读取尾部行定位故障。"""
        with tempfile.TemporaryDirectory() as directory:
            log_dir = Path(directory)
            service = start_process(
                "Java ERP Backend",
                [sys.executable, "-c", "for i in range(5): print(f'line-{i}')"],
                Path(directory),
                os.environ.copy(),
                log_dir=log_dir,
                verbose=False,
            )
            try:
                service.process.wait(timeout=5)
                if service.output_thread is not None:
                    service.output_thread.join(timeout=2)
                self.assertEqual(service.log_path, service_log_path("Java ERP Backend", log_dir))
                self.assertEqual(tail_log_lines(service.log_path, max_lines=3), ["line-2", "line-3", "line-4"])
            finally:
                terminate_processes([service.process])

    def test_format_startup_summary_lists_all_core_ports(self) -> None:
        """底部汇总面板应包含全部前后端核心服务端口与隧道端口。"""
        summary = format_startup_summary(
            ssh_enabled=True,
            sandbox_port="18083",
            minio_port="19000",
            log_dir=Path("logs"),
        )
        for token in ("4001", "4100", "4200", "18000", "18080", "18081", "18082", "18083", "19000", "logs"):
            self.assertIn(token, summary)

    def test_parse_args_defaults_to_quiet_and_supports_verbose_flag(self) -> None:
        self.assertFalse(parse_args([]).verbose)
        self.assertTrue(parse_args(["--verbose"]).verbose)
