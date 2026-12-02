package com.project.smartsearchsystem;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.project.smartsearchsystem.entity.Book;
import com.project.smartsearchsystem.repository.BookRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.io.File;
import java.util.*;
import java.util.stream.Collectors;

@SpringBootTest
public class DatasetCollectorFix {

    @Autowired
    private BookRepository bookRepository;

    @Test
    public void fixNoisyQueries() throws Exception {
        ObjectMapper mapper = new ObjectMapper()
                .enable(SerializationFeature.INDENT_OUTPUT);

        File rawFile = new File("src/test/resources/ground_truth_raw.json");
        List<Map<String, Object>> dataset = mapper.readValue(
                rawFile,
                mapper.getTypeFactory().constructCollectionType(List.class, Map.class)
        );

        Map<String, Map<String, Object>> indexed = new LinkedHashMap<>();
        for (Map<String, Object> entry : dataset) {
            indexed.put((String) entry.get("query_id"), entry);
        }

        // Tìm sách có title chứa TẤT CẢ keywords (AND logic)
        // Q003: title phải có "effective" VÀ "c++"
        fixQuery(indexed, "Q003", List.of("effective", "c++"));

        // Q007: title phải có "asp" VÀ "net"
        fixQuery(indexed, "Q007", List.of("asp", "net"));

        // Q028: title phải có "refactoring" (Fowler là author, không phải title)
        fixQuery(indexed, "Q028", List.of("refactoring"));

        // Q030: title phải có "machine" VÀ "learning"
        fixQuery(indexed, "Q030", List.of("machine", "learning"));

        // Q032: title phải có "effective" VÀ "c++"
        fixQuery(indexed, "Q032", List.of("effective", "c++"));

        mapper.writeValue(rawFile, new ArrayList<>(indexed.values()));
        System.out.println("✅ Done! Noisy queries fixed.");
    }

    /**
     * Tìm books có title chứa TẤT CẢ required keywords (case-insensitive).
     * Dùng keyword đầu tiên để query DB, sau đó filter tiếp bằng Java.
     */
    private void fixQuery(Map<String, Map<String, Object>> indexed,
                          String queryId, List<String> requiredKeywords) {

        String queryStr = (String) indexed.get(queryId).get("query");
        System.out.println("\n>>> Fixing [" + queryId + "] \"" + queryStr + "\"");
        System.out.println("    Required keywords (ALL must match): " + requiredKeywords);

        // Query DB với keyword đầu tiên
        List<Book> initial = bookRepository
                .findByTitleContainingIgnoreCase(requiredKeywords.get(0));

        // Filter: title phải chứa TẤT CẢ keywords còn lại
        List<Book> filtered = initial.stream()
                .filter(book -> {
                    String lowerTitle = book.getTitle().toLowerCase();
                    return requiredKeywords.stream()
                            .allMatch(kw -> lowerTitle.contains(kw.toLowerCase()));
                })
                .limit(20)
                .collect(Collectors.toList());

        List<Map<String, Object>> candidates = filtered.stream()
                .map(b -> buildCandidate(b.getIsbn(), b.getTitle(),
                        b.getAuthor(), "local"))
                .collect(Collectors.toList());

        indexed.get(queryId).put("candidates", candidates);
        System.out.println("    → " + candidates.size() + " clean candidates found");
        candidates.forEach(c -> System.out.println("      - \"" + c.get("title") + "\""));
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