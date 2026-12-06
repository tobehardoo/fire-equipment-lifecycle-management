package com.firesafety.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.firesafety.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GlbInspectorTest {
    private final GlbInspector inspector = new GlbInspector(new ObjectMapper());

    @Test
    void acceptsSelfContainedTriangleAndReportsNodeIndexes() {
        var result = inspector.inspect(triangle(null));
        assertThat(result.meshCount()).isEqualTo(1);
        assertThat(result.nodes()).containsExactly(new GlbInspector.NodeInfo(0, "甲楼", true));
        assertThat(result.reachableNodes()).containsExactly(0);
    }

    @Test
    void rejectsTruncatedHeaderAndExternalResources() {
        byte[] valid = triangle(null);
        ByteBuffer.wrap(valid).order(ByteOrder.LITTLE_ENDIAN).putInt(8, valid.length + 4);
        assertThatThrownBy(() -> inspector.inspect(valid)).isInstanceOf(BusinessException.class)
                .hasMessageContaining("长度无效");
        assertThatThrownBy(() -> inspector.inspect(triangle("\"uri\":\"https://example.com/texture.png\",")))
                .isInstanceOf(BusinessException.class).hasMessageContaining("无外部 URI");
    }

    @Test
    void rejectsSceneWithoutReachableMesh() {
        byte[] data = triangle(null);
        String json = new String(data, 20, ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).getInt(12),
                StandardCharsets.UTF_8);
        assertThat(json).contains("\"mesh\":0");
        assertThatThrownBy(() -> inspector.inspect(triangleWithJson(json.replace("\"mesh\":0", "\"mesh\":9"))))
                .isInstanceOf(BusinessException.class).hasMessageContaining("越界");
    }

    @Test
    void reportsOrphanNodesOutsideTheDefaultScene() {
        byte[] data = triangle(null);
        String json = new String(data, 20, ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).getInt(12),
                StandardCharsets.UTF_8).strip();
        byte[] orphan = triangleWithJson(json.replace("\"nodes\":[{\"name\":\"甲楼\",\"mesh\":0}]",
                "\"nodes\":[{\"name\":\"甲楼\",\"mesh\":0},{\"name\":\"孤立楼\",\"mesh\":0}]"));
        var result = inspector.inspect(orphan);
        assertThat(result.nodes()).hasSize(2);
        assertThat(result.reachableNodes()).containsExactly(0);
    }

    static byte[] triangle(String imagePrefix) {
        String image = imagePrefix == null ? "" : "\"images\":[{" + imagePrefix + "\"mimeType\":\"image/png\"}],";
        String json = "{" + image + "\"asset\":{\"version\":\"2.0\"},"
                + "\"scenes\":[{\"nodes\":[0]}],\"scene\":0,"
                + "\"nodes\":[{\"name\":\"甲楼\",\"mesh\":0}],"
                + "\"meshes\":[{\"primitives\":[{\"attributes\":{\"POSITION\":0}}]}],"
                + "\"buffers\":[{\"byteLength\":36}],"
                + "\"bufferViews\":[{\"buffer\":0,\"byteOffset\":0,\"byteLength\":36}],"
                + "\"accessors\":[{\"bufferView\":0,\"componentType\":5126,\"count\":3,\"type\":\"VEC3\","
                + "\"min\":[0,0,0],\"max\":[1,1,0]}]}";
        return triangleWithJson(json);
    }

    private static byte[] triangleWithJson(String json) {
        byte[] raw = json.getBytes(StandardCharsets.UTF_8);
        int jsonSize = (raw.length + 3) & ~3;
        ByteBuffer glb = ByteBuffer.allocate(12 + 8 + jsonSize + 8 + 36).order(ByteOrder.LITTLE_ENDIAN);
        glb.putInt(0x46546c67).putInt(2).putInt(glb.capacity());
        glb.putInt(jsonSize).putInt(0x4e4f534a).put(raw);
        while (glb.position() < 20 + jsonSize) glb.put((byte) ' ');
        glb.putInt(36).putInt(0x004e4942);
        glb.putFloat(0).putFloat(0).putFloat(0);
        glb.putFloat(1).putFloat(0).putFloat(0);
        glb.putFloat(0).putFloat(1).putFloat(0);
        return glb.array();
    }
}
