package com.shop.application.upload.service;

import com.shop.common.ApiException;
import com.shop.common.Tokens;
import com.shop.application.storage.service.StorageService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;

/**
 * Stores product / banner images in object storage (MinIO) under {@code images/}.
 * Only real JPEG / PNG / WEBP files (checked by magic bytes, not by the client's content type),
 * max 5MB, saved under a random file name, served by the backend at /uploads/{name}.
 */
@Service
@RequiredArgsConstructor
public class UploadService {

    public static final long MAX_BYTES = 5L * 1024 * 1024;
    public static final String IMAGE_PREFIX = "images/";

    private final StorageService storage;

    /** A checked image ready to store. */
    public record Image(byte[] bytes, String extension, String contentType) {
    }

    public String store(MultipartFile file) {
        Image image = readImage(file);
        String name = randomName() + "." + image.extension();
        storage.put(IMAGE_PREFIX + name, image.bytes(), image.contentType());
        return "/uploads/" + name;
    }

    /** Reads and validates an uploaded image (size + magic bytes). */
    public static Image readImage(MultipartFile file) {
        if (file == null || file.isEmpty()) throw ApiException.badRequest("EMPTY_FILE", "File is empty");
        if (file.getSize() > MAX_BYTES) {
            throw ApiException.badRequest("FILE_TOO_LARGE", "File is too large (max 5MB)");
        }
        byte[] bytes;
        try (InputStream in = file.getInputStream()) {
            bytes = in.readNBytes((int) MAX_BYTES + 1);
        } catch (IOException e) {
            throw ApiException.badRequest("INVALID_FILE", "Could not read the file");
        }
        if (bytes.length > MAX_BYTES) throw ApiException.badRequest("FILE_TOO_LARGE", "File is too large (max 5MB)");
        String ext = detectExtension(bytes, bytes.length);
        if (ext == null) {
            throw ApiException.badRequest("UNSUPPORTED_TYPE", "Only JPG, PNG and WEBP images are allowed");
        }
        return new Image(bytes, ext, contentType(ext));
    }

    public static String randomName() {
        return Tokens.urlSafe(24).replace('-', 'x').replace('_', 'y');
    }

    public static String contentType(String ext) {
        return switch (ext) {
            case "png" -> "image/png";
            case "webp" -> "image/webp";
            default -> "image/jpeg";
        };
    }

    static String detectExtension(byte[] b, int len) {
        if (len >= 3 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8 && (b[2] & 0xFF) == 0xFF) return "jpg";
        if (len >= 8 && (b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G'
                && b[4] == 0x0D && b[5] == 0x0A && b[6] == 0x1A && b[7] == 0x0A) return "png";
        if (len >= 12 && b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F'
                && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P') return "webp";
        return null;
    }

    /** Public helper for other byte sources (Telegram downloads). */
    public static String detectExtension(byte[] b) {
        return b == null ? null : detectExtension(b, b.length);
    }
}
