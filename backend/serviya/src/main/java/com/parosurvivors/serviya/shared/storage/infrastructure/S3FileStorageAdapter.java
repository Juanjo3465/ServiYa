package com.parosurvivors.serviya.shared.storage.infrastructure;

import com.parosurvivors.serviya.shared.storage.application.FileStoragePort;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

/**
 * Adaptador de almacenamiento sobre S3/MinIO (M5). Activo con {@code app.storage.type=s3}. Sube el objeto
 * bajo {@code objectKey} al bucket configurado y devuelve una URL pública {@code <public-url>/<objectKey>}.
 * Pensado para MinIO (endpoint propio + path-style), también sirve contra AWS S3 real.
 *
 * <p>Las fotos dejan de vivir en el disco del contenedor → estado compartible entre réplicas.</p>
 */
@Component
@ConditionalOnProperty(name = "app.storage.type", havingValue = "s3")
public class S3FileStorageAdapter implements FileStoragePort {

    private final S3Client s3;
    private final String bucket;
    private final String publicBase;

    public S3FileStorageAdapter(
            @Value("${app.storage.s3.endpoint}") String endpoint,
            @Value("${app.storage.s3.region:us-east-1}") String region,
            @Value("${app.storage.s3.bucket}") String bucket,
            @Value("${app.storage.s3.access-key}") String accessKey,
            @Value("${app.storage.s3.secret-key}") String secretKey,
            @Value("${app.storage.s3.public-url:}") String publicUrl,
            @Value("${app.storage.s3.path-style:true}") boolean pathStyle) {
        this.bucket = bucket;
        // URL pública base para construir el enlace devuelto. Por defecto: endpoint/bucket (path-style).
        String base = (publicUrl == null || publicUrl.isBlank())
                ? trimTrailingSlash(endpoint) + "/" + bucket
                : trimTrailingSlash(publicUrl);
        this.publicBase = base;
        this.s3 = S3Client.builder()
                .endpointOverride(URI.create(endpoint))
                .region(Region.of(region))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(accessKey, secretKey)))
                .serviceConfiguration(S3Configuration.builder()
                        .pathStyleAccessEnabled(pathStyle)
                        .build())
                .build();
    }

    @Override
    public String store(String objectKey, MultipartFile file) {
        try (InputStream in = file.getInputStream()) {
            PutObjectRequest req = PutObjectRequest.builder()
                    .bucket(bucket)
                    .key(objectKey)
                    .contentType(file.getContentType())
                    .build();
            s3.putObject(req, RequestBody.fromInputStream(in, file.getSize()));
        } catch (IOException e) {
            throw new IllegalStateException("No se pudo subir el archivo " + objectKey, e);
        }
        return publicBase + "/" + objectKey;
    }

    @Override
    public void delete(String publicUrl) {
        if (publicUrl == null || publicUrl.isBlank()) {
            return;
        }
        String objectKey = toObjectKey(publicUrl);
        if (objectKey.isBlank()) {
            return;
        }
        s3.deleteObject(DeleteObjectRequest.builder().bucket(bucket).key(objectKey).build());
    }

    /** Recupera el objectKey a partir de la URL pública devuelta por {@link #store}. */
    private String toObjectKey(String publicUrl) {
        if (publicUrl.startsWith(publicBase + "/")) {
            return publicUrl.substring(publicBase.length() + 1);
        }
        // Tolera URLs con el bucket en el path (p. ej. tras cambiar public-url): corta tras "/<bucket>/".
        String marker = "/" + bucket + "/";
        int idx = publicUrl.indexOf(marker);
        if (idx >= 0) {
            return publicUrl.substring(idx + marker.length());
        }
        return "";
    }

    private static String trimTrailingSlash(String s) {
        return (s != null && s.endsWith("/")) ? s.substring(0, s.length() - 1) : s;
    }

    @PreDestroy
    void close() {
        s3.close();
    }
}
