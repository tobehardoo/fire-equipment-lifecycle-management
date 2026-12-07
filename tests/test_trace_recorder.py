import json
import os
import tempfile
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import patch

from agent.trace_recorder import LocalTraceSession


class TraceRecorderTest(unittest.TestCase):
    def test_disabled_when_env_unset(self) -> None:
        with patch.dict(os.environ, {}, clear=False):
            os.environ.pop("MYAGENT_LOCAL_TRACE_PATH", None)
            session = LocalTraceSession("t-disabled")
            self.assertFalse(session.enabled)
            session.flush_turn(answer="ok", interrupts=[])

    def test_records_chunked_args_results_tokens_and_interrupts(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            trace_file = Path(tmp) / "traces.jsonl"
            with patch.dict(os.environ, {"MYAGENT_LOCAL_TRACE_PATH": str(trace_file)}):
                session = LocalTraceSession("t-1")
                self.assertTrue(session.enabled)
                session.observe_tool_chunk(
                    source="subagent:erp",
                    tool_call_id="c1",
                    tool_name="equipment_search",
                    args='{"keyword":',
                    serialize_args=lambda v: v,
                )
                session.observe_tool_chunk(
                    source="subagent:erp",
                    tool_call_id="c1",
                    tool_name=None,
                    args='"SN-A0002"}',
                    serialize_args=lambda v: v,
                )
                session.observe_tool_result(
                    source="subagent:erp",
                    tool_call_id="c1",
                    tool_name="equipment_search",
                    status="done",
                    content="ok",
                )
                session.observe_token(SimpleNamespace(usage_metadata={"total_tokens": 50}), "m1")
                session.observe_token(SimpleNamespace(usage_metadata={"total_tokens": 120}), "m1")
                session.observe_token(SimpleNamespace(usage_metadata={"input_tokens": 10, "output_tokens": 20}), "m2")
                session.flush_turn(answer="done", interrupts=[{"type": "hitl_approval", "interrupt_id": "i1"}])

            lines = trace_file.read_text(encoding="utf-8").strip().splitlines()
            self.assertEqual(len(lines), 1)
            row = json.loads(lines[0])
            self.assertEqual(row["thread_id"], "t-1")
            self.assertEqual(row["total_tokens"], 150)
            self.assertEqual(row["calls"][0]["name"], "equipment_search")
            self.assertEqual(row["calls"][0]["args"], {"keyword": "SN-A0002"})
            self.assertEqual(row["calls"][0]["source"], "subagent:erp")
            self.assertEqual(row["interrupts"][0]["interrupt_id"], "i1")
