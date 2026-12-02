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
public class DatasetCollectorDirect {

    @Autowired
    private BookRepository bookRepository;

    // 10 queries cần fix — key: query_id, value: keywords để search DB
    private static final Map<String, String[]> RETRY_KEYWORDS = new LinkedHashMap<>();
    static {
        // Với special char queries → tách thành keywords riêng lẻ
        RETRY_KEYWORDS.put("Q002", new String[]{"c++", "beginners"});
        RETRY_KEYWORDS.put("Q003", new String[]{"effective", "c++"});
        RETRY_KEYWORDS.put("Q005", new String[]{"c#", "design", "patterns"});
        RETRY_KEYWORDS.put("Q007", new String[]{"asp", "net", "core"});
        RETRY_KEYWORDS.put("Q008", new String[]{"c#", "net"});
        RETRY_KEYWORDS.put("Q022", new String[]{"refactoring", "design"});
        RETRY_KEYWORDS.put("Q028", new String[]{"fowler", "refactoring"});
        RETRY_KEYWORDS.put("Q029", new String[]{"knuth", "algorithms"});
        RETRY_KEYWORDS.put("Q030", new String[]{"machine", "learning"});
        RETRY_KEYWORDS.put("Q032", new String[]{"scott", "meyers", "c++"});
    }

    @Test
    public void retryWithDirectDBQuery() throws Exception {
        ObjectMapper mapper = new ObjectMapper()
                .enable(SerializationFeature.INDENT_OUTPUT);

        // Load file gốc
        File rawFile = new File("src/test/resources/ground_truth_raw.json");
        List<Map<String, Object>> dataset = mapper.readValue(
                rawFile,
                mapper.getTypeFactory().constructCollectionType(List.class, Map.class)
        );

        // Index theo query_id
        Map<String, Map<String, Object>> indexed = new LinkedHashMap<>();
        for (Map<String, Object> entry : dataset) {
            indexed.put((String) entry.get("query_id"), entry);
        }

        for (Map.Entry<String, String[]> entry : RETRY_KEYWORDS.entrySet()) {
            String queryId = entry.getKey();
            String[] keywords = entry.getValue();
            String queryStr = (String) indexed.get(queryId).get("query");

            System.out.println("\n>>> Direct DB query [" + queryId + "] \"" + queryStr + "\"");

            // Search DB với từng keyword rồi gộp lại
            Set<Integer> seenIds = new HashSet<>();
            List<Map<String, Object>> candidates = new ArrayList<>();

            for (String keyword : keywords) {
                List<Book> results = bookRepository.findByTitleContainingIgnoreCase(keyword);

                for (Book book : results) {
                    if (seenIds.add(book.getId())) {   // tránh duplicate
                        candidates.add(buildCandidate(
                                book.getIsbn(),
                                book.getTitle(),
                                book.getAuthor(),
                                "local"
                        ));
                    }
                }
            }

            // Giới hạn 20 candidates — đủ để label
            if (candidates.size() > 20) {
                candidates = candidates.subList(0, 20);
            }

            indexed.get(queryId).put("candidates", candidates);
            System.out.println("  → Found " + candidates.size() + " candidates");
        }

        // Ghi đè lại file
        mapper.writeValue(rawFile, new ArrayList<>(indexed.values()));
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