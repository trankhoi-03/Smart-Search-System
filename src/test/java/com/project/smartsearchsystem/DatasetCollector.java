package com.project.smartsearchsystem;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.project.smartsearchsystem.dto.BookSearchResponse;
import com.project.smartsearchsystem.entity.Book;
import com.project.smartsearchsystem.service.BookService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@SpringBootTest
public class DatasetCollector {

    @Autowired
    private BookService bookService;

    @Test
    public void collectCandidates() throws Exception {
        ObjectMapper mapper = new ObjectMapper()
                .enable(SerializationFeature.INDENT_OUTPUT);

        // 1. Load queries
        List<Map<String, Object>> queries = mapper.readValue(
                new File("src/test/resources/queries.json"),
                mapper.getTypeFactory().constructCollectionType(List.class, Map.class)
        );

        List<Map<String, Object>> dataset = new ArrayList<>();

        for (Map<String, Object> q : queries) {
            String queryId = (String) q.get("query_id");
            String queryStr = (String) q.get("query");
            String group = (String) q.get("group");

            System.out.println("\n========================================");
            System.out.println("Processing: [" + queryId + "] " + queryStr);
            System.out.println("========================================");

            // 2. Call search service
            BookSearchResponse response = bookService.searchFastSources(queryStr);

            // 3. Build candidates from 3 sources
            List<Map<String, Object>> candidates = new ArrayList<>();

            // Source 1: Local Results
            if (response.getLocalResults() != null) {
                for (Book book : response.getLocalResults()) {
                    candidates.add(buildCandidate(
                            book.getIsbn(),
                            book.getTitle(),
                            book.getAuthor(),
                            "local"
                    ));
                }
            }

            // Source 2: Google Books Results
            if (response.getGoogleBookResults() != null) {
                response.getGoogleBookResults().forEach(book ->
                    candidates.add(buildCandidate(
                            book.getIsbn(),
                            book.getTitle(),
                            book.getAuthor(),
                            "google"
                    ))
                );
            }

            // Source 3: Open Library Results
            if (response.getOpenLibraryBookResults() != null) {
                response.getOpenLibraryBookResults().forEach(book ->
                    candidates.add(buildCandidate(
                            book.getIsbn(),
                            book.getTitle(),
                            book.getAuthor(),
                            "open_library"
                    ))
                );
            }

            System.out.println("Total candidates collected: " + candidates.size());

            // 4. Build entry
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("query_id", queryId);
            entry.put("query", queryStr);
            entry.put("group", group);
            entry.put("relevant_books", new ArrayList<>());
            entry.put("candidates", candidates);
            dataset.add(entry);

            Thread.sleep(1500);
        }

        // 5. Write to file
        File outputDirectory = new File("src/test/resources");
        outputDirectory.mkdir();
        File outputFile = new File("src/test/resources/ground_truth_raw.json");
        mapper.writeValue(outputFile, dataset);

        System.out.println("\n Done! Saved " + dataset.size() + " queries -> src/test/resources/ground_truth_raw.json");
    }


    private Map<String, Object> buildCandidate(String isbn, String title,
                                               String author, String source) {
        Map<String, Object> candidate = new LinkedHashMap<>();
        candidate.put("isbn",      isbn   != null ? isbn   : "N/A");
        candidate.put("title",     title  != null ? title  : "Unknown");
        candidate.put("author",    author != null ? author : "Unknown");
        candidate.put("source",    source);   // để biết kết quả từ đâu
        candidate.put("relevance", "");       // bạn sẽ điền tay: 0, 1, 2, hoặc 3
        return candidate;
    }

}