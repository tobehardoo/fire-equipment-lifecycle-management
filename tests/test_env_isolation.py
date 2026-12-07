"""验证 `.env` 隔离开关与离线测试环境默认值。"""

from __future__ import annotations

import os
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from agent.env import load_project_dotenv


class EnvIsolationTests(unittest.TestCase):
    def test_load_project_dotenv_skips_when_disabled(self) -> None:
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            (root / ".env").write_text("SAMPLE_ISOLATION_KEY=from_file\n", encoding="utf-8")
            with patch.dict(os.environ, {"PYTHON_DOTENV_DISABLED": "1"}, clear=False):
                os.environ.pop("SAMPLE_ISOLATION_KEY", None)
                self.assertFalse(load_project_dotenv(root))
                self.assertNotIn("SAMPLE_ISOLATION_KEY", os.environ)

    def test_load_project_dotenv_loads_when_enabled(self) -> None:
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            (root / ".env").write_text("SAMPLE_ISOLATION_KEY=from_file\n", encoding="utf-8")
            with patch.dict(os.environ, {"PYTHON_DOTENV_DISABLED": "0"}, clear=False):
                os.environ.pop("SAMPLE_ISOLATION_KEY", None)
                self.assertTrue(load_project_dotenv(root))
                self.assertEqual(os.environ.get("SAMPLE_ISOLATION_KEY"), "from_file")
                os.environ.pop("SAMPLE_ISOLATION_KEY", None)


if __name__ == "__main__":
    unittest.main()
