"""跨进程读取 Agent 接入配置。仅 API 服务更新配置，运行中的图持有快照。"""

from __future__ import annotations

import json
import os
import re
import tempfile
from dataclasses import dataclass, field, replace
from pathlib import Path
from threading import Lock
from typing import Literal
from urllib.parse import urlsplit

from pydantic import BaseModel, ConfigDict, Field, SecretStr, field_validator


ConnectionService = Literal["deepseek", "search", "chart"]
MODELSCOPE_MCP_HOST = "mcp.api-inference.modelscope.net"
SETTINGS_PATH = Path(__file__).resolve().parents[2] / "runtime" / "agent-connection-settings.json"
_write_lock = Lock()


@dataclass(frozen=True, slots=True)
class AgentConnectionSettings:
    """每次执行独立持有的配置快照。"""

    deepseek_model: str
    deepseek_base_url: str
    deepseek_key: str = field(repr=False)
    search_url: str = field(repr=False)
    chart_url: str = field(repr=False)
    modelscope_token: str = field(repr=False)


class ModelPatch(BaseModel):
    model_config = ConfigDict(extra="forbid")

    model: str | None = Field(default=None, max_length=120)
    base_url: str | None = Field(default=None, max_length=2048)
    key: SecretStr | None = Field(default=None, max_length=1024)

    @field_validator("model")
    @classmethod
    def _validate_model(cls, value: str | None) -> str | None:
        if value is None:
            return None
        value = value.strip()
        if not re.fullmatch(r"[A-Za-z0-9._-]+", value):
            raise ValueError("模型名称无效")
        return value

    @field_validator("base_url")
    @classmethod
    def _validate_base_url(cls, value: str | None) -> str | None:
        return _validate_endpoint_url(value, allow_plain_local=True, label="模型接口地址")


def _validate_endpoint_url(value: str | None, *, allow_plain_local: bool, label: str) -> str | None:
    if value is None or not value.strip():
        return value
    value = value.strip()
    url = urlsplit(value)
    if (
        any(character.isspace() or ord(character) < 32 for character in value)
        or url.scheme not in {"https", "http"}
        or not url.hostname
        or url.username is not None
        or url.password is not None
        or url.fragment
    ):
        raise ValueError(f"{label}无效")
    if url.scheme == "http" and (not allow_plain_local or url.hostname not in {"localhost", "127.0.0.1", "::1"}):
        raise ValueError(f"远程{label}必须使用 HTTPS")
    return value


class McpPatch(BaseModel):
    model_config = ConfigDict(extra="forbid")

    url: str | None = Field(default=None, max_length=2048)
    token: SecretStr | None = Field(default=None, max_length=1024)

    @field_validator("url")
    @classmethod
    def _validate_url(cls, value: str | None) -> str | None:
        if value is None or not value.strip():
            return value
        value = value.strip()
        url = urlsplit(value)
        if (
            any(character.isspace() or ord(character) < 32 for character in value)
            or url.scheme not in {"https", "http"}
            or not url.hostname
            or url.username is not None
            or url.password is not None
            or url.fragment
        ):
            raise ValueError("MCP 地址无效")
        # 明文连接保留给本机图表服务。
        if url.scheme == "http" and url.hostname not in {"localhost", "127.0.0.1", "::1"}:
            raise ValueError("远程 MCP 地址必须使用 HTTPS")
        return value


class AgentSettingsPatch(BaseModel):
    model_config = ConfigDict(extra="forbid")

    deepseek: ModelPatch | None = None
    search: McpPatch | None = None
    chart: McpPatch | None = None


def _fallback_url(prefix: str) -> str:
    url = os.getenv(f"{prefix}_URL", "").strip()
    service_id = os.getenv(f"{prefix}_TOKEN", "").strip()
    return url or (f"https://{MODELSCOPE_MCP_HOST}/{service_id}/mcp" if service_id else "")


def environment_settings() -> AgentConnectionSettings:
    """既有部署环境变量继续作为缺省配置。"""
    return AgentConnectionSettings(
        deepseek_model=os.getenv("DEEPSEEK_MODEL", "").strip() or "deepseek-v4-flash",
        deepseek_base_url=os.getenv("DEEPSEEK_BASE_URL", "").strip() or "https://api.deepseek.com",
        deepseek_key=os.getenv("DEEPSEEK_API_KEY", "").strip(),
        search_url=_fallback_url("MODELSCOPE_BING_SEARCH_MCP"),
        chart_url=_fallback_url("MODELSCOPE_CHARTS_MCP"),
        modelscope_token=os.getenv("MODELSCOPE_MCP_ACCESS_TOKEN", "").strip(),
    )


def _read_overrides() -> dict[str, str]:
    try:
        with SETTINGS_PATH.open(encoding="utf-8") as file:
            values = json.load(file)
    except FileNotFoundError:
        return {}
    except (OSError, ValueError):
        raise RuntimeError("无法读取 Agent 连接设置") from None
    fields = {"deepseek_key", "deepseek_model", "deepseek_base_url", "search_url", "chart_url", "modelscope_token"}
    if not isinstance(values, dict) or not all(
        key in fields and isinstance(value, str) for key, value in values.items()
    ):
        raise RuntimeError("Agent 连接设置的格式无效")
    return values


def _changes(patch: AgentSettingsPatch) -> dict[str, str]:
    values: dict[str, str] = {}
    if patch.deepseek is not None:
        if patch.deepseek.model is not None:
            values["deepseek_model"] = patch.deepseek.model
        if patch.deepseek.base_url is not None and patch.deepseek.base_url.strip():
            values["deepseek_base_url"] = patch.deepseek.base_url.strip()
        if patch.deepseek.key and (key := patch.deepseek.key.get_secret_value().strip()):
            values["deepseek_key"] = key

    tokens: set[str] = set()
    for name, service in (("search", patch.search), ("chart", patch.chart)):
        if service is None:
            continue
        if service.url is not None:
            values[f"{name}_url"] = service.url.strip()
        if service.token and (token := service.token.get_secret_value().strip()):
            tokens.add(token)
    if len(tokens) > 1:
        raise ValueError("搜索与图表共用同一个魔搭令牌")
    if tokens:
        values["modelscope_token"] = tokens.pop()
    return values


def _resolve(overrides: dict[str, str]) -> AgentConnectionSettings:
    return replace(environment_settings(), **{key: value for key, value in overrides.items() if value})


def read_agent_settings(patch: AgentSettingsPatch | None = None) -> AgentConnectionSettings:
    values = _read_overrides()
    if patch is not None:
        values.update(_changes(patch))
    return _resolve(values)


def update_agent_settings(patch: AgentSettingsPatch) -> AgentConnectionSettings:
    changes = _changes(patch)
    # 单 worker 的 API 是唯一写入方。替换同一文件使其他进程只能读到完整快照。
    with _write_lock:
        values = _read_overrides() | changes
        if changes:
            temp_path = None
            try:
                SETTINGS_PATH.parent.mkdir(parents=True, exist_ok=True)
                with tempfile.NamedTemporaryFile(
                    mode="w", encoding="utf-8", dir=SETTINGS_PATH.parent, delete=False,
                ) as temp_file:
                    temp_path = Path(temp_file.name)
                    json.dump({key: value for key, value in values.items() if value}, temp_file)
                    temp_file.flush()
                    os.fsync(temp_file.fileno())
                os.replace(temp_path, SETTINGS_PATH)
            except OSError:
                raise RuntimeError("无法保存 Agent 连接设置") from None
            finally:
                if temp_path is not None:
                    temp_path.unlink(missing_ok=True)
        return _resolve(values)
