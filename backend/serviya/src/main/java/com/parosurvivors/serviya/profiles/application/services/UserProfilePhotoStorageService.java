package com.parosurvivors.serviya.profiles.application.services;

import com.parosurvivors.serviya.shared.exceptions.BusinessRuleException;
import com.parosurvivors.serviya.shared.storage.application.FileStoragePort;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

/**
 * Valida y almacena la foto de perfil. La escritura física se delega en {@link FileStoragePort} (M5):
 * este servicio solo conserva la validación de imagen y la convención de clave
 * ({@code profiles/<userId>/<uuid>.<ext>}), sin acoplarse al disco local.
 */
@Service
public class UserProfilePhotoStorageService {

    private static final Set<String> ALLOWED_EXTENSIONS = Set.of("jpg", "jpeg", "png", "webp", "gif");

    private final FileStoragePort fileStorage;

    public UserProfilePhotoStorageService(FileStoragePort fileStorage) {
        this.fileStorage = fileStorage;
    }

    public String storeProfilePhoto(Long userId, MultipartFile file) {
        if (file == null || file.isEmpty()) {
            return null;
        }

        String originalName = Optional.ofNullable(file.getOriginalFilename()).orElse("profile");
        String extension = getExtension(originalName);
        if (!isValidImage(file, extension)) {
            throw new BusinessRuleException("Solo se permiten archivos de imagen (jpg, jpeg, png, webp, gif)");
        }

        String fileName = UUID.randomUUID() + (extension.isBlank() ? "" : "." + extension);
        String objectKey = "profiles/" + userId + "/" + fileName;
        return fileStorage.store(objectKey, file);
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
