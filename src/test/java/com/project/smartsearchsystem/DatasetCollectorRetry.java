package com.project.smartsearchsystem;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.project.smartsearchsystem.dto.BookSearchResponse;
import com.project.smartsearchsystem.entity.Book;
import com.project.smartsearchsystem.service.BookService;
import com.project.smartsearchsystem.service.QueryService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.io.File;
import java.util.*;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

@SpringBootTest
public class DatasetCollectorRetry {

    @Autowired
    private BookService bookService;

    // Mock QueryService → trả thẳng query gốc, không gọi LLM
    @MockitoBean
    private QueryService queryService;

    // Danh sách 10 queries trống cần retry
    private static final List<Map<String, String>> FAILED_QUERIES = List.of(
            Map.of("query_id", "Q002", "query", "c++ for beginners",                          "group", "A"),
            Map.of("query_id", "Q003", "query", "effective c++",                              "group", "A"),
            Map.of("query_id", "Q005", "query", "c# design patterns",                        "group", "A"),
            Map.of("query_id", "Q007", "query", "asp.net core",                              "group", "A"),
            Map.of("query_id", "Q008", "query", "c# and .net",                               "group", "A"),
            Map.of("query_id", "Q022", "query", "refactoring improving the design of existing code", "group", "C"),
            Map.of("query_id", "Q028", "query", "martin fowler refactoring",                 "group", "D"),
            Map.of("query_id", "Q029", "query", "donald knuth algorithms",                   "group", "D"),
            Map.of("query_id", "Q030", "query", "andrew ng machine learning",                "group", "D"),
            Map.of("query_id", "Q032", "query", "scott meyers effective c++",                "group", "D")
    );

    @Test
    public void retryFailedQueries() throws Exception {

        // Mock: enhanceQuery() trả về chính query đó, không gọi LLM
        when(queryService.enhanceQuery(anyString()))
                .thenAnswer(invocation -> invocation.getArgument(0));

        ObjectMapper mapper = new ObjectMapper()
                .enable(SerializationFeature.INDENT_OUTPUT);

        // Load file gốc
        File rawFile = new File("src/test/resources/ground_truth_raw.json");
        List<Map<String, Object>> dataset = mapper.readValue(
                rawFile,
                mapper.getTypeFactory().constructCollectionType(List.class, Map.class)
        );

        // Index dataset theo query_id để update nhanh
        Map<String, Map<String, Object>> indexedDataset = new LinkedHashMap<>();
        for (Map<String, Object> entry : dataset) {
            indexedDataset.put((String) entry.get("query_id"), entry);
        }

        // Retry từng query trống
        for (Map<String, String> q : FAILED_QUERIES) {
            String queryId  = q.get("query_id");
            String queryStr = q.get("query");

            System.out.println("\n>>> Retrying [" + queryId + "] \"" + queryStr + "\"");

            BookSearchResponse response = bookService.searchFastSources(queryStr);

            List<Map<String, Object>> candidates = new ArrayList<>();

            if (response.getLocalResults() != null) {
                for (Book book : response.getLocalResults()) {
                    candidates.add(buildCandidate(book.getIsbn(), book.getTitle(), book.getAuthor(), "local"));
                }
            }
            if (response.getGoogleBookResults() != null) {
                response.getGoogleBookResults().forEach(book ->
                        candidates.add(buildCandidate(book.getIsbn(), book.getTitle(), book.getAuthor(), "google"))
                );
            }
            if (response.getOpenLibraryBookResults() != null) {
                response.getOpenLibraryBookResults().forEach(book ->
                        candidates.add(buildCandidate(book.getIsbn(), book.getTitle(), book.getAuthor(), "open_library"))
                );
            }

            // Update vào dataset gốc
            indexedDataset.get(queryId).put("candidates", candidates);

            System.out.println("  → Got " + candidates.size() + " candidates");
            Thread.sleep(1500);
        }

        // Ghi đè lại file gốc
        mapper.writeValue(rawFile, new ArrayList<>(indexedDataset.values()));
        System.out.println("\n✅ Done! ground_truth_raw.json updated.");
    }

    private Map<String, Object> buildCandidate(String isbn, String title,
                                               String author, String source) {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("isbn",      isbn   != null ? isbn   : "N/A");
        c.put("title",     title  != null ? title  : "Unknown");
        c.put("author",    author != null ? author : "Unknown");
        c.put("source",    source);
        c.put("relevance", "");
        return c;
    }
}