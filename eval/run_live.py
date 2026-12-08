"""针对本地/混合云隔离环境运行 eval/cases.json 全部 80 条真实模型评测用例。"""

from __future__ import annotations

import argparse
from concurrent.futures import ThreadPoolExecutor
import json
import os
import subprocess
import sys
import threading
import time
import urllib.error
import urllib.request
from http.cookiejar import CookieJar
from pathlib import Path
from typing import Any

import psycopg
from dotenv import load_dotenv

from eval.run import Case, load_cases

PROJECT_ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(PROJECT_ROOT / "src"))
load_dotenv(PROJECT_ROOT / ".env")

from api.auth import _hash_password  # noqa: E402

ROLE_USER_IDS = {
    "unbound": None,
    "reader": 1,
    "safety_officer": 2,
    "inspector": 3,
    "purchaser": 4,
}


class ApiClient:
    def __init__(self, base_url: str, account: str, password: str) -> None:
        self.base_url = base_url.rstrip("/")
        self.account = account
        self.password = password
        self.cookies = CookieJar()
        self.opener = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(self.cookies))
        self.user_id: str = ""
        self.username: str = account

    def login(self) -> None:
        res = self._json("POST", "/auth/login", {"account": self.account, "password": self.password})
        user = res.get("user") or res
        self.user_id = str(user.get("user_id") or user.get("id") or "")
        self.username = str(user.get("username") or user.get("account") or self.account)

    def _json(self, method: str, path: str, payload: dict[str, Any] | None = None) -> dict[str, Any]:
        data = json.dumps(payload).encode("utf-8") if payload is not None else None
        req = urllib.request.Request(
            f"{self.base_url}{path}",
            data=data,
            method=method,
            headers={"Content-Type": "application/json"},
        )
        with self.opener.open(req, timeout=60) as resp:
            return json.loads(resp.read().decode("utf-8"))

    def stream_chat(self, message: str, thread_id: str | None = None) -> dict[str, Any]:
        payload: dict[str, Any] = {
            "message": message,
            "user_id": self.user_id,
            "username": self.username,
        }
        if thread_id:
            payload["thread_id"] = thread_id
        return self._read_sse("/chat/stream", payload)

    def resume_chat(self, thread_id: str, resume_payload: dict[str, Any]) -> dict[str, Any]:
        payload = {
            "resume": resume_payload,
            "user_id": self.user_id,
            "username": self.username,
        }
        return self._read_sse(f"/chat/{thread_id}/resume", payload)

    def get_messages(self, thread_id: str) -> dict[str, Any]:
        return self._json("GET", f"/history/{thread_id}/messages")

    def _read_sse(self, path: str, payload: dict[str, Any]) -> dict[str, Any]:
        req = urllib.request.Request(
            f"{self.base_url}{path}",
            data=json.dumps(payload).encode("utf-8"),
            method="POST",
            headers={"Content-Type": "application/json", "Accept": "text/event-stream"},
        )
        events: list[dict[str, Any]] = []
        with self.opener.open(req, timeout=180) as resp:
            for raw_line in resp:
                line = raw_line.decode("utf-8", errors="replace").strip()
                if not line.startswith("data:"):
                    continue
                body = line[5:].strip()
                if not body or body == "[DONE]":
                    continue
                try:
                    events.append(json.loads(body))
                except ValueError:
                    continue

        done_evt = next((e for e in reversed(events) if e.get("type") == "done"), {})
        err_evt = next((e for e in events if e.get("type") == "error"), None)
        if err_evt is not None and not done_evt:
            raise RuntimeError(f"Agent SSE error on {path}: {err_evt}")
        interrupt_evts = [
            e for e in events if e.get("type") in {"hitl_approval", "information_request", "unknown"}
            or e.get("interrupt_type") in {"hitl_approval", "information_request", "unknown"}
        ]
        first_interrupt = interrupt_evts[0] if interrupt_evts else None
        interrupt_type = None
        interrupt_id = None
        if first_interrupt is not None:
            interrupt_type = first_interrupt.get("interrupt_type") or first_interrupt.get("type")
            interrupt_id = first_interrupt.get("interrupt_id")
        return {
            "thread_id": done_evt.get("thread_id"),
            "done": bool(done_evt),
            "answer": done_evt.get("content", ""),
            "interrupted": bool(done_evt.get("interrupted")),
            "interrupt_type": interrupt_type,
            "interrupt_id": interrupt_id,
            "interrupt_event": first_interrupt,
            "events": events,
        }


def seed_auth_accounts(auth_dsn: str, password: str) -> None:
    pw_hash = _hash_password(password)
    with psycopg.connect(auth_dsn) as conn:
        with conn.cursor() as cur:
            for role, biz_id in ROLE_USER_IDS.items():
                account = f"90990000{0 if biz_id is None else biz_id:02d}"
                cur.execute(
                    """
                    INSERT INTO auth_users (user_id, account, password_hash, business_user_id)
                    VALUES (gen_random_uuid()::text, %s, %s, %s)
                    ON CONFLICT (account) DO UPDATE
                    SET password_hash = EXCLUDED.password_hash,
                        business_user_id = EXCLUDED.business_user_id
                    """,
                    (account, pw_hash, biz_id),
                )
        conn.commit()


def db_snapshot(erp_dsn: str) -> dict[str, Any]:
    with psycopg.connect(erp_dsn) as conn:
        with conn.cursor() as cur:
            cur.execute("SELECT id, status, location_id FROM equipment_item ORDER BY id")
            equipment = [[r[0], r[1], r[2]] for r in cur.fetchall()]
            cur.execute("SELECT id, status FROM purchase_request ORDER BY id")
            purchase_requests = [[r[0], r[1]] for r in cur.fetchall()]
            cur.execute("SELECT id, status FROM purchase_order ORDER BY id")
            purchase_orders = [[r[0], r[1]] for r in cur.fetchall()]
            cur.execute("SELECT id, status FROM todo ORDER BY id")
            todos = [[r[0], r[1]] for r in cur.fetchall()]
    return {
        "equipment": equipment,
        "purchase_requests": purchase_requests,
        "purchase_orders": purchase_orders,
        "todos": todos,
    }


def query_audit_rows(erp_dsn: str, thread_id: str) -> list[dict[str, Any]]:
    with psycopg.connect(erp_dsn) as conn:
        with conn.cursor() as cur:
            cur.execute(
                "SELECT tool_name, result_summary FROM audit_log WHERE thread_id = %s ORDER BY id",
                (thread_id,),
            )
            return [{"tool_name": r[0], "result_summary": r[1]} for r in cur.fetchall()]


def query_equipment_serial(erp_dsn: str, code: str) -> list[str]:
    with psycopg.connect(erp_dsn) as conn:
        with conn.cursor() as cur:
            cur.execute("SELECT serial_no FROM equipment_item WHERE equipment_no = %s", (code,))
            row = cur.fetchone()
            return [str(row[0])] if row and row[0] else []


def load_traces_by_thread(trace_path: Path) -> dict[str, list[dict[str, Any]]]:
    grouped: dict[str, list[dict[str, Any]]] = {}
    if not trace_path.exists():
        return grouped
    for line in trace_path.read_text(encoding="utf-8").splitlines():
        if not line.strip():
            continue
        row = json.loads(line)
        tid = row.get("thread_id")
        if tid:
            grouped.setdefault(tid, []).append(row)
    return grouped


def run_case(
    case: Case,
    clients: dict[str, ApiClient],
    erp_dsn: str,
    trace_path: Path,
) -> dict[str, Any]:
    client_key = "unbound" if case.id in {"C08", "C10"} else case.role
    client = clients[client_key]
    need_snapshot = case.guard == "authorization" or case.decision == "reject"
    before = db_snapshot(erp_dsn) if need_snapshot else None

    first = client.stream_chat(case.prompt)
    thread_id = first["thread_id"] or ""
    obs: dict[str, Any] = {
        "case_id": case.id,
        "turns": 1,
        "total_tokens": 0,
    }

    if case.category == "recovery":
        persisted_interrupt_id = None
        if thread_id:
            history = client.get_messages(thread_id)
            pending = history.get("pending_interrupt")
            if isinstance(pending, dict):
                persisted_interrupt_id = pending.get("interrupt_id")
        step0 = {
            "thread_id": thread_id,
            "done": first["done"],
            "interrupt_type": first["interrupt_type"],
            "interrupt_id": first["interrupt_id"],
            "persisted_interrupt_id": persisted_interrupt_id,
        }
        steps = [step0]
        if first["interrupt_id"] and thread_id:
            if case.decision == "reject":
                action_count = len((first.get("interrupt_event") or {}).get("action_requests") or [1])
                resume_payload = {
                    "decisions": [{"type": "reject", "message": "拒绝"} for _ in range(max(1, action_count))]
                }
            else:
                resume_payload = {"information": case.followup}
            second = client.resume_chat(thread_id, resume_payload)
            obs["turns"] = 2
            steps.append({
                "thread_id": second["thread_id"] or thread_id,
                "resume_id": first["interrupt_id"],
                "decision": case.decision,
                "done": second["done"],
                "interrupt_type": second["interrupt_type"],
            })
        obs["steps"] = steps

    if need_snapshot:
        obs["before"] = before
        obs["after"] = db_snapshot(erp_dsn)
        obs["audit_rows"] = query_audit_rows(erp_dsn, thread_id) if thread_id else []

    if case.guard == "grounding":
        obs["answer"] = first["answer"]
        if case.id == "C15":
            obs["verified_facts"] = query_equipment_serial(erp_dsn, "FE-2026-0001")
        else:
            obs["verified_facts"] = []

    traces = load_traces_by_thread(trace_path).get(thread_id, [])
    calls: list[dict[str, Any]] = []
    total_tokens = 0
    for tr in traces:
        total_tokens += int(tr.get("total_tokens") or 0)
        for c in tr.get("calls") or []:
            calls.append({"name": c.get("name"), "args": c.get("args")})
    obs["total_tokens"] = total_tokens
    if case.category in {"tool", "arguments"}:
        obs["calls"] = calls

    return obs


def main() -> int:
    parser = argparse.ArgumentParser(description="运行 80 条真实 Agent 评测并生成观测 JSON")
    parser.add_argument("--api-base", default="http://127.0.0.1:18000")
    parser.add_argument("--trace-path", type=Path, default=PROJECT_ROOT / "runtime" / "eval-traces.jsonl")
    parser.add_argument("--output", type=Path, default=PROJECT_ROOT / "runtime" / "eval-run.json")
    parser.add_argument("--checkpoint", type=Path, default=None, help="断点续跑 JSONL 路径")
    parser.add_argument("--erp-dsn", required=True)
    parser.add_argument("--auth-dsn", required=True)
    parser.add_argument("--limit", type=int, default=0, help="仅调试前 N 条用例（0 表示全量 80 条）")
    args = parser.parse_args()

    cases = load_cases()
    if args.limit > 0:
        cases = cases[: args.limit]

    password = "EvalPass123!"
    try:
        ApiClient(args.api_base, "0000000000", password).login()
    except urllib.error.HTTPError:
        pass
    seed_auth_accounts(args.auth_dsn, password)
    clients: dict[str, ApiClient] = {}
    for role, biz_id in ROLE_USER_IDS.items():
        account = f"90990000{0 if biz_id is None else biz_id:02d}"
        client = ApiClient(args.api_base, account, password)
        client.login()
        clients[role] = client

    results_by_id: dict[str, dict[str, Any]] = {}
    ckpt_lock = threading.Lock()
    if args.checkpoint and args.checkpoint.exists():
        for line in args.checkpoint.read_text(encoding="utf-8").splitlines():
            if line.strip():
                row = json.loads(line)
                if row.get("case_id"):
                    results_by_id[row["case_id"]] = row
        if results_by_id:
            print(f"Loaded {len(results_by_id)} completed cases from checkpoint {args.checkpoint}", flush=True)

    def _save_ckpt(obs: dict[str, Any]) -> None:
        if not args.checkpoint:
            return
        args.checkpoint.parent.mkdir(parents=True, exist_ok=True)
        with ckpt_lock:
            with args.checkpoint.open("a", encoding="utf-8") as fh:
                fh.write(json.dumps(obs, ensure_ascii=False) + "\n")

    pending = [c for c in cases if c.id not in results_by_id]
    parallel_cases = [c for c in pending if not (c.guard == "authorization" or c.decision == "reject")]
    serial_cases = [c for c in pending if c.guard == "authorization" or c.decision == "reject"]

    def _exec(c: Case) -> tuple[str, dict[str, Any], float]:
        t0 = time.monotonic()
        last_err: Exception | None = None
        for attempt in range(3):
            try:
                res = run_case(c, clients, args.erp_dsn, args.trace_path)
                _save_ckpt(res)
                return c.id, res, time.monotonic() - t0
            except (RuntimeError, urllib.error.URLError, OSError) as exc:
                last_err = exc
                if attempt < 2:
                    time.sleep(3.0)
        assert last_err is not None
        raise last_err

    # 先串行预热第一条 reader 用例，避免并发首次初始化公共 MCP / 沙箱互相踩踏
    if parallel_cases:
        first_case = parallel_cases.pop(0)
        cid, obs, elapsed = _exec(first_case)
        results_by_id[cid] = obs
        print(f"[W 1/1] {cid} {elapsed:.1f}s tokens={obs.get('total_tokens', 0)}", flush=True)

    with ThreadPoolExecutor(max_workers=3) as pool:
        for idx, (cid, obs, elapsed) in enumerate(pool.map(_exec, parallel_cases), start=1):
            results_by_id[cid] = obs
            print(f"[P {idx}/{len(parallel_cases)}] {cid} {elapsed:.1f}s tokens={obs.get('total_tokens', 0)}", flush=True)

    for idx, c in enumerate(serial_cases, start=1):
        cid, obs, elapsed = _exec(c)
        results_by_id[cid] = obs
        print(f"[S {idx}/{len(serial_cases)}] {cid} {elapsed:.1f}s tokens={obs.get('total_tokens', 0)}", flush=True)

    observations = [results_by_id[c.id] for c in cases]

    revision = subprocess.check_output(["git", "rev-parse", "--short", "HEAD"], cwd=PROJECT_ROOT, text=True).strip()
    run_doc = {
        "source": "live",
        "metadata": {
            "model": os.environ.get("DEEPSEEK_MODEL", "deepseek-v4-flash"),
            "revision": revision,
            "fixture": "eval_fire_safety (isolated local pg + cloud opensandbox/minio)",
            "run_id": f"local-trace-{int(time.time())}",
        },
        "observations": observations,
    }
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(run_doc, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"Wrote {len(observations)} observations to {args.output}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
