package com.firesafety.service;

import com.firesafety.config.MinioProperties;
import io.minio.BucketExistsArgs;
import io.minio.GetObjectArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import org.springframework.stereotype.Service;

import java.io.ByteArrayInputStream;
import java.io.InputStream;

/** Optional MinIO S3 object storage for GLB models, images, and media assets. */
@Service
public class ObjectStorageService {
    private final MinioProperties properties;
    private volatile MinioClient client;

    public ObjectStorageService(MinioProperties properties) {
        this.properties = properties;
    }

    public boolean isEnabled() {
        return properties.isEnabled()
                && properties.getEndpoint() != null && !properties.getEndpoint().isBlank()
                && properties.getSecretKey() != null && !properties.getSecretKey().isBlank();
    }

    public String putObject(String objectKey, byte[] content, String contentType) {
        if (!isEnabled()) throw new IllegalStateException("MinIO 对象存储未启用");
        try {
            MinioClient minio = client();
            ensureBucket(minio);
            try (InputStream stream = new ByteArrayInputStream(content)) {
                minio.putObject(PutObjectArgs.builder()
                        .bucket(properties.getBucket())
                        .object(objectKey)
                        .stream(stream, content.length, -1)
                        .contentType(contentType == null ? "application/octet-stream" : contentType)
                        .build());
            }
            return objectKey;
        } catch (Exception ex) {
            throw new IllegalStateException("上传对象到 MinIO 失败: " + ex.getMessage(), ex);
        }
    }

    public byte[] getObject(String objectKey) {
        if (!isEnabled()) throw new IllegalStateException("MinIO 对象存储未启用");
        try (InputStream stream = openObjectStream(objectKey)) {
            return stream.readAllBytes();
        } catch (Exception ex) {
            throw new IllegalStateException("从 MinIO 读取对象失败: " + ex.getMessage(), ex);
        }
    }

    /** Opens a streaming handle to a MinIO object; caller is responsible for closing it. */
    public InputStream openObjectStream(String objectKey) {
        if (!isEnabled()) throw new IllegalStateException("MinIO 对象存储未启用");
        try {
            return client().getObject(GetObjectArgs.builder()
                    .bucket(properties.getBucket())
                    .object(objectKey)
                    .build());
        } catch (Exception ex) {
            throw new IllegalStateException("从 MinIO 打开对象流失败: " + ex.getMessage(), ex);
        }
    }

    public void deleteObject(String objectKey) {
        if (!isEnabled() || objectKey == null || objectKey.isBlank()) return;
        try {
            client().removeObject(RemoveObjectArgs.builder()
                    .bucket(properties.getBucket())
                    .object(objectKey)
                    .build());
        } catch (Exception ex) {
            throw new IllegalStateException("从 MinIO 删除对象失败: " + ex.getMessage(), ex);
        }
    }

    private MinioClient client() {
        if (client == null) {
            synchronized (this) {
                if (client == null) {
                    client = MinioClient.builder()
                            .endpoint(properties.getEndpoint())
                            .credentials(properties.getAccessKey(), properties.getSecretKey())
                            .build();
                }
            }
        }
        return client;
    }

    private void ensureBucket(MinioClient minio) throws Exception {
        boolean exists = minio.bucketExists(BucketExistsArgs.builder().bucket(properties.getBucket()).build());
        if (!exists) {
            minio.makeBucket(MakeBucketArgs.builder().bucket(properties.getBucket()).build());
        }
    }
}
