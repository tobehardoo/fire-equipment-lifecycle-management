"""从隔离演示库采样三个 ERP 只读接口的吞吐与延迟。"""

from __future__ import annotations

import argparse
import asyncio
import json
import math
import os
import time
from collections import Counter
from collections.abc import Mapping
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any

import httpx

from e2e_project_review import credentials_for, login, qa_base_url


READ_ONLY_PERMISSIONS = frozenset({"equipment.view", "todo.view", "dashboard.view"})


ROUTES = {
    "equipment_page": "/api/equipment-items/page?current=1&size=10",
    "todo_count": "/api/todos/count",
    "risk_report": "/api/compliance/risk-report?current=1&size=10",
}


@dataclass(frozen=True)
class Workload:
    requests: int
    concurrency: int
    duration: int
    timeout: int

    def __post_init__(self) -> None:
        if not 1 <= self.requests <= 2000 or not 1 <= self.concurrency <= 32:
            raise ValueError("请求数应为 1–2000，并发数应为 1–32。")
        if not 1 <= self.duration <= 120 or not 1 <= self.timeout <= 15:
            raise ValueError("时限应为 1–120 秒，单请求超时应为 1–15 秒。")


@dataclass
class RouteSamples:
    latencies: list[float] = field(default_factory=list)
    errors: Counter[str] = field(default_factory=Counter)


def benchmark_origin() -> httpx.URL:
    if os.getenv("FIRESAFETY_QA_ALLOW_BENCHMARK") != "isolated-demo-db":
        raise SystemExit("仅可对隔离演示库采样。确认后设置 FIRESAFETY_QA_ALLOW_BENCHMARK=isolated-demo-db。")
    origin = qa_base_url()
    if origin.host not in {"127.0.0.1", "::1"}:
        raise SystemExit("性能采样入口必须是回环地址 127.0.0.1 或 [::1]。")
    return origin


def summarize(latencies: list[float], errors: Mapping[str, int], elapsed: float) -> dict[str, Any]:
    ordered = sorted(latencies)
    success = len(ordered)
    failures = sum(errors.values())
    attempted = success + failures
    percentiles = {"p50": 0.50, "p95": 0.95, "p99": 0.99}
    return {
        "attempted": attempted,
        "succeeded": success,
        "failed": failures,
        "success_qps": round(success / elapsed, 3) if elapsed else None,
        "attempt_qps": round(attempted / elapsed, 3) if elapsed else None,
        "error_rate": failures / attempted if attempted else None,
        "latency_ms": {
            label: round(ordered[math.ceil(level * success) - 1], 3) for label, level in percentiles.items()
        } if success else None,
        "errors": dict(sorted(errors.items())),
    }


async def _request_outcome(client: httpx.AsyncClient, url: str, timeout: float) -> str | None:
    try:
        async with asyncio.timeout(timeout):
            response = await client.get(url)
    except (TimeoutError, httpx.TimeoutException):
        return "timeout"
    except httpx.RequestError as error:
        return type(error).__name__
    if response.status_code != 200:
        return f"http_{response.status_code}"
    try:
        payload = response.json()
    except ValueError:
        return "invalid_json"
    code = payload.get("code") if isinstance(payload, dict) else None
    if type(code) is not int:
        return "invalid_envelope"
    return None if code == 200 else f"business_{code}"


async def measure(client: httpx.AsyncClient, workload: Workload) -> dict[str, Any]:
    samples = {name: RouteSamples() for name in ROUTES}
    names = tuple(ROUTES)
    tickets = iter(range(workload.requests))
    started = time.perf_counter()
    deadline = started + workload.duration

    async def worker() -> None:
        for ticket in tickets:
            send_at = time.perf_counter()
            if send_at >= deadline:
                return
            name = names[ticket % len(names)]
            outcome = await _request_outcome(client, ROUTES[name], min(deadline - send_at, workload.timeout))
            if outcome is None:
                samples[name].latencies.append((time.perf_counter() - send_at) * 1000)
            else:
                samples[name].errors[outcome] += 1

    await asyncio.gather(*(worker() for _ in range(min(workload.concurrency, workload.requests))))
    elapsed = time.perf_counter() - started
    all_latencies = [latency for sample in samples.values() for latency in sample.latencies]
    all_errors: Counter[str] = Counter()
    for sample in samples.values():
        all_errors.update(sample.errors)
    return {
        "elapsed_seconds": round(elapsed, 4),
        "requested": workload.requests,
        "concurrency": workload.concurrency,
        "duration_limit_seconds": workload.duration,
        "per_request_timeout_seconds": workload.timeout,
        "summary": summarize(all_latencies, all_errors, elapsed),
        "routes": {name: summarize(sample.latencies, sample.errors, elapsed) for name, sample in samples.items()},
    }


async def require_benchmark_reader(client: httpx.AsyncClient, actor: Mapping[str, Any]) -> None:
    if not actor.get("business_user_id"):
        raise SystemExit("性能采样需要绑定业务人员的专用只读演示账号。")
    response = await client.get("/api/access/me")
    response.raise_for_status()
    raw = response.json()
    access = raw.get("data") if isinstance(raw, dict) and raw.get("code") == 200 else None
    permissions = access.get("permissions") if isinstance(access, dict) else None
    if (not isinstance(access, dict) or access.get("platformAdmin") is not False
            or not isinstance(permissions, list)
            or not all(isinstance(value, str) for value in permissions)
            or set(permissions) != READ_ONLY_PERMISSIONS):
        raise SystemExit("性能采样账号必须且只能具备 equipment.view、todo.view 和 dashboard.view。")


async def _run(workload: Workload) -> dict[str, Any]:
    origin = benchmark_origin()
    credentials = credentials_for("AGENT")
    if credentials is None:
        raise SystemExit("缺少演示账号。")
    limits = httpx.Limits(max_connections=workload.concurrency, max_keepalive_connections=workload.concurrency)
    async with httpx.AsyncClient(
        base_url=origin, limits=limits, timeout=workload.timeout, trust_env=False, follow_redirects=False,
    ) as client:
        actor = await login(client, "AGENT", credentials)
        await require_benchmark_reader(client, actor)
        return await measure(client, workload)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--requests", type=int, default=120, help="请求总数上限")
    parser.add_argument("--concurrency", type=int, default=4, help="并发请求上限")
    parser.add_argument("--duration", type=int, default=20, help="发起及结束请求的软时限（秒）")
    parser.add_argument("--timeout", type=int, default=5, help="单请求超时（秒）")
    parser.add_argument("--output", type=Path, help="将结构化测量结果保存为 JSON")
    args = parser.parse_args()
    try:
        workload = Workload(args.requests, args.concurrency, args.duration, args.timeout)
        result = asyncio.run(_run(workload))
        rendered = json.dumps(result, ensure_ascii=False, indent=2)
        if args.output is None:
            print(rendered)
        else:
            args.output.write_text(rendered + "\n", encoding="utf-8")
    except (ValueError, OSError, httpx.RequestError) as error:
        parser.error(str(error))
    return 1 if result["summary"]["failed"] or not result["summary"]["attempted"] else 0


if __name__ == "__main__":
    raise SystemExit(main())
