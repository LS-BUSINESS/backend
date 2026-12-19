package com.shop.application.storage.service;

import com.shop.common.ApiException;
import com.shop.config.AppProperties;
import io.minio.BucketExistsArgs;
import io.minio.GetObjectArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import io.minio.StatObjectArgs;
import io.minio.StatObjectResponse;
import io.minio.errors.ErrorResponseException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.Optional;

/**
 * Object storage (MinIO, S3 compatible) for product / banner images, the static KHQR image and payment
 * screenshots. The bucket is private: files are served through the backend ({@code GET /uploads/...}),
 * so MinIO never has to be exposed to the internet.
 */
@Slf4j
@Service
public class StorageService {

    private final MinioClient client;
    private final String bucket;
    private volatile boolean bucketReady;

    public StorageService(AppProperties props) {
        var cfg = props.getStorage();
        this.bucket = cfg.getBucket();
        this.client = MinioClient.builder()
                .endpoint(cfg.getEndpoint())
                .credentials(nullToEmpty(cfg.getAccessKey()), nullToEmpty(cfg.getSecretKey()))
                .build();
    }

    /** One object: its bytes stream plus metadata. Close the stream. */
    public record StoredObject(InputStream stream, String contentType, long size, String etag) {
    }

    @EventListener(ApplicationReadyEvent.class)
    public void init() {
        // MinIO may still be starting: try a few times, later calls retry on demand
        for (int attempt = 1; attempt <= 10 && !bucketReady; attempt++) {
            try {
                ensureBucket();
                log.info("Object storage ready: bucket '{}'", bucket);
            } catch (Exception e) {
                log.warn("Object storage not reachable yet (attempt {}): {}", attempt, e.getMessage());
                sleep(2000L * Math.min(attempt, 3));
            }
        }
        if (!bucketReady) log.error("Object storage unavailable: uploads will fail until MinIO is reachable");
    }

    public void put(String key, byte[] bytes, String contentType) {
        try {
            ensureBucket();
            client.putObject(PutObjectArgs.builder()
                    .bucket(bucket)
                    .object(key)
                    .stream(new ByteArrayInputStream(bytes), bytes.length, -1)
                    .contentType(contentType)
                    .build());
        } catch (Exception e) {
            log.error("Storing object {} failed: {}", key, e.getMessage());
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "STORAGE_UNAVAILABLE",
                    "File storage is unavailable, please try again");
        }
    }

    /** Empty when the object does not exist. Throws 503 when storage is down. */
    public Optional<StoredObject> get(String key) {
        try {
            StatObjectResponse stat = client.statObject(StatObjectArgs.builder().bucket(bucket).object(key).build());
            InputStream in = client.getObject(GetObjectArgs.builder().bucket(bucket).object(key).build());
            return Optional.of(new StoredObject(in, stat.contentType(), stat.size(), stat.etag()));
        } catch (ErrorResponseException e) {
            String code = e.errorResponse().code();
            if ("NoSuchKey".equals(code) || "NoSuchObject".equals(code) || "NoSuchBucket".equals(code)) {
                return Optional.empty();
            }
            throw unavailable(key, e);
        } catch (Exception e) {
            throw unavailable(key, e);
        }
    }

    public Optional<byte[]> getBytes(String key) {
        return get(key).map(o -> {
            try (InputStream in = o.stream()) {
                return in.readAllBytes();
            } catch (Exception e) {
                throw unavailable(key, e);
            }
        });
    }

    public boolean exists(String key) {
        try {
            client.statObject(StatObjectArgs.builder().bucket(bucket).object(key).build());
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public void delete(String key) {
        try {
            client.removeObject(RemoveObjectArgs.builder().bucket(bucket).object(key).build());
        } catch (Exception e) {
            log.warn("Deleting object {} failed: {}", key, e.getMessage());
        }
    }

    public boolean isReady() {
        return bucketReady;
    }

    private void ensureBucket() throws Exception {
        if (bucketReady) return;
        synchronized (this) {
            if (bucketReady) return;
            if (!client.bucketExists(BucketExistsArgs.builder().bucket(bucket).build())) {
                client.makeBucket(MakeBucketArgs.builder().bucket(bucket).build());
                log.info("Created bucket '{}'", bucket);
            }
            bucketReady = true;
        }
    }

    private ApiException unavailable(String key, Exception e) {
        log.error("Reading object {} failed: {}", key, e.getMessage());
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "STORAGE_UNAVAILABLE", "File storage is unavailable");
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
