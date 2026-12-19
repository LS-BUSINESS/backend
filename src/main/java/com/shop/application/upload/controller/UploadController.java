package com.shop.application.upload.controller;

import com.shop.application.upload.service.UploadService;

import com.shop.common.ApiException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

@Tag(name = "Admin uploads")
@RestController
@RequiredArgsConstructor
public class UploadController {

    private final UploadService uploadService;

    public record Uploaded(String url, String originalName, long size) {
    }

    @Operation(summary = "Upload one or more images (field name: files). Returns /uploads/... URLs")
    @PostMapping(value = "/api/admin/uploads", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public List<Uploaded> upload(@RequestPart("files") List<MultipartFile> files) {
        if (files == null || files.isEmpty()) throw ApiException.badRequest("EMPTY_FILE", "No file uploaded");
        if (files.size() > 10) throw ApiException.badRequest("TOO_MANY_FILES", "At most 10 files at once");
        return files.stream()
                .map(f -> new Uploaded(uploadService.store(f), f.getOriginalFilename(), f.getSize()))
                .toList();
    }
}
