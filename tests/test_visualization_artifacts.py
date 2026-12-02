"""图表资源保存、过期和占位图片测试。"""

from __future__ import annotations

import os
import tempfile
import unittest
from pathlib import Path
from unittest.mock import AsyncMock, patch

from fastapi.testclient import TestClient

from agent.schema import AsyncTaskBinding
from api.auth import SESSION_COOKIE_NAME
from services.chart_png import chart_export_spec, render_chart_png
from services import visualization_artifacts
from api.chat import app, download_analysis_report


TASK_ID = "3f2b8c1e-9a4d-4c6f-8b2a-1d5e7f9a0b3c"


class VisualizationArtifactTests(unittest.IsolatedAsyncioTestCase):
    """验证图表文件过期后不会继续返回旧资源。"""

    def test_resolves_the_project_runtime_directory_after_module_move(self) -> None:
        """资源目录位于项目根目录下的 runtime。"""
        self.assertEqual(
            visualization_artifacts.PROJECT_DIR,
            Path(__file__).resolve().parents[1],
        )

    def test_expired_file_is_removed_and_no_longer_resolved(self) -> None:
        with tempfile.TemporaryDirectory() as temp_dir, patch.object(
            visualization_artifacts,
            "VISUALIZATION_DIR",
            Path(temp_dir),
        ), patch.dict("os.environ", {"MYAGENT_VISUALIZATION_TTL_DAYS": "1"}):
            artifact = visualization_artifacts.save_visualization(b"png", "image/png", task_id=TASK_ID)
            path = Path(artifact["path"])
            old_time = path.stat().st_mtime - 2 * 86400
            os.utime(path, (old_time, old_time))

            self.assertIsNone(
                visualization_artifacts.get_visualization_path(artifact["artifact_id"])
            )
            self.assertEqual(visualization_artifacts.cleanup_expired_visualizations(), 1)
            self.assertFalse(path.exists())

    def test_html_artifact_uses_html_extension(self) -> None:
        with tempfile.TemporaryDirectory() as temp_dir, patch.object(
            visualization_artifacts,
            "VISUALIZATION_DIR",
            Path(temp_dir),
        ):
            artifact = visualization_artifacts.save_visualization(
                b"<html><body>chart</body></html>",
                "text/html",
                task_id=TASK_ID,
            )

            path = Path(artifact["path"])
            self.assertEqual(path.suffix, ".html")
            self.assertEqual(path.read_bytes(), b"<html><body>chart</body></html>")
            self.assertEqual(visualization_artifacts.get_visualization_task_id(path), TASK_ID)

    async def test_report_download_reads_sandbox_content_without_local_artifact(self) -> None:
        """报告下载只透传沙箱字节，不走本地图表 artifact 存储。"""
        with patch(
            "api.chat.agent_loader.download_sandbox_report",
            new=AsyncMock(return_value=("report_20260928_120000.md", b"# report")),
        ) as download:
            response = await download_analysis_report("e" * 32, user_id="u1")

        download.assert_awaited_once_with("u1", "e" * 32)
        self.assertEqual(response.body, b"# report")
        self.assertTrue(response.media_type.startswith("text/markdown"))
        self.assertEqual(
            response.headers["content-disposition"],
            'attachment; filename="report_20260928_120000.md"',
        )

    async def test_report_download_supports_unicode_and_quoted_filenames(self) -> None:
        from urllib.parse import unquote

        for filename in ("合成数据验收报告.md", 'inspection "report".md'):
            with self.subTest(filename=filename), patch(
                "api.chat.agent_loader.download_sandbox_report",
                new=AsyncMock(return_value=(filename, b"# report")),
            ):
                response = await download_analysis_report("e" * 32, user_id="u1")
                header = response.headers["content-disposition"]
                self.assertTrue(header.isascii())
                self.assertEqual(unquote(header.split("filename*=UTF-8''", 1)[1]), filename)
                self.assertEqual(response.body, b"# report")


class ChartPngLayoutTests(unittest.TestCase):
    def test_column_export_keeps_multiple_series_grouped_by_default(self) -> None:
        from matplotlib.axes import Axes

        spec = chart_export_spec("column", {
            "data": [
                {"category": "Hall", "value": 2, "group": "Inspection"},
                {"category": "Hall", "value": 5, "group": "Maintenance"},
            ],
        })
        self.assertIsNotNone(spec)
        self.assertFalse(spec.stacked)
        with patch.object(Axes, "bar", autospec=True, side_effect=Axes.bar) as bars:
            png = render_chart_png(spec)

        self.assertTrue(png.startswith(b"\x89PNG\r\n\x1a\n"))
        first, second = bars.call_args_list
        self.assertNotEqual(first.args[1], second.args[1])
        self.assertEqual(first.args[2], [2])
        self.assertEqual(second.args[2], [5])
        self.assertIsNone(first.kwargs["bottom"])
        self.assertIsNone(second.kwargs["bottom"])

    def test_stack_defaults_and_explicit_options_follow_the_chart_service(self) -> None:
        rows = [
            {"category": "Hall", "value": 2, "group": "Inspection"},
            {"category": "Hall", "value": 5, "group": "Maintenance"},
        ]
        for chart_type, options, expected in (
            ("bar", {}, True),
            ("column", {}, False),
            ("bar", {"stack": False}, False),
            ("column", {"stack": True}, True),
            ("bar", {"group": True, "stack": True}, True),
            ("column", {"group": True, "stack": True}, True),
            ("column", {"group": False}, False),
        ):
            with self.subTest(chart_type=chart_type, options=options):
                spec = chart_export_spec(chart_type, {"input": {"data": rows, **options}})
                self.assertIsNotNone(spec)
                self.assertEqual(spec.stacked, expected)


class VisualizationAccessTests(unittest.TestCase):
    """通过 HTTP 验证登录和归属边界。"""

    def setUp(self) -> None:
        self.directory = Path(self.enterContext(tempfile.TemporaryDirectory()))
        self.enterContext(patch.object(visualization_artifacts, "VISUALIZATION_DIR", self.directory))
        self.client = TestClient(app)
        self.addCleanup(self.client.close)
        self.artifact_id = "a" * 32
        (self.directory / f"{self.artifact_id}.{TASK_ID}.html").write_text(
            "<html><body>chart</body></html>", encoding="utf-8",
        )
        self.url = f"/visualizations/{self.artifact_id}"
        self.binding = self.enterContext(patch(
            "api.chat.agent_loader.get_async_task_binding",
            new=AsyncMock(return_value=AsyncTaskBinding(TASK_ID, "owner", "巡检员", "main-thread")),
        ))
        self.session = self.enterContext(patch(
            "api.chat.agent_loader.get_session",
            new=AsyncMock(return_value={"thread_id": "main-thread"}),
        ))

    def login_as(self, user_id: str) -> None:
        self.client.cookies.set(SESSION_COOKIE_NAME, "test-cookie")
        self.enterContext(patch("api.auth._ensure_repository", new=AsyncMock()))
        self.enterContext(patch(
            "api.auth._repository_call", new=AsyncMock(return_value={"user_id": user_id}),
        ))

    def test_requires_cookie_even_when_query_provides_owner(self) -> None:
        self.assertEqual(self.client.get(self.url, params={"user_id": "owner"}).status_code, 401)
        self.binding.assert_not_awaited()

    def test_foreign_and_missing_artifacts_get_same_placeholder(self) -> None:
        self.login_as("foreign")
        denied = self.client.get(self.url, params={"user_id": "owner", "download": "1"})
        missing = self.client.get(f"/visualizations/{'d' * 32}")
        self.assertEqual(denied.status_code, missing.status_code)
        self.assertEqual(denied.content, missing.content)
        self.assertEqual(denied.headers["content-type"], "image/svg+xml")
        self.assertIn("图表已过期", denied.text)
        self.session.assert_not_awaited()

    def test_legacy_ownerless_artifact_expires(self) -> None:
        self.login_as("owner")
        legacy_id = "b" * 32
        (self.directory / f"{legacy_id}.html").write_text("<html>legacy</html>", encoding="utf-8")
        response = self.client.get(f"/visualizations/{legacy_id}")
        self.assertEqual(response.headers["content-type"], "image/svg+xml")
        self.assertIn("图表已过期", response.text)
        self.binding.assert_not_awaited()

    def test_chart_is_unavailable_after_parent_session_deletion(self) -> None:
        self.login_as("owner")
        self.session.return_value = None
        response = self.client.get(self.url)
        self.assertIn("图表已过期", response.text)

    def test_owner_can_open_sandboxed_html(self) -> None:
        self.login_as("owner")
        response = self.client.get(self.url)
        self.assertIn("chart", response.text)
        self.assertTrue(response.headers["content-type"].startswith("text/html"))
        self.assertEqual(response.headers["content-security-policy"], "sandbox allow-scripts")
        self.assertEqual(response.headers["x-content-type-options"], "nosniff")
        self.assertEqual(response.headers.get("cache-control"), "private, no-store")
        self.assertNotIn("content-disposition", response.headers)
        self.binding.assert_awaited_once_with(TASK_ID)
        self.session.assert_awaited_once_with("owner", "main-thread")

    def test_owner_can_download_attachment(self) -> None:
        self.login_as("owner")
        response = self.client.get(self.url, params={"download": "1"})
        self.assertEqual(
            response.headers["content-disposition"],
            f'attachment; filename="chart-{self.artifact_id}.html"',
        )

    def test_owner_can_export_png_from_the_saved_chart_data(self) -> None:
        from services.chart_png import chart_export_spec

        self.login_as("owner")
        spec = chart_export_spec("column", {
            "title": "各点位超期器材数量",
            "data": [{"category": "办公室", "value": 0}, {"category": "教学楼一层", "value": 4}],
        })
        saved = visualization_artifacts.save_visualization(
            b"<html><script>throw new Error('HTML must not be rendered for PNG')</script></html>",
            "text/html", task_id=TASK_ID, png_spec=spec,
        )
        artifact_id = saved["artifact_id"]
        url = f"/visualizations/{artifact_id}"

        self.assertEqual(self.client.get(url).headers["content-security-policy"], "sandbox allow-scripts")
        response = self.client.get(f"{url}/png")
        self.assertEqual(response.status_code, 200)
        self.assertEqual(response.headers["content-type"], "image/png")
        self.assertEqual(response.headers["content-disposition"], f'attachment; filename="chart-{artifact_id}.png"')
        self.assertTrue(response.content.startswith(b"\x89PNG\r\n\x1a\n"))
        self.assertGreater(len(response.content), 1000)

    def test_only_owner_can_access_png_and_legacy_html_stays_available(self) -> None:
        self.assertEqual(self.client.get(f"{self.url}/png").status_code, 401)
        self.login_as("owner")
        self.assertEqual(self.client.get(f"{self.url}/png").status_code, 404)
        self.assertIn("chart", self.client.get(self.url).text)
        self.session.return_value = None
        self.assertEqual(self.client.get(f"{self.url}/png").status_code, 404)


if __name__ == "__main__":
    unittest.main()
