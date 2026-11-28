"""Short-lived, read-only grants for remote ERP analysis jobs."""

from __future__ import annotations

import hashlib
import hmac
import os
import re
import time

_TTL_SECONDS = 1800
_CLOCK_SKEW_SECONDS = 30
_GRANT_PATTERN = re.compile(r"([a-f0-9]{64})\.(\d{1,12})\.([a-f0-9]{64})")


def erp_mcp_token() -> str | None:
    return os.getenv("FIRESAFETY_LAUNCH_MCP_TOKEN") or os.getenv("FIRESAFETY_MCP_TOKEN")


def _signature(key: str, payload: str) -> str:
    return hmac.new(key.encode("utf-8"), f"erp-read-v1:{payload}".encode("ascii"), hashlib.sha256).hexdigest()


def issue_read_grant(session_token: str) -> str | None:
    key = erp_mcp_token()
    if not key or not session_token:
        return None
    session_hash = hashlib.sha256(session_token.encode("utf-8")).hexdigest()
    payload = f"{session_hash}.{int(time.time()) + _TTL_SECONDS}"
    return f"{payload}.{_signature(key, payload)}"


def verify_read_grant(grant: str) -> str | None:
    key = erp_mcp_token()
    match = _GRANT_PATTERN.fullmatch(grant) if key else None
    if key is None or match is None:
        return None
    session_hash, expires, signature = match.groups()
    now = int(time.time())
    if not now < int(expires) <= now + _TTL_SECONDS + _CLOCK_SKEW_SECONDS:
        return None
    if not hmac.compare_digest(signature, _signature(key, f"{session_hash}.{expires}")):
        return None
    return session_hash
