package com.project.smartsearchsystem.controller;

import com.project.smartsearchsystem.dto.ImageResult;
import com.project.smartsearchsystem.service.ImageSearchService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/images")
public class ImageSearchController {

    @Autowired
    private ImageSearchService imageSearchService;

    @GetMapping("/search")
    public ResponseEntity<List<ImageResult>> searchImages(@RequestParam String query) {
        if (query == null || query.trim().isEmpty()) {
            return ResponseEntity.badRequest().build();
        }

        List<ImageResult> results = imageSearchService.searchImages(query);
        return ResponseEntity.ok(results);
    }
}
