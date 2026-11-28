package com.firesafety.service;

import com.firesafety.common.enums.ResultCode;
import com.firesafety.common.exception.BusinessException;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.EncodeHintType;
import com.google.zxing.ReaderException;
import com.google.zxing.WriterException;
import com.google.zxing.client.j2se.BufferedImageLuminanceSource;
import com.google.zxing.client.j2se.MatrixToImageWriter;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import com.google.zxing.qrcode.QRCodeWriter;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Map;

public final class EquipmentLabel {
    private EquipmentLabel() {
    }

    public static byte[] render(String equipmentNo) {
        try (var output = new ByteArrayOutputStream()) {
            var barcode = new QRCodeWriter().encode(equipmentNo, BarcodeFormat.QR_CODE, 260, 260,
                    Map.of(EncodeHintType.CHARACTER_SET, "UTF-8"));
            MatrixToImageWriter.writeToStream(barcode, "PNG", output);
            return output.toByteArray();
        } catch (IOException | WriterException error) {
            throw new BusinessException("无法生成器材标签");
        }
    }

    public static String decode(byte[] picture) {
        try (var source = new MemoryCacheImageInputStream(new ByteArrayInputStream(picture))) {
            var readers = ImageIO.getImageReaders(source);
            if (!readers.hasNext()) {
                throw unreadable();
            }
            var reader = readers.next();
            try {
                if (!"PNG".equalsIgnoreCase(reader.getFormatName()) && !"JPEG".equalsIgnoreCase(reader.getFormatName())) {
                    throw unreadable();
                }
                reader.setInput(source, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if ((long) width * height > 50_000_000) {
                    throw unreadable();
                }
                int sample = Math.max(1, Math.max(width, height) / 1600);
                var parameters = reader.getDefaultReadParam();
                parameters.setSourceSubsampling(sample, sample, 0, 0);
                var luminance = new BufferedImageLuminanceSource(reader.read(0, parameters));
                return new QRCodeReader().decode(new BinaryBitmap(new HybridBinarizer(luminance))).getText().strip();
            } finally {
                reader.dispose();
            }
        } catch (IOException | ReaderException error) {
            throw unreadable();
        }
    }

    private static BusinessException unreadable() {
        return new BusinessException(ResultCode.PARAM_ERROR, "未识别到器材二维码，请靠近标签重拍或手动输入编号");
    }
}
