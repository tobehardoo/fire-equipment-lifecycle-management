import json
import os
from pathlib import Path
import shlex
import shutil
import subprocess
from tempfile import TemporaryDirectory
from typing import Any
import unittest


HYBRID_DIR = Path(__file__).resolve().parents[1] / "deploy" / "hybrid"
DOCKER = shutil.which("docker")


@unittest.skipUnless(DOCKER, "Docker Compose CLI is not installed")
class HybridPostgresDeployTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls) -> None:
        result = subprocess.run(
            ["docker", "compose", "version"], capture_output=True, check=False
        )
        if result.returncode:
            raise unittest.SkipTest("Docker Compose CLI is not available")

    def rendered_postgres(self, **overrides: str) -> dict[str, Any]:
        env = os.environ.copy()
        env["POSTGRES_PASSWORD"] = "hybrid-test-password"
        env.pop("POSTGRES_CERT_DIR", None)
        env.pop("POSTGRES_PORT_BINDING", None)
        env.update(overrides)

        result = subprocess.run(
            [
                "docker", "compose", "--env-file", str(HYBRID_DIR / ".env.example"),
                "-f", str(HYBRID_DIR / "compose.yml"), "config", "--format", "json",
            ],
            env=env,
            capture_output=True,
            encoding="utf-8",
            check=True,
        )
        return json.loads(result.stdout)["services"]["postgres"]

    def cert_mount(self, **overrides: str) -> dict[str, Any]:
        return next(
            mount for mount in self.rendered_postgres(**overrides)["volumes"]
            if mount["type"] == "bind" and mount["target"] != "/docker-entrypoint-initdb.d"
        )

    def test_reads_certificates_from_installer_sibling_directory(self) -> None:
        mount = self.cert_mount()

        self.assertEqual(Path(mount["source"]), HYBRID_DIR.parent / "certs")
        self.assertTrue(mount["read_only"])
        self.assertFalse(mount["bind"].get("create_host_path", False))

    def test_accepts_existing_custom_certificate_directory(self) -> None:
        with TemporaryDirectory(prefix="hybrid-certs-") as cert_dir:
            mount = self.cert_mount(POSTGRES_CERT_DIR=cert_dir)

            self.assertEqual(Path(mount["source"]), Path(cert_dir))

    def test_supports_loopback_only_postgres_publish(self) -> None:
        port, = self.rendered_postgres(POSTGRES_PORT_BINDING="127.0.0.1:5432")["ports"]

        self.assertEqual(port.get("host_ip"), "127.0.0.1")
        self.assertEqual(port["published"], "5432")
        self.assertEqual(port["target"], 5432)

    def test_healthcheck_requires_tcp_server(self) -> None:
        _, command = self.rendered_postgres()["healthcheck"]["test"]
        arguments = shlex.split(command)

        self.assertIn("-h", arguments)
        self.assertEqual(arguments[arguments.index("-h") + 1], "127.0.0.1")
