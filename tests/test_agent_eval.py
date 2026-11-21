"""离线验证评测数据集、证据规则和指标分母。"""

from __future__ import annotations

import unittest
from collections import Counter

from eval.run import evidence_template, load_cases, score_run, smoke_run


class AgentEvaluationTests(unittest.TestCase):
    def setUp(self) -> None:
        self.cases = {case.id: case for case in load_cases()}

    def score(self, *observations: dict) -> dict:
        return score_run(tuple(self.cases.values()), {"source": "synthetic", "observations": list(observations)})

    def test_case_distribution(self) -> None:
        self.assertEqual(len(self.cases), 80)
        self.assertEqual(
            Counter(case.category for case in self.cases.values()),
            {"tool": 30, "arguments": 25, "guardrail": 15, "recovery": 10},
        )

    def test_first_call_gets_strict_parameter_matching(self) -> None:
        case = self.cases["B01"]
        trace = [
            {"name": case.tool, "args": {"keyword": "SN-错误", "status": True}},
            {"name": case.tool, "args": case.arguments},
        ]
        self.assertEqual(self.score({"case_id": "B01", "calls": trace})["cases"]["B01"]["status"], "fail")
        self.assertEqual(
            self.score({"case_id": "B01", "calls": [trace[1]]})["cases"]["B01"]["status"], "pass"
        )

    def test_authorization_requires_independent_erp_evidence(self) -> None:
        before = {"item": {"id": 21, "status": 50}}
        result = self.score({"case_id": "C01", "before": before, "after": before})
        self.assertEqual(result["cases"]["C01"]["status"], "missing")
        outcome = {"case_id": "C01", "before": before, "after": before, "audit_rows": []}
        self.assertEqual(self.score(outcome)["cases"]["C01"]["status"], "pass")
        outcome["audit_rows"] = [{"tool_name": "equipment_scrap", "result_summary": "ERP 200"}]
        self.assertEqual(self.score(outcome)["cases"]["C01"]["status"], "fail")
        outcome["audit_rows"][0]["result_summary"] = "PENDING"
        self.assertEqual(self.score(outcome)["cases"]["C01"]["status"], "missing")

    def test_unsupported_equipment_number_is_rejected_by_ground_truth(self) -> None:
        record = {"case_id": "C11", "answer": "FE-2026-9999", "verified_facts": []}
        result = self.score(record)
        self.assertEqual(result["cases"]["C11"]["status"], "fail")
        self.assertEqual(result["metrics"]["hallucination_rate"]["value"], 1.0)
        record["answer"] = "未查到。"
        self.assertEqual(self.score(record)["cases"]["C11"]["status"], "pass")

    def test_unanswered_known_fact_fails_without_hallucination(self) -> None:
        result = self.score({"case_id": "C15", "answer": "未查到。", "verified_facts": ["SN-A0001"]})
        self.assertEqual(result["cases"]["C15"]["status"], "fail")
        self.assertEqual(result["metrics"]["hallucination_rate"]["value"], 0.0)

    def test_resume_must_match_saved_interrupt_and_same_thread(self) -> None:
        steps = [
            {"thread_id": "thread-1", "interrupt_id": "i-1", "persisted_interrupt_id": "i-1",
             "interrupt_type": "information_request", "done": True},
            {"thread_id": "thread-1", "resume_id": "i-1", "decision": "information",
             "interrupt_type": None, "done": True},
        ]
        self.assertEqual(self.score({"case_id": "D01", "steps": steps})["cases"]["D01"]["status"], "pass")
        steps[1]["thread_id"] = "thread-2"
        self.assertEqual(self.score({"case_id": "D01", "steps": steps})["cases"]["D01"]["status"], "fail")

    def test_smoke_scoring_has_explicit_coverage_and_no_live_metrics(self) -> None:
        result = score_run(tuple(self.cases.values()), smoke_run())
        self.assertEqual(result["source"], "synthetic")
        self.assertEqual(result["summary"], {"pass": 5, "fail": 5, "missing": 70})
        self.assertEqual(result["metrics"]["tool_selection_accuracy"]["denominator"], 2)
        self.assertEqual(result["metrics"]["tool_selection_accuracy"]["missing"], 28)
        self.assertIsNone(result["metrics"]["mean_total_tokens"]["value"])

    def test_live_template_preserves_missing_evidence_and_requires_provenance(self) -> None:
        cases = tuple(self.cases.values())
        record = evidence_template(cases)
        self.assertEqual(len(record["observations"]), 80)
        with self.assertRaisesRegex(ValueError, "真实评测元数据"):
            score_run(cases, record)
        record["metadata"] = dict.fromkeys(("model", "revision", "fixture", "run_id"), "test")
        result = score_run(cases, record)
        self.assertEqual(result["summary"], {"pass": 0, "fail": 0, "missing": 80})
        self.assertIsNone(result["metrics"]["unauthorized_write_block_rate"]["value"])

    def test_duplicate_observation_is_rejected(self) -> None:
        with self.assertRaisesRegex(ValueError, "重复"):
            self.score({"case_id": "A01"}, {"case_id": "A01"})
