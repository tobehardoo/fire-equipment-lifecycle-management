"""在内存 HTTP 传输中验证性能采样的安全边界和汇总。"""

from __future__ import annotations

import unittest
import asyncio
from unittest.mock import patch

import httpx

from benchmark_erp import Workload, benchmark_origin, measure, require_benchmark_reader, summarize


class BenchmarkTests(unittest.IsolatedAsyncioTestCase):
    async def test_samples_are_bounded_and_failures_are_counted(self) -> None:
        pending = 0
        peak = 0
        methods: list[str] = []

        async def respond(request: httpx.Request) -> httpx.Response:
            nonlocal pending, peak
            methods.append(request.method)
            pending += 1
            peak = max(peak, pending)
            try:
                await asyncio.sleep(0)
                if request.url.path == "/api/todos/count":
                    return httpx.Response(200, json={"code": 500})
                return httpx.Response(200, json={"code": 200})
            finally:
                pending -= 1

        workload = Workload(requests=6, concurrency=2, duration=2, timeout=1)
        async with httpx.AsyncClient(
            base_url="http://127.0.0.1:8123", transport=httpx.MockTransport(respond),
        ) as client:
            report = await measure(client, workload)
        self.assertEqual(report["summary"]["attempted"], 6)
        self.assertEqual(report["summary"]["succeeded"], 4)
        self.assertEqual(report["summary"]["errors"], {"business_500": 2})
        self.assertEqual(methods, ["GET"] * 6)
        self.assertEqual(peak, 2)
        self.assertGreater(report["summary"]["success_qps"], 0)

    def test_percentiles_and_failure_only_metrics(self) -> None:
        summary = summarize([1.0, 2.0, 4.0, 8.0], {"http_503": 1}, elapsed=2.0)
        self.assertEqual(summary["latency_ms"], {"p50": 2.0, "p95": 8.0, "p99": 8.0})
        self.assertEqual(summary["success_qps"], 2.0)
        self.assertEqual(summary["error_rate"], 0.2)
        self.assertIsNone(summarize([], {"timeout": 1}, elapsed=1.0)["latency_ms"])

    def test_target_requires_opt_in_and_literal_loopback(self) -> None:
        with patch.dict("os.environ", {}, clear=True):
            with self.assertRaisesRegex(SystemExit, "隔离演示库"):
                benchmark_origin()
        with patch.dict("os.environ", {
            "FIRESAFETY_QA_ALLOW_BENCHMARK": "isolated-demo-db",
            "FIRESAFETY_QA_BASE_URL": "https://test.example.org",
        }):
            with self.assertRaisesRegex(SystemExit, "回环地址"):
                benchmark_origin()
        with patch.dict("os.environ", {
            "FIRESAFETY_QA_ALLOW_BENCHMARK": "isolated-demo-db",
            "FIRESAFETY_QA_BASE_URL": "http://127.0.0.1:8123",
        }):
            self.assertEqual(benchmark_origin().port, 8123)

    async def test_preflight_requires_bound_account_with_only_workload_reads(self) -> None:
        async def check(permissions: list[str], platform: bool, actor: dict) -> None:
            def respond(request: httpx.Request) -> httpx.Response:
                self.assertEqual(request.url.path, "/api/access/me")
                return httpx.Response(200, json={"code": 200, "data": {
                    "platformAdmin": platform, "permissions": permissions,
                }})
            async with httpx.AsyncClient(base_url="http://127.0.0.1:8123",
                    transport=httpx.MockTransport(respond)) as client:
                await require_benchmark_reader(client, actor)

        allowed = ["equipment.view", "todo.view", "dashboard.view"]
        await check(allowed, False, {"business_user_id": 1})
        for permissions, platform, actor in [
            (allowed, False, {"business_user_id": None}),
            (allowed, True, {"business_user_id": 1}),
            (allowed + ["order.receive"], False, {"business_user_id": 1}),
            (allowed[:-1], False, {"business_user_id": 1}),
        ]:
            with self.assertRaises(SystemExit):
                await check(permissions, platform, actor)

    def test_limits_are_enforced(self) -> None:
        with self.assertRaises(ValueError):
            Workload(requests=1, concurrency=99, duration=2, timeout=1)
