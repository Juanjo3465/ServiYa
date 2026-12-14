package com.parosurvivors.serviya.shared.storage.infrastructure;

import com.parosurvivors.serviya.shared.storage.application.FileStoragePort;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

/**
 * Adaptador de almacenamiento en DISCO LOCAL (comportamiento histórico). Escribe bajo
 * {@code ${app.upload.dir}/<objectKey>} y las URLs son {@code /uploads/<objectKey>} (servidas por
 * {@code StaticResourceConfig}). Activo por defecto ({@code app.storage.type=local} o sin definir).
 */
@Component
@ConditionalOnProperty(name = "app.storage.type", havingValue = "local", matchIfMissing = true)
public class LocalDiskFileStorageAdapter implements FileStoragePort {

    private static final String PUBLIC_PREFIX = "/uploads/";
    private final Path uploadRoot;

    public LocalDiskFileStorageAdapter(@Value("${app.upload.dir:uploads}") String uploadDir) {
        this.uploadRoot = Paths.get(uploadDir).toAbsolutePath().normalize();
        try {
            Files.createDirectories(this.uploadRoot);
        } catch (IOException e) {
            throw new IllegalStateException("No se pudo preparar el directorio de archivos", e);
        }
    }

    @Override
    public String store(String objectKey, MultipartFile file) {
        Path target = resolveInsideRoot(objectKey);
        try {
            Files.createDirectories(target.getParent());
            try (InputStream inputStream = file.getInputStream()) {
                Files.copy(inputStream, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            throw new IllegalStateException("No se pudo guardar el archivo " + objectKey, e);
        }
        return PUBLIC_PREFIX + objectKey;
    }

    @Override
    public void delete(String publicUrl) {
        if (publicUrl == null || publicUrl.isBlank()) {
            return;
        }
        String objectKey = publicUrl.startsWith(PUBLIC_PREFIX)
                ? publicUrl.substring(PUBLIC_PREFIX.length())
                : publicUrl.replaceFirst("^/", "");
        try {
            Files.deleteIfExists(resolveInsideRoot(objectKey));
        } catch (IOException e) {
            throw new IllegalStateException("No se pudo eliminar el archivo " + publicUrl, e);
        }
    }

    /** Resuelve {@code objectKey} dentro de la raíz y rechaza rutas que intenten escapar (path traversal). */
    private Path resolveInsideRoot(String objectKey) {
        Path target = uploadRoot.resolve(objectKey).normalize();
        if (!target.startsWith(uploadRoot)) {
            throw new IllegalArgumentException("Ruta de objeto inválida: " + objectKey);
        }
        return target;
    }
}
