"""生成用于三维场景编排与大屏展示的自包含 glTF 2.0 (.glb) 建筑与楼层模型。"""

from __future__ import annotations

import json
import struct
from dataclasses import dataclass
from pathlib import Path


@dataclass(frozen=True)
class BoxSpec:
    name: str
    center: tuple[float, float, float]
    size: tuple[float, float, float]
    color: tuple[float, float, float, float]


# 6 faces * 4 vertices = 24 vertices, 12 triangles = 36 indices
_FACE_NORMALS = (
    (0.0, 0.0, 1.0),   # +Z
    (0.0, 0.0, -1.0),  # -Z
    (1.0, 0.0, 0.0),   # +X
    (-1.0, 0.0, 0.0),  # -X
    (0.0, 1.0, 0.0),   # +Y
    (0.0, -1.0, 0.0),  # -Y
)
_FACE_CORNERS = (
    ((-0.5, -0.5, 0.5), (0.5, -0.5, 0.5), (0.5, 0.5, 0.5), (-0.5, 0.5, 0.5)),
    ((0.5, -0.5, -0.5), (-0.5, -0.5, -0.5), (-0.5, 0.5, -0.5), (0.5, 0.5, -0.5)),
    ((0.5, -0.5, 0.5), (0.5, -0.5, -0.5), (0.5, 0.5, -0.5), (0.5, 0.5, 0.5)),
    ((-0.5, -0.5, -0.5), (-0.5, -0.5, 0.5), (-0.5, 0.5, 0.5), (-0.5, 0.5, -0.5)),
    ((-0.5, 0.5, 0.5), (0.5, 0.5, 0.5), (0.5, 0.5, -0.5), (-0.5, 0.5, -0.5)),
    ((-0.5, -0.5, -0.5), (0.5, -0.5, -0.5), (0.5, -0.5, 0.5), (-0.5, -0.5, 0.5)),
)


def _pad4(data: bytes, fill: bytes = b"\x00") -> bytes:
    rem = len(data) % 4
    return data if rem == 0 else data + fill * (4 - rem)


def build_glb(boxes: list[BoxSpec]) -> bytes:
    bin_buf = bytearray()
    buffer_views: list[dict] = []
    accessors: list[dict] = []
    materials: list[dict] = []
    meshes: list[dict] = []
    nodes: list[dict] = []

    for idx, box in enumerate(boxes):
        cx, cy, cz = box.center
        sx, sy, sz = box.size

        positions: list[float] = []
        normals: list[float] = []
        indices: list[int] = []
        min_pos = [float("inf"), float("inf"), float("inf")]
        max_pos = [float("-inf"), float("-inf"), float("-inf")]

        for face_idx, corners in enumerate(_FACE_CORNERS):
            nx, ny, nz = _FACE_NORMALS[face_idx]
            base = face_idx * 4
            for lx, ly, lz in corners:
                px = cx + lx * sx
                py = cy + ly * sy
                pz = cz + lz * sz
                positions.extend((px, py, pz))
                normals.extend((nx, ny, nz))
                min_pos[0] = min(min_pos[0], px)
                min_pos[1] = min(min_pos[1], py)
                min_pos[2] = min(min_pos[2], pz)
                max_pos[0] = max(max_pos[0], px)
                max_pos[1] = max(max_pos[1], py)
                max_pos[2] = max(max_pos[2], pz)
            indices.extend((base, base + 1, base + 2, base, base + 2, base + 3))

        pos_bytes = struct.pack(f"<{len(positions)}f", *positions)
        norm_bytes = struct.pack(f"<{len(normals)}f", *normals)
        idx_bytes = struct.pack(f"<{len(indices)}H", *indices)

        pos_offset = len(bin_buf)
        bin_buf.extend(_pad4(pos_bytes))
        pos_view = len(buffer_views)
        buffer_views.append({"buffer": 0, "byteOffset": pos_offset, "byteLength": len(pos_bytes), "target": 34962})
        pos_acc = len(accessors)
        accessors.append({
            "bufferView": pos_view, "componentType": 5126, "count": 24, "type": "VEC3",
            "min": min_pos, "max": max_pos,
        })

        norm_offset = len(bin_buf)
        bin_buf.extend(_pad4(norm_bytes))
        norm_view = len(buffer_views)
        buffer_views.append({"buffer": 0, "byteOffset": norm_offset, "byteLength": len(norm_bytes), "target": 34962})
        norm_acc = len(accessors)
        accessors.append({"bufferView": norm_view, "componentType": 5126, "count": 24, "type": "VEC3"})

        idx_offset = len(bin_buf)
        bin_buf.extend(_pad4(idx_bytes))
        idx_view = len(buffer_views)
        buffer_views.append({"buffer": 0, "byteOffset": idx_offset, "byteLength": len(idx_bytes), "target": 34963})
        idx_acc = len(accessors)
        accessors.append({"bufferView": idx_view, "componentType": 5123, "count": 36, "type": "SCALAR"})

        materials.append({
            "name": f"mat_{box.name}",
            "pbrMetallicRoughness": {
                "baseColorFactor": list(box.color),
                "metallicFactor": 0.15,
                "roughnessFactor": 0.72,
            },
        })
        meshes.append({
            "name": box.name,
            "primitives": [{
                "attributes": {"POSITION": pos_acc, "NORMAL": norm_acc},
                "indices": idx_acc,
                "material": idx,
            }],
        })
        nodes.append({"name": box.name, "mesh": idx})

    gltf = {
        "asset": {"version": "2.0", "generator": "fire-equipment-lifecycle-glb-generator"},
        "scene": 0,
        "scenes": [{"nodes": list(range(len(nodes)))}],
        "nodes": nodes,
        "meshes": meshes,
        "materials": materials,
        "accessors": accessors,
        "bufferViews": buffer_views,
        "buffers": [{"byteLength": len(bin_buf)}],
    }
    json_bytes = _pad4(json.dumps(gltf, separators=(",", ":"), ensure_ascii=False).encode("utf-8"), b" ")
    bin_padded = _pad4(bytes(bin_buf), b"\x00")
    total_len = 12 + 8 + len(json_bytes) + 8 + len(bin_padded)
    header = struct.pack("<III", 0x46546C67, 2, total_len)
    json_chunk = struct.pack("<II", len(json_bytes), 0x4E4F534A) + json_bytes
    bin_chunk = struct.pack("<II", len(bin_padded), 0x004E4942) + bin_padded
    return header + json_chunk + bin_chunk


def main() -> None:
    out_dir = Path("runtime/models")
    out_dir.mkdir(parents=True, exist_ok=True)

    campus = build_glb([
        BoxSpec("CampusGround", (0.0, -0.25, 0.0), (56.0, 0.5, 40.0), (0.12, 0.18, 0.24, 1.0)),
        BoxSpec("Building_A", (-12.0, 6.0, 0.0), (12.0, 12.0, 10.0), (0.22, 0.55, 0.78, 1.0)),
        BoxSpec("Building_B", (12.0, 4.5, -2.0), (14.0, 9.0, 12.0), (0.18, 0.68, 0.62, 1.0)),
        BoxSpec("MainGate", (0.0, 1.5, 16.0), (10.0, 3.0, 2.0), (0.85, 0.62, 0.25, 1.0)),
    ])
    floor_1f = build_glb([
        BoxSpec("1F_Slab", (0.0, -0.15, 0.0), (26.0, 0.3, 18.0), (0.20, 0.26, 0.34, 1.0)),
        BoxSpec("1F_NorthWall", (0.0, 1.4, -8.7), (26.0, 2.8, 0.4), (0.58, 0.66, 0.74, 1.0)),
        BoxSpec("1F_SouthWall", (0.0, 1.4, 8.7), (26.0, 2.8, 0.4), (0.58, 0.66, 0.74, 1.0)),
        BoxSpec("1F_Corridor", (0.0, 0.02, 0.0), (24.0, 0.05, 3.2), (0.16, 0.48, 0.62, 1.0)),
        BoxSpec("1F_Core", (-8.0, 1.4, -3.5), (5.0, 2.8, 4.0), (0.35, 0.44, 0.54, 1.0)),
    ])
    floor_2f = build_glb([
        BoxSpec("2F_Slab", (0.0, -0.15, 0.0), (26.0, 0.3, 18.0), (0.22, 0.28, 0.36, 1.0)),
        BoxSpec("2F_EastZone", (7.5, 1.3, 0.0), (9.0, 2.6, 14.0), (0.32, 0.45, 0.58, 1.0)),
        BoxSpec("2F_WestZone", (-7.5, 1.3, 0.0), (9.0, 2.6, 14.0), (0.36, 0.48, 0.60, 1.0)),
        BoxSpec("2F_Corridor", (0.0, 0.02, 0.0), (3.4, 0.05, 16.0), (0.16, 0.48, 0.62, 1.0)),
    ])

    for filename, payload in (
        ("campus-demo.glb", campus),
        ("floor-1f-demo.glb", floor_1f),
        ("floor-2f-demo.glb", floor_2f),
    ):
        target = out_dir / filename
        target.write_bytes(payload)
        print(f"Generated {target} ({len(payload)} bytes)")


if __name__ == "__main__":
    main()
