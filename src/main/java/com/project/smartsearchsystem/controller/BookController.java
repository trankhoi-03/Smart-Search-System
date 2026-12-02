package com.project.smartsearchsystem.controller;

import com.project.smartsearchsystem.dto.*;
import com.project.smartsearchsystem.entity.Book;
import com.project.smartsearchsystem.security.JwtTokenProvider;
import com.project.smartsearchsystem.service.BookService;
import com.project.smartsearchsystem.service.UserService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.validation.annotation.Validated;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/books")
@Validated
public class BookController {
    private static final Logger log = LoggerFactory.getLogger(BookController.class);

    private final JwtTokenProvider jwtTokenProvider;
    private final BookService localBookService;
    private final UserService userService;

    public BookController(JwtTokenProvider jwtTokenProvider, BookService localBookService, UserService userService) {
        this.jwtTokenProvider = jwtTokenProvider;
        this.localBookService = localBookService;
        this.userService = userService;
    }

    @GetMapping
    public List<Book> getAllBooks() {
        return localBookService.getAllBooks();
    }

    @GetMapping("/search")
    public BookSearchResponse search(
            @RequestParam @NotBlank(message = "Search query is required")
            @Size(max = 500, message = "Search query must not exceed 500 characters") String query,
            @RequestHeader("Authorization") String token) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.isAuthenticated() && !"anonymousUser".equals(auth.getPrincipal())) {
            String currentUserName = auth.getName();
            userService.logSearchHistory(currentUserName, query);
        }
        return localBookService.searchFastSources(query);
    }

    @GetMapping("/search/amazon")
    public ResponseEntity<List<AmazonBookDto>> amazonSearch(
            @RequestParam @NotBlank(message = "Search query is required")
            @Size(max = 500, message = "Search query must not exceed 500 characters") String query,
            @RequestHeader("Authorization") String token) {
        return ResponseEntity.ok(localBookService.searchAmazonOnly(query));
    }

    @PostMapping("chat/recommend")
    public ResponseEntity<ChatResponseDto> aiRecommend(
            @Valid @RequestBody ChatRequestDTO request,
            @RequestHeader("Authorization") String token) {
        Integer userId = jwtTokenProvider.getIdFromToken(token);
        if (userId == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        String message = request.getMessage();
        ChatResponseDto response = localBookService.getAIRecommendation(message, userId);
        return ResponseEntity.ok(response);
    }

    @GetMapping("/summary")
    public ResponseEntity<Map<String, String>> getBookSummary(
            @RequestParam String title,
            @RequestParam(required = false) String author,
            @RequestParam(required = false) String imageUrl) {

        try {
            // Hand off the business logic to the Service Layer
            String aiResponse = localBookService.generateBookSummary(title, author, imageUrl);

            // Package the result for React
            Map<String, String> response = new HashMap<>();
            response.put("summary", aiResponse);

            return ResponseEntity.ok(response);

        } catch (Exception e) {
            log.error("Failed to generate book summary", e);
            Map<String, String> errorResponse = new HashMap<>();
            errorResponse.put("error", "The AI librarian is currently reading. Please try again later.");
            return ResponseEntity.status(500).body(errorResponse);
        }
    }

    @GetMapping("/most-search")
    public ResponseEntity<List<String>> getMostSearchBooks(@RequestHeader("Authorization") String token) {
        Integer userId = jwtTokenProvider.getIdFromToken(token);
        if (userId == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        List<String> mostSearched = localBookService.getMostSearchedBooks(userId, 5);
        return ResponseEntity.ok(mostSearched);
    }


    @PostMapping("/embeddings")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<String> generateEmbeddings() {
        localBookService.generateEmbeddingsForAllBooks();
        return ResponseEntity.ok("Generated embeddings successfully");
    }

    @PutMapping("/add")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<String> insertBook(@Valid @RequestBody BookUpdateRequest request) {
        try {
            Book savedBook = localBookService.insertBook(request);
            return ResponseEntity.ok(savedBook.getTitle());
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }


}
