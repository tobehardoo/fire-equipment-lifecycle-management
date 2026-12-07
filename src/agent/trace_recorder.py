"""本地 JSONL Trace 收集器（当设置 MYAGENT_LOCAL_TRACE_PATH 时启用）。"""

from __future__ import annotations

import json
import os
import threading
import time
from pathlib import Path
from typing import Any

_WRITE_LOCK = threading.Lock()


def trace_output_path() -> Path | None:
    raw = os.environ.get("MYAGENT_LOCAL_TRACE_PATH", "").strip()
    return Path(raw) if raw else None


class LocalTraceSession:
    """在单次流式回合内收集主图与子图工具调用、Token 用量与中断。"""

    def __init__(self, thread_id: str) -> None:
        self.path = trace_output_path()
        self.enabled = self.path is not None
        self.thread_id = thread_id
        self._call_order: list[str] = []
        self._calls: dict[str, dict[str, Any]] = {}
        self._arg_fragments: dict[str, str] = {}
        self._results: list[dict[str, Any]] = []
        self._tokens_by_msg: dict[str, int] = {}

    def observe_tool_chunk(
        self,
        *,
        source: str,
        tool_call_id: str,
        tool_name: str | None,
        args: Any,
        serialize_args: Any,
    ) -> None:
        if not self.enabled:
            return
        if tool_call_id not in self._calls:
            if not tool_name:
                return
            self._call_order.append(tool_call_id)
            self._calls[tool_call_id] = {
                "tool_call_id": tool_call_id,
                "name": tool_name,
                "source": source,
                "args": None,
            }
        elif tool_name and not self._calls[tool_call_id]["name"]:
            self._calls[tool_call_id]["name"] = tool_name

        if args is not None and args != "":
            if isinstance(args, dict):
                # 完整 dict 参数（非增量分片）直接合并或覆盖
                existing = self._calls[tool_call_id]["args"]
                if isinstance(existing, dict):
                    existing.update(args)
                else:
                    self._calls[tool_call_id]["args"] = dict(args)
            else:
                fragment = self._arg_fragments.get(tool_call_id, "") + serialize_args(args)
                self._arg_fragments[tool_call_id] = fragment
                try:
                    parsed = json.loads(fragment)
                except ValueError:
                    return
                if isinstance(parsed, (dict, list)):
                    self._calls[tool_call_id]["args"] = parsed

    def observe_tool_result(
        self,
        *,
        source: str,
        tool_call_id: str,
        tool_name: str,
        status: str,
        content: str,
    ) -> None:
        if not self.enabled:
            return
        self._results.append({
            "tool_call_id": tool_call_id,
            "name": tool_name,
            "source": source,
            "status": status,
            "content": content[:2000],
        })

    def observe_token(self, token: Any, message_id: str) -> None:
        if not self.enabled:
            return
        usage = getattr(token, "usage_metadata", None)
        if not isinstance(usage, dict):
            resp_meta = getattr(token, "response_metadata", None)
            if isinstance(resp_meta, dict):
                usage = resp_meta.get("token_usage")
        if not isinstance(usage, dict):
            return
        total = usage.get("total_tokens")
        if total is None:
            inp = usage.get("input_tokens") or usage.get("prompt_tokens") or 0
            out = usage.get("output_tokens") or usage.get("completion_tokens") or 0
            total = int(inp) + int(out)
        try:
            total_int = int(total)
        except (TypeError, ValueError):
            return
        if total_int > self._tokens_by_msg.get(message_id, 0):
            self._tokens_by_msg[message_id] = total_int

    def flush_turn(self, *, answer: str, interrupts: list[dict[str, Any]]) -> None:
        if not self.enabled or self.path is None:
            return
        calls = []
        for cid in self._call_order:
            entry = dict(self._calls[cid])
            if entry["args"] is None and cid in self._arg_fragments:
                try:
                    entry["args"] = json.loads(self._arg_fragments[cid])
                except ValueError:
                    entry["args"] = {"_raw": self._arg_fragments[cid]}
            if entry["args"] is None:
                entry["args"] = {}
            calls.append(entry)

        record = {
            "ts": time.time(),
            "thread_id": self.thread_id,
            "calls": calls,
            "tool_results": self._results,
            "total_tokens": sum(self._tokens_by_msg.values()),
            "interrupts": interrupts,
            "answer": answer,
        }
        self.path.parent.mkdir(parents=True, exist_ok=True)
        line = json.dumps(record, ensure_ascii=False) + "\n"
        with _WRITE_LOCK:
            with self.path.open("a", encoding="utf-8") as fh:
                fh.write(line)
