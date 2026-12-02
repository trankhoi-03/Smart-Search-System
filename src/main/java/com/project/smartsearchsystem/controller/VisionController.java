package com.project.smartsearchsystem.controller;

import com.project.smartsearchsystem.service.VisionService;
import jakarta.validation.constraints.NotNull;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.multipart.MultipartFile;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Arrays;
import java.util.List;

@RestController
@RequestMapping("/api/vision")
@Validated
public class VisionController {
    private static final Logger log = LoggerFactory.getLogger(VisionController.class);
    @Autowired
    private VisionService visionService;

    private static final List<String> ALLOWED_CONTENT_TYPES = Arrays.asList(
            "image/jpeg",
            "image/png",
            "image/webp",
            "image/heic" // iPhones often use HEIC
    );

    private static final long MAX_FILE_SIZE = 5 * 1024 * 1024;

    @PostMapping("/analyze")
    public ResponseEntity<String> analyzeImage(
            @RequestParam("image") @NotNull(message = "Image is required") MultipartFile image) {

        if (image == null) {
            return ResponseEntity.badRequest().body("No image provided.");
        }

        // 1. Validation: Is the file completely empty?
        if (image.isEmpty()) {
            return ResponseEntity.badRequest().body("No image provided.");
        }

        // 2. Validation: Is it actually an image?
        String contentType = image.getContentType();
        if (contentType == null || !ALLOWED_CONTENT_TYPES.contains(contentType.toLowerCase())) {
            return ResponseEntity.badRequest()
                    .body("Invalid file type. Please upload a valid image (JPEG, PNG, or WEBP).");
        }

        // 3. Validation: Is the file too large?
        if (image.getSize() > MAX_FILE_SIZE) {
            return ResponseEntity.badRequest()
                    .body("File is too large. Maximum size allowed is 5MB.");
        }

        try {
            // If it passes all security checks, send it to the service!
            String extractedText = visionService.extractTextFromImage(image);
            return ResponseEntity.ok(extractedText);

        } catch (Exception e) {
            log.error("Vision API request failed", e);
            return ResponseEntity.status(500).body("Error analyzing image.");
        }
    }
}
