package com.shop.application.upload.controller;

import com.shop.application.upload.service.UploadService;

import com.shop.application.storage.service.StorageService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

/**
 * Serves uploaded images from the private MinIO bucket. File names are random and never reused,
 * so responses are cacheable for a long time (nginx adds its own cache headers in production).
 */
@Tag(name = "Shop")
@RestController
@RequiredArgsConstructor
public class UploadServeController {

    private final StorageService storage;

    @Operation(summary = "Uploaded product / banner image")
    @GetMapping("/uploads/{name:[A-Za-z0-9]{8,64}\\.(?:jpg|png|webp)}")
    public ResponseEntity<InputStreamResource> image(@PathVariable String name,
                                                     @RequestHeader(value = HttpHeaders.IF_NONE_MATCH, required = false)
                                                     String ifNoneMatch) throws IOException {
        var found = storage.get(UploadService.IMAGE_PREFIX + name);
        if (found.isEmpty()) return ResponseEntity.notFound().build();
        var object = found.get();
        String etag = "\"" + object.etag() + "\"";
        CacheControl cache = CacheControl.maxAge(30, TimeUnit.DAYS).cachePublic().immutable();
        if (etag.equals(ifNoneMatch)) {
            object.stream().close();
            return ResponseEntity.status(HttpStatus.NOT_MODIFIED).eTag(etag).cacheControl(cache).build();
        }
        String ext = name.substring(name.lastIndexOf('.') + 1);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(UploadService.contentType(ext)))
                .contentLength(object.size())
                .eTag(etag)
                .cacheControl(cache)
                .header("X-Content-Type-Options", "nosniff")
                .body(new InputStreamResource(object.stream()));
    }
}
