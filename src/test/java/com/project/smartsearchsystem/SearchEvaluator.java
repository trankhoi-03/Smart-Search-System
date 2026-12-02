package com.project.smartsearchsystem;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.project.smartsearchsystem.dto.BookSearchResponse;
import com.project.smartsearchsystem.entity.Book;
import com.project.smartsearchsystem.service.BookService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.io.File;
import java.util.*;
import java.util.stream.Collectors;

@SpringBootTest
public class SearchEvaluator {

    @Autowired
    private BookService bookService;

    private static final int[] K_VALUES = {5, 10};

    @Test
    public void runEvaluation() throws Exception {
        ObjectMapper mapper = new ObjectMapper();

        List<Map<String, Object>> groundTruth = mapper.readValue(
                new File("src/test/resources/ground_truth_final.json"),
                mapper.getTypeFactory().constructCollectionType(List.class, Map.class)
        );

        System.out.println("Loaded " + groundTruth.size() + " queries from ground truth.");

        // Chạy evaluation cho từng K
        for (int k : K_VALUES) {
            runEvaluationAtK(groundTruth, k);
        }
    }

    // ----------------------------------------------------------------
    // Core Evaluation Logic
    // ----------------------------------------------------------------

    private void runEvaluationAtK(List<Map<String, Object>> groundTruth, int k) throws InterruptedException {

        // Accumulators
        Map<String, Double> totalByGroup_P    = new LinkedHashMap<>();
        Map<String, Double> totalByGroup_R    = new LinkedHashMap<>();
        Map<String, Double> totalByGroup_NDCG = new LinkedHashMap<>();
        Map<String, Double> totalByGroup_MRR  = new LinkedHashMap<>();
        Map<String, Integer> countByGroup     = new LinkedHashMap<>();

        double totalP = 0, totalR = 0, totalNDCG = 0, totalMRR = 0;

        List<String[]> perQueryRows = new ArrayList<>();

        for (Map<String, Object> gt : groundTruth) {
            String queryId  = (String) gt.get("query_id");
            String queryStr = (String) gt.get("query");
            String group    = (String) gt.get("group");

            // Lấy relevant books từ ground truth
            List<Map<String, Object>> relevantBooks =
                    (List<Map<String, Object>>) gt.get("relevant_books");

            Set<String> relevantTitles = relevantBooks.stream()
                    .map(b -> normalizeTitle((String) b.get("title")))
                    .filter(t -> !t.isEmpty())
                    .collect(Collectors.toSet());

            Map<String, Integer> relevanceMap = relevantBooks.stream()
                    .collect(Collectors.toMap(
                            b -> normalizeTitle((String) b.get("title")),
                            b -> (Integer) b.get("relevance"),
                            (a, b) -> Math.max(a, b)  // nếu trùng title, lấy score cao hơn
                    ));

            // Gọi search engine thật
            List<String> resultTitles = new ArrayList<>();
            try {
                BookSearchResponse response = bookService.searchFastSources(queryStr);

                // 1. Local results — ưu tiên cao nhất
                if (response.getLocalResults() != null) {
                    response.getLocalResults().forEach(b ->
                            resultTitles.add(normalizeTitle(b.getTitle()))
                    );
                }

                // 2. Google Books — fallback
                if (response.getGoogleBookResults() != null) {
                    response.getGoogleBookResults().forEach(b ->
                            resultTitles.add(normalizeTitle(b.getTitle()))
                    );
                }

                // 3. Open Library — fallback
                if (response.getOpenLibraryBookResults() != null) {
                    response.getOpenLibraryBookResults().forEach(b ->
                            resultTitles.add(normalizeTitle(b.getTitle()))
                    );
                }

            } catch (Exception e) {
                System.err.println("Search failed for [" + queryId + "]: " + e.getMessage());
            }

            // Thêm đoạn này vào runEvaluationAtK(), ngay sau khi build resultTitles và relevantTitles

            System.out.println("\n─────────────────────────────────────────────");
            System.out.println("QUERY: [" + queryId + "] \"" + queryStr + "\"");
            System.out.println("─────────────────────────────────────────────");

            System.out.println("GROUND TRUTH TITLES (" + relevantTitles.size() + "):");
            relevantBooks.forEach(b ->
                    System.out.println("  GT: \"" + normalizeTitle((String) b.get("title")) + "\"")
            );

            System.out.println("SEARCH ENGINE RETURNED (" + resultTitles.size() + "):");
            resultTitles.stream().limit(10).forEach(t ->
                    System.out.println("  SR: \"" + t + "\""
                            + (relevantTitles.contains(t) ? "  ✅ MATCH" : "  ❌ NO MATCH"))
            );

            Set<String> matchedAlready = new HashSet<>();
            List<String> deduplicatedResults = new ArrayList<>();
            for (String t : resultTitles) {
                if (relevantTitles.contains(t)) {
                    if (matchedAlready.add(t)) {      // chỉ count lần đầu match
                        deduplicatedResults.add(t);
                    }
                    // duplicate match → bỏ qua, không add vào list
                } else {
                    deduplicatedResults.add(t);       // non-relevant → giữ nguyên vị trí
                }
            }

            int totalRelevant = relevantBooks.size(); // dùng để tính recall đúng

            double p    = precisionAtK(deduplicatedResults, relevantTitles, k);
            double r    = recallAtK(deduplicatedResults, relevantTitles, k, totalRelevant);
            double ndcg = ndcgAtK(deduplicatedResults, relevanceMap, k);
            double rr   = reciprocalRank(deduplicatedResults, relevantTitles);

            totalP    += p;
            totalR    += r;
            totalNDCG += ndcg;
            totalMRR  += rr;

            // Group accumulation
            totalByGroup_P.merge(group,    p,    Double::sum);
            totalByGroup_R.merge(group,    r,    Double::sum);
            totalByGroup_NDCG.merge(group, ndcg, Double::sum);
            totalByGroup_MRR.merge(group,  rr,   Double::sum);
            countByGroup.merge(group, 1, Integer::sum);

            perQueryRows.add(new String[]{
                    queryId, group, queryStr,
                    String.format("%.4f", p),
                    String.format("%.4f", r),
                    String.format("%.4f", ndcg),
                    String.format("%.4f", rr)
            });

            Thread.sleep(500); // tránh spam search
        }

        int n = groundTruth.size();
        printReport(k, perQueryRows,
                totalP/n, totalR/n, totalNDCG/n, totalMRR/n,
                totalByGroup_P, totalByGroup_R, totalByGroup_NDCG, totalByGroup_MRR,
                countByGroup);
    }

    // ----------------------------------------------------------------
    // Metrics
    // ----------------------------------------------------------------

    private double precisionAtK(List<String> results, Set<String> relevant, int k) {
        int topK = Math.min(k, results.size());
        if (topK == 0) return 0.0;
        long hit = results.subList(0, topK).stream()
                .filter(relevant::contains).count();
        return (double) hit / topK;
    }

    private double recallAtK(List<String> results, Set<String> relevant,
                             int k, int totalRelevant) {
        if (totalRelevant == 0) return 0.0;
        int topK = Math.min(k, results.size());
        long hit = results.subList(0, topK).stream()
                .filter(relevant::contains).count();
        return (double) hit / totalRelevant;
    }

    private double reciprocalRank(List<String> results, Set<String> relevant) {
        for (int i = 0; i < results.size(); i++) {
            if (relevant.contains(results.get(i))) return 1.0 / (i + 1);
        }
        return 0.0;
    }

    private double ndcgAtK(List<String> results, Map<String, Integer> relevanceMap, int k) {
        double dcg  = computeDCG(results, relevanceMap, k);
        double idcg = computeIDCG(relevanceMap, k);
        return idcg == 0 ? 0.0 : dcg / idcg;
    }

    private double computeDCG(List<String> results, Map<String, Integer> relevanceMap, int k) {
        double dcg = 0.0;
        int topK = Math.min(k, results.size());
        for (int i = 0; i < topK; i++) {
            int rel = relevanceMap.getOrDefault(results.get(i), 0);
            dcg += rel / (Math.log(i + 2) / Math.log(2));
        }
        return dcg;
    }

    private double computeIDCG(Map<String, Integer> relevanceMap, int k) {
        List<Integer> sorted = relevanceMap.values().stream()
                .sorted(Comparator.reverseOrder())
                .collect(Collectors.toList());
        double idcg = 0.0;
        int topK = Math.min(k, sorted.size());
        for (int i = 0; i < topK; i++) {
            idcg += sorted.get(i) / (Math.log(i + 2) / Math.log(2));
        }
        return idcg;
    }

    private String normalizeTitle(String title) {
        if (title == null) return "";
        return title.toLowerCase()
                .replaceAll("[^a-z0-9\\s]", "")  // bỏ ký tự đặc biệt: +, #, .
                .replaceAll("\\s+", " ")          // normalize khoảng trắng
                .trim();
    }

    // ----------------------------------------------------------------
    // Report Printing
    // ----------------------------------------------------------------

    private void printReport(int k,
                             List<String[]> rows,
                             double meanP, double meanR,
                             double meanNDCG, double meanMRR,
                             Map<String, Double> gP, Map<String, Double> gR,
                             Map<String, Double> gNDCG, Map<String, Double> gMRR,
                             Map<String, Integer> gCount) {

        System.out.println("\n╔══════════════════════════════════════════════════════════╗");
        System.out.printf( "║           EVALUATION REPORT  (K = %-2d)                   ║%n", k);
        System.out.println("╠══════════════════════════════════════════════════════════╣");
        System.out.printf( "║  Mean Precision@%-2d : %-10.4f                          ║%n", k, meanP);
        System.out.printf( "║  Mean Recall@%-2d    : %-10.4f                          ║%n", k, meanR);
        System.out.printf( "║  Mean NDCG@%-2d      : %-10.4f                          ║%n", k, meanNDCG);
        System.out.printf( "║  MRR              : %-10.4f                          ║%n", meanMRR);
        System.out.println("╠══════════════════════════════════════════════════════════╣");
        System.out.println("║  By Group:                                               ║");

        for (String group : gCount.keySet()) {
            int cnt = gCount.get(group);
            System.out.printf("║  [%s] P=%.3f  R=%.3f  NDCG=%.3f  MRR=%.3f  (n=%d)  ║%n",
                    group,
                    gP.get(group) / cnt,
                    gR.get(group) / cnt,
                    gNDCG.get(group) / cnt,
                    gMRR.get(group) / cnt,
                    cnt);
        }

        System.out.println("╠══════════════════════════════════════════════════════════╣");
        System.out.println("║  Per-Query:                                              ║");
        System.out.printf( "║  %-6s %-4s %-28s %6s %6s %6s %5s ║%n",
                "ID", "Grp", "Query", "P", "R", "NDCG", "MRR");
        System.out.println("║  ─────────────────────────────────────────────────────  ║");

        for (String[] row : rows) {
            String shortQuery = row[2].length() > 26
                    ? row[2].substring(0, 23) + "..."
                    : row[2];
            System.out.printf("║  %-6s [%s] %-28s %6s %6s %6s %5s ║%n",
                    row[0], row[1], shortQuery,
                    row[3], row[4], row[5], row[6]);
        }

        System.out.println("╚══════════════════════════════════════════════════════════╝");
    }
}