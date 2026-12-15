package com.parosurvivors.serviya.shared.storage.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.web.multipart.MultipartFile;

/** Adaptador de disco local (M5): escritura/borrado bajo la raíz y rechazo de path traversal. */
class LocalDiskFileStorageAdapterTest {

    @TempDir Path tempDir;

    private MultipartFile bytes(byte[] content) {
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
    void storeWritesUnderRootAndReturnsPublicUrl() throws IOException {
        LocalDiskFileStorageAdapter adapter = new LocalDiskFileStorageAdapter(tempDir.toString());

        String url = adapter.store("profiles/7/pic.png", bytes(new byte[]{1, 2, 3}));

        assertThat(url).isEqualTo("/uploads/profiles/7/pic.png");
        assertThat(Files.readAllBytes(tempDir.resolve("profiles/7/pic.png"))).containsExactly(1, 2, 3);
    }

    @Test
    void deleteByPublicUrlRemovesFileAndIsIdempotent() throws IOException {
        LocalDiskFileStorageAdapter adapter = new LocalDiskFileStorageAdapter(tempDir.toString());
        adapter.store("services/1/a.png", bytes(new byte[]{9}));

        adapter.delete("/uploads/services/1/a.png");
        assertThat(Files.exists(tempDir.resolve("services/1/a.png"))).isFalse();
        // idempotente: borrar algo inexistente no lanza
        adapter.delete("/uploads/services/1/a.png");
    }

    @Test
    void storeRejectsPathTraversal() {
        LocalDiskFileStorageAdapter adapter = new LocalDiskFileStorageAdapter(tempDir.toString());

        assertThatThrownBy(() -> adapter.store("../../etc/evil.png", bytes(new byte[]{1})))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
