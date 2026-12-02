package com.project.smartsearchsystem;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

import java.io.File;
import java.util.*;
import java.util.stream.Collectors;

@SpringBootTest
public class DatasetConverter {

    @Test
    public void convertToFinal() throws Exception {
        ObjectMapper mapper = new ObjectMapper()
                .enable(SerializationFeature.INDENT_OUTPUT);

        // Load raw file
        List<Map<String, Object>> raw = mapper.readValue(
                new File("src/test/resources/ground_truth_raw.json"),
                mapper.getTypeFactory().constructCollectionType(List.class, Map.class)
        );

        List<Map<String, Object>> finalDataset = new ArrayList<>();

        for (Map<String, Object> entry : raw) {
            List<Map<String, Object>> candidates =
                    (List<Map<String, Object>>) entry.get("candidates");

            // Chỉ giữ lại candidates có relevance >= 1
            List<Map<String, Object>> relevantBooks = candidates.stream()
                    .filter(c -> {
                        Object rel = c.get("relevance");
                        if (rel == null || rel.toString().isEmpty()) return false;
                        try {
                            return Integer.parseInt(rel.toString()) >= 1;
                        } catch (NumberFormatException e) {
                            return false;
                        }
                    })
                    .map(c -> {
                        Map<String, Object> book = new LinkedHashMap<>();
                        book.put("isbn",      c.get("isbn"));
                        book.put("title",     c.get("title"));
                        book.put("relevance", Integer.parseInt(c.get("relevance").toString()));
                        return book;
                    })
                    .collect(Collectors.toList());

            Map<String, Object> clean = new LinkedHashMap<>();
            clean.put("query_id",       entry.get("query_id"));
            clean.put("query",          entry.get("query"));
            clean.put("group",          entry.get("group"));
            clean.put("relevant_books", relevantBooks);
            finalDataset.add(clean);

            System.out.printf("[%s] \"%s\" → %d relevant books%n",
                    entry.get("query_id"), entry.get("query"), relevantBooks.size());
        }

        mapper.writeValue(
                new File("src/test/resources/ground_truth_final.json"),
                finalDataset
        );

        System.out.println("\n✅ Done! Saved → src/test/resources/ground_truth_final.json");
    }
}