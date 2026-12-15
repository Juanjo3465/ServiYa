package com.parosurvivors.serviya.shared.storage.application;

import org.springframework.web.multipart.MultipartFile;

/**
 * Puerto de almacenamiento de objetos (M5). Abstrae DÓNDE se guardan los binarios (fotos de perfil y de
 * servicio) para que los servicios de dominio no dependan del disco local: hoy hay un adaptador de disco
 * ({@code LocalDiskFileStorageAdapter}, comportamiento histórico) y uno de S3/MinIO
 * ({@code S3FileStorageAdapter}, activado por {@code app.storage.type=s3}). Prerrequisito de réplicas /
 * contenedores efímeros (el disco local no se comparte entre instancias).
 *
 * <p>Vive en {@code shared} (kernel) porque lo consumen varios módulos de negocio (profiles, services).</p>
 */
public interface FileStoragePort {

    /**
     * Guarda el contenido de {@code file} bajo {@code objectKey} (p. ej. {@code profiles/42/uuid.png}) y
     * devuelve la URL pública con la que se sirve/referencia. El llamador ya validó el archivo y generó la
     * clave; el adaptador solo persiste y mapea clave→URL.
     */
    String store(String objectKey, MultipartFile file);

    /**
     * Elimina el objeto referenciado por {@code publicUrl} (la misma forma que devolvió {@link #store}).
     * Idempotente: si no existe, no falla.
     */
    void delete(String publicUrl);
}
