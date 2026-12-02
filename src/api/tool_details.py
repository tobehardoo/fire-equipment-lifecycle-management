"""对工具诊断信息进行与展示模式无关的凭据遮罩。"""

from __future__ import annotations

import json
import re
from typing import Any


_MASK = "[已遮罩]"
_SECRET_FIELDS = (
    "password", "passwd", "secret", "secretkey", "privatekey", "apikey", "token",
    "authorization", "cookie", "credentials",
)
_CREDENTIAL = re.compile(r"(?i)\b(?:Bearer\s+[^\s,\"']+|(?:sk|ms)-[A-Za-z0-9_-]{12,})")
_PEM = re.compile(r"-----BEGIN [A-Z ]*PRIVATE KEY-----.*?-----END [A-Z ]*PRIVATE KEY-----", re.DOTALL)
_PRIVATE_MCP_URL = re.compile(r"(?i)\bhttps://mcp\.api-inference\.modelscope\.net(?::443)?/[^\s\"'<>]+")
_LABELLED = re.compile(
    r"(?i)([\"']?[\w-]*(?:password|passwd|api[_-]?key|token|secret|authorization|cookie)[\"']?"
    r"\s*[:=]\s*)(\"[^\"\r\n]*\"|'[^'\r\n]*'|[^\s,;}]+)"
)


def _mask_text(text: str) -> str:
    text = _PEM.sub(_MASK, text)
    text = _PRIVATE_MCP_URL.sub(_MASK, text)
    text = _CREDENTIAL.sub(_MASK, text)
    return _LABELLED.sub(lambda match: match[1] + _MASK, text)


def _mask_payload(value: Any) -> Any:
    if isinstance(value, dict):
        return {
            key: _MASK if re.sub(r"[^a-z0-9]", "", str(key).lower()).endswith(_SECRET_FIELDS) else _mask_payload(item)
            for key, item in value.items()
        }
    if isinstance(value, (list, tuple)):
        return [_mask_payload(item) for item in value]
    return _mask_text(value) if isinstance(value, str) else value


def redact_tool_detail(value: Any) -> str:
    """保留便于阅读的文本或 JSON，隐藏敏感键和常见凭据格式。"""
    if isinstance(value, str):
        try:
            parsed = json.loads(value)
        except ValueError:
            return _mask_text(value)
        masked = _mask_payload(parsed)
        return value if masked == parsed else json.dumps(masked, ensure_ascii=False)
    return str(_mask_payload(value))
