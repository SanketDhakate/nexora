package com.infralio.platform.storage;

import com.infralio.platform.common.InfralioProperties;
import io.minio.*;
import java.io.IOException;
import java.io.InputStream;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** S3-compatible store (AWS S3, MinIO). Enabled with INFRALIO_STORAGE_TYPE=s3. */
@Component
@ConditionalOnProperty(name = "infralio.storage.type", havingValue = "s3")
public class S3ObjectStore implements ObjectStore {
    private final MinioClient client;
    private final String bucket;
    private volatile boolean bucketReady;

    public S3ObjectStore(InfralioProperties props) {
        InfralioProperties.Storage s = props.storage();
        this.client = MinioClient.builder().endpoint(s.s3Endpoint()).credentials(s.s3AccessKey(), s.s3SecretKey()).build();
        this.bucket = s.s3Bucket();
    }

    private void ensureBucket() throws Exception {
        if (bucketReady) return;
        if (!client.bucketExists(BucketExistsArgs.builder().bucket(bucket).build())) client.makeBucket(MakeBucketArgs.builder().bucket(bucket).build());
        bucketReady = true;
    }

    @Override
    public void put(String key, InputStream in, long sizeHint) throws IOException {
        try {
            ensureBucket();
            client.putObject(PutObjectArgs.builder().bucket(bucket).object(key).stream(in, sizeHint >= 0 ? sizeHint : -1, 10L * 1024 * 1024).build());
        } catch (Exception e) {
            throw new IOException("S3 put failed: " + e.getMessage(), e);
        }
    }

    @Override
    public InputStream get(String key) throws IOException {
        try {
            ensureBucket();
            return client.getObject(GetObjectArgs.builder().bucket(bucket).object(key).build());
        } catch (Exception e) {
            throw new IOException("S3 get failed: " + e.getMessage(), e);
        }
    }

    @Override
    public void delete(String key) throws IOException {
        try {
            ensureBucket();
            client.removeObject(RemoveObjectArgs.builder().bucket(bucket).object(key).build());
        } catch (Exception e) {
            throw new IOException("S3 delete failed: " + e.getMessage(), e);
        }
    }
}
