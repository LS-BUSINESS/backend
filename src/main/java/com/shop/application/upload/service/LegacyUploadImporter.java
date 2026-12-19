package com.shop.application.upload.service;

import com.shop.config.AppProperties;
import com.shop.application.storage.service.StorageService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

/**
 * One-time move from the old local uploads folder to MinIO: when LEGACY_UPLOAD_DIR is set, every
 * image in it that is not in the bucket yet is copied (same file name, so existing /uploads/... URLs
 * in the database keep working). Safe to leave on: already copied files are skipped.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class LegacyUploadImporter {

    private final AppProperties props;
    private final StorageService storage;

    @Order(10)
    @EventListener(ApplicationReadyEvent.class)
    public void importLegacyFiles() {
        String dir = props.getStorage().getLegacyUploadDir();
        if (dir == null || dir.isBlank()) return;
        Path root = Path.of(dir);
        if (!Files.isDirectory(root)) {
            log.warn("LEGACY_UPLOAD_DIR {} is not a directory: nothing imported", root);
            return;
        }
        int copied = 0;
        int skipped = 0;
        try (Stream<Path> files = Files.list(root)) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                String name = file.getFileName().toString();
                if (!name.matches("[A-Za-z0-9]{8,64}\\.(jpg|png|webp)")) continue;
                String key = UploadService.IMAGE_PREFIX + name;
                if (storage.exists(key)) {
                    skipped++;
                    continue;
                }
                byte[] bytes = Files.readAllBytes(file);
                String ext = UploadService.detectExtension(bytes);
                if (ext == null) continue;
                storage.put(key, bytes, UploadService.contentType(ext));
                copied++;
            }
            log.info("Legacy uploads import: {} copied to object storage, {} already there", copied, skipped);
        } catch (Exception e) {
            log.error("Legacy uploads import failed after {} files: {}", copied, e.getMessage());
        }
    }
}
