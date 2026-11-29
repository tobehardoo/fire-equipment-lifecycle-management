"""设施 Agent 对照评测的事实、证据与缺测边界。"""

import unittest

from eval.facility_compare import Answer, Measurement, compare


class FacilityComparisonTest(unittest.TestCase):
    def test_records_omissions_unsupported_citations_and_missing_observations(self) -> None:
        expected = {"F1": Answer(("AREA:1:AFFECTED", "CASE:3:PENDING"), ("impact:2",), False),
                    "F2": Answer((), (), True)}
        manual = {"F1": Measurement(Answer(("AREA:1:AFFECTED",), ("impact:2", "event:78"), False), 3050)}
        report = compare(expected, manual)
        self.assertEqual(report["measured"], 1)
        self.assertEqual(report["missing"], ["F2"])
        self.assertEqual(report["omittedFacts"], 1)
        self.assertEqual(report["referencePrecision"], 0.5)
        self.assertEqual(report["medianMilliseconds"], 3050)

    def test_no_evidence_case_needs_explicit_insufficiency(self) -> None:
        truth = {"F3": Answer((), (), True)}
        self.assertEqual(compare(truth, {"F3": Measurement(Answer((), (), False), 4)})["exactAnswers"], 0)
        self.assertEqual(compare(truth, {"F3": Measurement(Answer((), (), True), 6)})["exactAnswers"], 1)
