package com.parosurvivors.serviya.shared.storage.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.web.multipart.MultipartFile;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.CreateBucketRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadBucketRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.S3Exception;

/**
 * Smoke de integración del adaptador S3 contra un MinIO VIVO. DESACTIVADO salvo que se pase
 * {@code -Dstorage.s3.it=true}; lee endpoint/credenciales/bucket de propiedades de sistema para no
 * hornear secretos en el repo. Ejemplo:
 * <pre>
 * mvnw test -Dtest=S3FileStorageAdapterIT -Dstorage.s3.it=true \
 *   -Ds3.endpoint=http://localhost:9000 -Ds3.bucket=serviya-uploads \
 *   -Ds3.access=... -Ds3.secret=...
 * </pre>
 */
@EnabledIfSystemProperty(named = "storage.s3.it", matches = "true")
class S3FileStorageAdapterIT {

    private MultipartFile png(byte[] content) {
        return new MultipartFile() {
            @Override public String getName() { return "f"; }
            @Override public String getOriginalFilename() { return "f.png"; }
            @Override public String getContentType() { return "image/png"; }
            @Override public boolean isEmpty() { return content.length == 0; }
            @Override public long getSize() { return content.length; }
            @Override public byte[] getBytes() { return content; }
            @Override public InputStream getInputStream() { return new ByteArrayInputStream(content); }
            @Override public void transferTo(File dest) throws IOException { Files.write(dest.toPath(), content); }
            @Override public void transferTo(Path dest) throws IOException { Files.write(dest, content); }
        };
    }

    @Test
    void storesReadsBackAndDeletes() {
        String endpoint = System.getProperty("s3.endpoint", "http://localhost:9000");
        String bucket = System.getProperty("s3.bucket", "serviya-uploads");
        String access = System.getProperty("s3.access", "minioadmin");
        String secret = System.getProperty("s3.secret", "minioadmin");

        String key = "it-smoke/" + System.currentTimeMillis() + ".png";
        byte[] data = {1, 2, 3, 4, 5};

        try (S3Client probe = S3Client.builder()
                .endpointOverride(URI.create(endpoint))
                .region(Region.of("us-east-1"))
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create(access, secret)))
                .serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(true).build())
                .build()) {

            ensureBucket(probe, bucket);

            S3FileStorageAdapter adapter = new S3FileStorageAdapter(
                    endpoint, "us-east-1", bucket, access, secret, "", true);

            String url = adapter.store(key, png(data));
            assertThat(url).endsWith("/" + key);

            long len = probe.headObject(HeadObjectRequest.builder().bucket(bucket).key(key).build())
                    .contentLength();
            assertThat(len).isEqualTo(data.length);

            byte[] got = probe.getObjectAsBytes(
                    GetObjectRequest.builder().bucket(bucket).key(key).build()).asByteArray();
            assertThat(got).isEqualTo(data);

            adapter.delete(url);

            assertThat(objectExists(probe, bucket, key)).isFalse();
        }
    }

    private void ensureBucket(S3Client s3, String bucket) {
        try {
            s3.headBucket(HeadBucketRequest.builder().bucket(bucket).build());
        } catch (S3Exception e) {
            s3.createBucket(CreateBucketRequest.builder().bucket(bucket).build());
        }
    }

    private boolean objectExists(S3Client s3, String bucket, String key) {
        try {
            s3.headObject(HeadObjectRequest.builder().bucket(bucket).key(key).build());
            return true;
        } catch (NoSuchKeyException e) {
            return false;
        }
    }
}
