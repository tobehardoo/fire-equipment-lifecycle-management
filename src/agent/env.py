"""项目环境文件加载工具。"""

from __future__ import annotations

import os
from pathlib import Path

from dotenv import load_dotenv

_FALSY_OR_DISABLED = {"1", "true", "yes", "on"}


def load_project_dotenv(project_root: Path, *, override: bool = False) -> bool:
    """加载项目根目录的 `.env`；设置 `PYTHON_DOTENV_DISABLED` 时跳过加载。"""
    if os.getenv("PYTHON_DOTENV_DISABLED", "").strip().lower() in _FALSY_OR_DISABLED:
        return False
    return bool(load_dotenv(project_root / ".env", override=override))
