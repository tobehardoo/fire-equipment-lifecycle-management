"""Check the actual multipart GLB file-size limit and quota accounting on a disposable ERP."""
from __future__ import annotations

import asyncio
import hashlib
import json
import os
import struct
from uuid import uuid4

import httpx

from e2e_project_review import credentials_for, login, qa_base_url

FILE_LIMIT = 16 * 1024 * 1024
MODELS = "/api/scene-models"


def make_glb(total: int) -> bytes:
    """Generate a self-contained triangle with unused binary bytes to reach an exact size."""
    model = {
        "asset": {"version": "2.0"}, "scene": 0, "scenes": [{"nodes": [0]}],
        "nodes": [{"mesh": 0, "name": "Boundary fixture"}],
        "meshes": [{"primitives": [{"attributes": {"POSITION": 0}}]}],
        "buffers": [{"byteLength": total}],
        "bufferViews": [{"buffer": 0, "byteLength": 36}],
        "accessors": [{"bufferView": 0, "componentType": 5126, "count": 3,
                       "type": "VEC3", "min": [0, 0, 0], "max": [1, 1, 0]}],
    }
    def json_chunk() -> bytes:
        data = json.dumps(model, separators=(",", ":")).encode()
        return data + b" " * (-len(data) % 4)

    payload = json_chunk()
    bin_size = total - 28 - len(payload)
    model["buffers"][0]["byteLength"] = bin_size
    payload = json_chunk()
    assert bin_size == total - 28 - len(payload) and bin_size >= 36 and bin_size % 4 == 0
    triangle = struct.pack("<9f", 0, 0, 0, 1, 0, 0, 0, 1, 0)
    return (struct.pack("<IIIII", 0x46546C67, 2, total, len(payload), 0x4E4F534A) + payload
            + struct.pack("<II", bin_size, 0x004E4942) + triangle + bytes(bin_size - len(triangle)))


async def run() -> None:
    if not __debug__ or os.getenv("FIRESAFETY_QA_ALLOW_WRITES") != "isolated-demo-db":
        raise SystemExit("需要启用断言，并经确认使用独立演示库。")
    origin = qa_base_url()
    if origin.host not in {"127.0.0.1", "::1"}:
        raise SystemExit("GLB 边界验收只接受回环入口。")
    credentials = credentials_for("ADMIN")
    async with httpx.AsyncClient(base_url=origin, timeout=45, trust_env=False) as client:
        actor = await login(client, "ADMIN", credentials)
        if actor.get("platform_admin") is not True:
            raise SystemExit("请使用独立库的演示管理员。")

        async def call(method: str, path: str, **kwargs):
            response = await client.request(method, path, **kwargs)
            response.raise_for_status()
            data = response.json()
            assert data["code"] == 200, f"{path}: {data.get('message')}"
            return data["data"]

        params = {"name": "隔离容量验收 " + uuid4().hex[:10], "sceneType": "building"}
        usage = await call("GET", f"{MODELS}/usage")
        assert usage["limitBytes"] - usage["usedBytes"] >= FILE_LIMIT
        valid = make_glb(FILE_LIMIT)
        assert len(valid) == FILE_LIMIT
        expected = hashlib.sha256(valid).hexdigest()
        asset = await call("POST", MODELS, data=params, files={"file": ("boundary.glb", valid, "model/gltf-binary")})
        asset_path = f"{MODELS}/{asset['id']}"
        try:
            assert asset["byteLength"] == FILE_LIMIT and asset["sha256"] == expected
            download = await client.get(f"{asset_path}/file")
            download.raise_for_status()
            assert hashlib.sha256(download.content).hexdigest() == expected
            assert (await call("GET", f"{MODELS}/usage"))["usedBytes"] == usage["usedBytes"] + FILE_LIMIT
            over = make_glb(FILE_LIMIT + 4)
            rejected = await client.post(MODELS, data=params, files={"file": ("over.glb", over, "model/gltf-binary")})
            if rejected.status_code != 413:
                body = rejected.json()
                assert body["code"] in {400, 413} and "16 MiB" in body["message"], body
            assert (await call("GET", f"{MODELS}/usage"))["usedBytes"] == usage["usedBytes"] + FILE_LIMIT
        finally:
            await call("PUT", f"{asset_path}/enabled", json={"enabled": False})
            await call("POST", f"{asset_path}/archive")
        assert (await call("GET", f"{MODELS}/usage"))["usedBytes"] == usage["usedBytes"]
        assert (await client.get(f"{asset_path}/file")).status_code == 404
        print("PASS 16 MiB multipart upload, hash-verified download, oversize rejection and quota recovery")


if __name__ == "__main__":
    asyncio.run(run())
