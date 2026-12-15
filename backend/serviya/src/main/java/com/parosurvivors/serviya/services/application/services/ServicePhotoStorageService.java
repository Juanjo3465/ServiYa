package com.parosurvivors.serviya.services.application.services;

import com.parosurvivors.serviya.shared.exceptions.BusinessRuleException;
import com.parosurvivors.serviya.shared.storage.application.FileStoragePort;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

/**
 * Valida y almacena las fotos del servicio. La escritura/borrado físico se delega en
 * {@link FileStoragePort} (M5): este servicio conserva la validación, el tope de 15 fotos y la convención
 * de clave ({@code services/<serviceId>/<uuid>.<ext>}), sin acoplarse al disco local.
 */
@Service
public class ServicePhotoStorageService {

    private static final Set<String> ALLOWED_EXTENSIONS = Set.of("jpg", "jpeg", "png", "webp", "gif");

    private final FileStoragePort fileStorage;

    public ServicePhotoStorageService(FileStoragePort fileStorage) {
        this.fileStorage = fileStorage;
    }

    public List<String> storePhotos(Long serviceId, List<MultipartFile> files) {
        if (files == null || files.isEmpty()) {
            return List.of();
        }

        List<MultipartFile> validFiles = files.stream()
                .filter(file -> file != null && !file.isEmpty())
                .toList();

        if (validFiles.size() > 15) {
            throw new BusinessRuleException("Máximo 15 fotos por servicio");
        }

        List<String> storedPaths = new ArrayList<>();
        for (MultipartFile file : validFiles) {
            String originalName = Optional.ofNullable(file.getOriginalFilename()).orElse("photo");
            String extension = getExtension(originalName);
            if (!isValidImage(file, extension)) {
                throw new BusinessRuleException("Solo se permiten archivos de imagen (jpg, jpeg, png, webp, gif)");
            }

            String fileName = UUID.randomUUID() + (extension.isBlank() ? "" : "." + extension);
            String objectKey = "services/" + serviceId + "/" + fileName;
            storedPaths.add(fileStorage.store(objectKey, file));
        }

        return storedPaths;
    }

    public void deletePhotos(List<String> photoPaths) {
        if (photoPaths == null || photoPaths.isEmpty()) {
            return;
        }
        for (String photoPath : photoPaths) {
            if (photoPath == null || photoPath.isBlank()) {
                continue;
            }
            fileStorage.delete(photoPath);
        }
    }

    private boolean isValidImage(MultipartFile file, String extension) {
        String contentType = Optional.ofNullable(file.getContentType()).orElse("").toLowerCase(Locale.ROOT);
        if (contentType.startsWith("image/")) {
            return true;
        }
        return extension != null && ALLOWED_EXTENSIONS.contains(extension.toLowerCase(Locale.ROOT));
    }

    private String getExtension(String fileName) {
        if (fileName == null || fileName.isBlank()) {
            return "";
        }
        int lastDot = fileName.lastIndexOf('.');
        if (lastDot < 0 || lastDot == fileName.length() - 1) {
            return "";
        }
        return fileName.substring(lastDot + 1);
    }
}
