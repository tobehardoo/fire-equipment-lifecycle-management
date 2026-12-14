package com.firesafety.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.firesafety.common.enums.ResultCode;
import com.firesafety.common.exception.BusinessException;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Structural GLB 2.0 gate. Browser preview is still required before scene publication. */
@Component
public class GlbInspector {
    private static final Set<String> SUPPORTED_REQUIRED_EXTENSIONS = Set.of(
            "KHR_draco_mesh_compression",
            "EXT_meshopt_compression",
            "KHR_materials_pbrSpecularGlossiness",
            "KHR_materials_unlit",
            "KHR_texture_transform"
    );
    private static final int MAGIC = 0x46546c67;
    private static final int JSON = 0x4e4f534a;
    private static final int BIN = 0x004e4942;
    private final ObjectMapper mapper;

    public GlbInspector(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    public Inspection inspect(byte[] content) {
        if (content == null || content.length < 32) throw invalid("文件不是完整的 GLB 2.0 模型");
        ByteBuffer bytes = ByteBuffer.wrap(content).order(ByteOrder.LITTLE_ENDIAN);
        if (bytes.getInt() != MAGIC || bytes.getInt() != 2 || bytes.getInt() != content.length) {
            throw invalid("GLB 文件头、版本或长度无效");
        }
        int jsonLength = bytes.getInt();
        int jsonType = bytes.getInt();
        if (jsonType != JSON || jsonLength <= 0 || jsonLength % 4 != 0 || jsonLength > bytes.remaining()) {
            throw invalid("GLB JSON 块无效");
        }
        JsonNode root;
        try {
            root = mapper.readerFor(JsonNode.class).with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .readValue(new String(content, bytes.position(), jsonLength, StandardCharsets.UTF_8));
        } catch (IOException failure) {
            throw invalid("GLB JSON 无法解析");
        }
        bytes.position(bytes.position() + jsonLength);
        if (bytes.remaining() < 8) throw invalid("GLB 缺少二进制数据块");
        int binLength = bytes.getInt();
        int binType = bytes.getInt();
        if (binType != BIN || binLength <= 0 || binLength % 4 != 0 || binLength != bytes.remaining()) {
            throw invalid("GLB 二进制数据块无效");
        }
        if (!root.isObject() || !"2.0".equals(root.path("asset").path("version").asText())) {
            throw invalid("只接受 glTF 2.0 模型");
        }
        JsonNode requiredExtensions = root.path("extensionsRequired");
        if (requiredExtensions.isArray()) {
            for (JsonNode ext : requiredExtensions) {
                String name = ext.asText("");
                if (!name.isEmpty() && !SUPPORTED_REQUIRED_EXTENSIONS.contains(name)) {
                    throw invalid("模型包含不支持的必需 glTF 扩展: " + name);
                }
            }
        }
        JsonNode buffers = root.path("buffers");
        if (!buffers.isArray() || buffers.size() != 1 || !buffers.get(0).path("byteLength").canConvertToInt()
                || buffers.get(0).path("byteLength").asInt() <= 0
                || buffers.get(0).path("byteLength").asInt() > binLength || containsUri(root)) {
            throw invalid("模型必须是无外部 URI 的自包含 GLB");
        }
        JsonNode nodes = root.path("nodes");
        JsonNode meshes = root.path("meshes");
        JsonNode scenes = root.path("scenes");
        if (!nodes.isArray() || nodes.isEmpty() || nodes.size() > 10_000
                || !meshes.isArray() || meshes.isEmpty() || !scenes.isArray() || scenes.isEmpty()) {
            throw invalid("模型必须包含场景、节点和网格");
        }
        int activeScene = root.has("scene") ? index(root.get("scene"), scenes.size()) : 0;
        JsonNode roots = scenes.get(activeScene).path("nodes");
        if (!roots.isArray() || roots.isEmpty()) throw invalid("默认场景没有节点");
        ArrayDeque<Integer> pending = new ArrayDeque<>();
        for (JsonNode item : roots) pending.add(index(item, nodes.size()));
        Set<Integer> visited = new HashSet<>();
        boolean hasVisibleMesh = false;
        while (!pending.isEmpty()) {
            int nodeIndex = pending.removeFirst();
            if (!visited.add(nodeIndex)) continue;
            JsonNode node = nodes.get(nodeIndex);
            if (node.has("mesh")) {
                JsonNode mesh = meshes.get(index(node.get("mesh"), meshes.size()));
                if (!mesh.path("primitives").isArray() || mesh.path("primitives").isEmpty()) {
                    throw invalid("网格缺少可绘制的图元");
                }
                hasVisibleMesh = true;
            }
            JsonNode children = node.path("children");
            if (!children.isMissingNode()) {
                if (!children.isArray()) throw invalid("节点的子节点索引无效");
                for (JsonNode child : children) pending.add(index(child, nodes.size()));
            }
        }
        if (!hasVisibleMesh) throw invalid("默认场景没有可见网格");
        List<NodeInfo> named = new ArrayList<>();
        for (int i = 0; i < nodes.size(); i++) {
            JsonNode node = nodes.get(i);
            String name = node.path("name").asText("").strip();
            if (name.length() > 200) throw invalid("节点名称超过 200 字符");
            named.add(new NodeInfo(i, name, node.has("mesh")));
        }
        return new Inspection(List.copyOf(named), meshes.size(), Set.copyOf(visited));
    }

    private static boolean containsUri(JsonNode node) {
        if (node.isObject()) {
            if (node.has("uri")) return true;
            for (JsonNode child : node) if (containsUri(child)) return true;
        } else if (node.isArray()) {
            for (JsonNode child : node) if (containsUri(child)) return true;
        }
        return false;
    }

    private static int index(JsonNode value, int limit) {
        if (!value.canConvertToInt() || value.asInt() < 0 || value.asInt() >= limit) {
            throw invalid("模型包含越界的场景或节点索引");
        }
        return value.asInt();
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(ResultCode.PARAM_ERROR, message);
    }

    public record NodeInfo(int index, String name, boolean mesh) {}
    public record Inspection(List<NodeInfo> nodes, int meshCount, Set<Integer> reachableNodes) {}
}
