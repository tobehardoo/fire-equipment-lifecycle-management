"""检验报告草稿必须授权、能溯源且不产生业务写入。"""

from __future__ import annotations

import unittest
from io import BytesIO
from unittest.mock import AsyncMock, patch

from fastapi.testclient import TestClient
from pypdf import PdfWriter
from pypdf.generic import DecodedStreamObject, DictionaryObject, NameObject

from agent.schema import AuthResponse
from api.auth import get_current_user
from api.chat import app


class InspectionDraftTests(unittest.TestCase):
    url = "/analysis/inspection-draft"
    report = "器材编号 FE-2026-0042\n巡检结论：异常\n压力表指针处于红区。"

    def setUp(self) -> None:
        self.client = TestClient(app)
        self.addCleanup(self.client.close)
        self.addCleanup(app.dependency_overrides.pop, get_current_user, None)

    def allow(self, role: str, *, permitted: bool | None = None) -> None:
        app.dependency_overrides[get_current_user] = lambda: AuthResponse(
            user_id="user", username="123456", business_user_id=42, role=role,
        )
        allowed = (role in {"admin", "inspector"}) if permitted is None else permitted
        patcher = patch("api.inspection_drafts.has_business_permission", new=AsyncMock(return_value=allowed))
        patcher.start()
        self.addCleanup(patcher.stop)

    def upload(self, content: str | bytes, media_type: str = "text/plain"):
        return self.client.post(
            self.url, params={"equipment_no": "FE-2026-0042"},
            content=content.encode("utf-8") if isinstance(content, str) else content,
            headers={"Content-Type": media_type},
        )

    def test_upload_requires_login_and_inspection_role(self) -> None:
        self.assertEqual(self.upload(self.report).status_code, 401)
        self.allow("purchaser")
        self.assertEqual(self.upload(self.report).status_code, 403)
        # ADR 0015：即使旧字段仍是 inspector，撤销实时权限后也必须拒绝。
        self.allow("inspector", permitted=False)
        self.assertEqual(self.upload(self.report).status_code, 403)

    def test_verified_fields_are_returned_as_editable_draft(self) -> None:
        self.allow("inspector")
        with patch("api.inspection_drafts.extract_with_model", new_callable=AsyncMock) as model:
            from api.inspection_drafts import ModelDraft

            model.return_value = ModelDraft(
                equipment_no="FE-2026-0042", result=2, anomaly_desc="压力表指针处于红区。",
                evidence="巡检结论：异常\n压力表指针处于红区。",
            )
            response = self.upload(self.report)
            model.assert_awaited_once()
        self.assertEqual(response.status_code, 200)
        self.assertEqual(response.json()["result"], 2)
        self.assertIn("压力表", response.json()["evidence"])

    def test_mismatched_item_or_invented_evidence_keeps_draft_empty(self) -> None:
        self.allow("inspector")
        with patch("api.inspection_drafts.extract_with_model", new_callable=AsyncMock) as model:
            from api.inspection_drafts import ModelDraft

            model.return_value = ModelDraft(
                equipment_no="FE-2026-0111", result=1, evidence="巡检结论：正常",
            )
            response = self.upload(self.report)
        self.assertEqual(response.status_code, 200)
        self.assertIsNone(response.json()["result"])

    def test_model_conclusion_must_agree_with_report_heading(self) -> None:
        self.allow("inspector")
        with patch("api.inspection_drafts.extract_with_model", new_callable=AsyncMock) as model:
            from api.inspection_drafts import ModelDraft

            model.return_value = ModelDraft(
                equipment_no="FE-2026-0042", result=1, evidence="巡检结论：异常",
            )
            response = self.upload(self.report)
        self.assertEqual(response.status_code, 200)
        self.assertIsNone(response.json()["result"])

    def test_conflicting_conclusions_are_not_prefilled(self) -> None:
        self.allow("inspector")
        with patch("api.inspection_drafts.extract_with_model", new_callable=AsyncMock) as model:
            from api.inspection_drafts import ModelDraft

            model.return_value = ModelDraft(
                equipment_no="FE-2026-0042", result=1, evidence="巡检结论：正常",
            )
            response = self.upload(self.report + "\n巡检结论：正常")
        self.assertIsNone(response.json()["result"])

    def test_pdf_text_layer_is_extracted(self) -> None:
        self.allow("inspector")
        writer = PdfWriter()
        page = writer.add_blank_page(width=300, height=300)
        font = DictionaryObject({
            NameObject("/Type"): NameObject("/Font"), NameObject("/Subtype"): NameObject("/Type1"),
            NameObject("/BaseFont"): NameObject("/Helvetica"),
        })
        page[NameObject("/Resources")] = DictionaryObject({
            NameObject("/Font"): DictionaryObject({NameObject("/F1"): font}),
        })
        stream = DecodedStreamObject()
        stream.set_data(b"BT /F1 12 Tf (FE-2026-0042) Tj ET")
        page[NameObject("/Contents")] = stream
        buffer = BytesIO()
        writer.write(buffer)
        with patch("api.inspection_drafts.extract_with_model", new_callable=AsyncMock) as model:
            from api.inspection_drafts import ModelDraft

            model.return_value = ModelDraft()
            response = self.upload(buffer.getvalue(), "application/pdf")
            model.assert_awaited_once_with("FE-2026-0042")
        self.assertEqual(response.status_code, 200)
        self.assertIsNone(response.json()["result"])

    def test_rejects_oversized_and_invalid_documents(self) -> None:
        self.allow("admin")
        self.assertEqual(self.upload(b"x" * (2 * 1024 * 1024 + 1)).status_code, 413)
        self.assertEqual(self.upload(b"not a pdf", "application/pdf").status_code, 422)
        self.assertEqual(self.upload(b"some file", "image/png").status_code, 415)
