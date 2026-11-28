package com.firesafety.service;

import com.firesafety.common.enums.ResultCode;
import com.firesafety.common.exception.BusinessException;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Base64;
import java.util.Locale;

public record InspectionEvidence(String contentType, byte[] content) {
    private static final int MAX_BYTES = 2 * 1024 * 1024;
    private static final int MAX_BASE64_LENGTH = 4 * ((MAX_BYTES + 2) / 3);
    private static final long MAX_PIXELS = 32_000_000;

    public static InspectionEvidence decode(String base64) {
        if (base64 == null || base64.isEmpty()) {
            return null;
        }
        if (base64.length() > MAX_BASE64_LENGTH) {
            throw badEvidence();
        }

        try {
            byte[] content = Base64.getDecoder().decode(base64);
            if (content.length == 0 || content.length > MAX_BYTES) {
                throw badEvidence();
            }
            try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(content))) {
                var readers = ImageIO.getImageReaders(input);
                if (!readers.hasNext()) {
                    throw badEvidence();
                }
                ImageReader reader = readers.next();
                try {
                    String type = switch (reader.getFormatName().toUpperCase(Locale.ROOT)) {
                        case "PNG" -> "image/png";
                        case "JPEG" -> "image/jpeg";
                        default -> throw badEvidence();
                    };
                    reader.setInput(input, true, true);
                    int width = reader.getWidth(0);
                    int height = reader.getHeight(0);
                    if (width <= 0 || height <= 0 || (long) width * height > MAX_PIXELS) {
                        throw badEvidence();
                    }
                    return new InspectionEvidence(type, content);
                } finally {
                    reader.dispose();
                }
            }
        } catch (IllegalArgumentException | IOException invalidImage) {
            throw badEvidence();
        }
    }

    private static BusinessException badEvidence() {
        return new BusinessException(ResultCode.PARAM_ERROR, "照片必须为有效的 JPEG 或 PNG，文件不超过 2 MB，像素不超过 3200 万");
    }
}
