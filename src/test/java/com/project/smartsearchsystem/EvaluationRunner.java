package com.project.smartsearchsystem;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.project.smartsearchsystem.config.SearchProperties;
import com.project.smartsearchsystem.dto.BookSearchResponse;
import com.project.smartsearchsystem.dto.ExternalSearchResults;
import com.project.smartsearchsystem.dto.GoogleBookDto;
import com.project.smartsearchsystem.dto.OpenLibraryBookDto;
import com.project.smartsearchsystem.entity.Book;
import com.project.smartsearchsystem.repository.BookRepository;
import com.project.smartsearchsystem.service.BookServiceImpl;
import com.project.smartsearchsystem.service.EmbeddingService;
import com.project.smartsearchsystem.service.GoogleBookService;
import com.project.smartsearchsystem.service.OpenLibraryService;
import com.project.smartsearchsystem.service.QueryService;
import com.project.smartsearchsystem.utils.BookUtils;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.jdbc.core.JdbcTemplate;
import com.project.smartsearchsystem.service.ExternalResponseCache;
import com.project.smartsearchsystem.service.ExternalSourceEvents;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.util.*;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * Thesis evaluation harness. Not run by default Surefire (name does not match *Test).
 * Run with:  mvn -Dtest=EvaluationRunner -Dsurefire.failIfNoSpecifiedTests=false test
 * Metrics mirror SearchEvaluator exactly (pooled-ground-truth, dedupe of relevant titles,
 * log2 DCG, IDCG from all relevance values, MRR over full list, recall denominator = total relevant).
 */
@SpringBootTest
public class EvaluationRunner {

    private static final Path OUT = Paths.get(System.getProperty("eval.out", "target/eval"));
    private static final Path REWRITES = Paths.get(System.getProperty("eval.rewrites", "target/eval/rewrites.json"));
    private static final String EXPECTED_DB = "smart_search_eval";
    /** Minimum gap between Gemini HTTP attempts made by the retry phase (-Deval.geminiGapMs). */
    private static final long GEMINI_GAP_MS = Long.getLong("eval.geminiGapMs", 8000L);
    private static final int MAX_RETRY_ATTEMPTS = 3;
    private static final long MAX_BACKOFF_MS = 120_000L;
    private static final Pattern RETRY_AFTER = Pattern.compile("retryAfter=(\\d+)");
    private static long lastGeminiCallMs = 0L;
    /** External source events recorded during the most recent runFull call. */
    private List<ExternalSourceEvents.Event> lastExternal = List.of();
    private static final String GROUND_TRUTH = "src/test/resources/ground_truth_final.json";
    private static final double[] SWEEP_ALPHAS = {0.5, 0.6, 0.7, 0.8, 0.9};
    private static final int WARMUP_QUERIES = 3;
    private static final long SPLIT_SEED = 42L;
    private static final double DEFAULT_ALPHA_REF = 0.70;
    private static final String CACHE_NAME = "searchResults";

    enum Mode { FTS_ONLY, SEMANTIC_ONLY, HYBRID_LOCAL_NO_REWRITE, HYBRID_LOCAL_REWRITE, FULL }

    record Query(String id, String text, String group, Set<String> relevantTitles,
                 Map<String, Integer> relevance, int relevantCount) {}

    record Scores(double p5, double p10, double r5, double r10, double ndcg5, double ndcg10, double mrr) {}

    /** Per-query preparation shared by all local modes (rewrite is computed once per query). */
    record Prep(Query q, String normalized, String cleaned, String rewritten, double rewriteMs) {}

    record Cand(float[] vector, List<Book> books) {}

    record Row(Query q, Mode mode, List<String> titles, Scores s, double ms, boolean shortCircuit, String error) {}

    @Autowired private BookServiceImpl bookService;
    @Autowired private BookRepository bookRepository;
    @Autowired private EmbeddingService embeddingService;
    @Autowired private QueryService queryService;
    @Autowired private CacheManager cacheManager;
    @Autowired private SearchProperties searchProperties;
    @Autowired private GoogleBookService googleBookService;
    @Autowired private OpenLibraryService openLibraryService;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private ExternalResponseCache externalCache;

    // =====================================================================
    // Evaluation: all five modes
    // =====================================================================
    @Test
    public void evaluateAllModes() throws Exception {
        Files.createDirectories(OUT);
        String db = requireDatabase();
        requireEvaluationConfig();
        Set<Mode> modes = selectedModes();
        boolean retryLlmErrors = Boolean.getBoolean("eval.retryLlmErrors");
        boolean requireReplay = Boolean.getBoolean("eval.requireReplay");
        queryService.enableRewriteReplay(REWRITES);
        List<Query> queries = limited(loadQueries());
        int callsAtStart = queryService.getGeminiCallCount();
        int externalAtStart = externalCache.liveCalls();
        System.out.println("[eval] database=" + db + " queries=" + queries.size() + " modes=" + modes
                + " rewrites=" + REWRITES.toAbsolutePath() + " retryLlmErrors=" + retryLlmErrors
                + " requireReplay=" + requireReplay + " externalMode=" + externalCache.mode());

        if (requireReplay && modes.contains(Mode.FULL)
                && externalCache.mode() != ExternalResponseCache.Mode.REPLAY) {
            throw new IllegalStateException("requireReplay with FULL needs -Deval.external.mode=replay (mode is "
                    + externalCache.mode() + ")");
        }
        if (requireReplay) {
            List<String> pending = queries.stream()
                    .filter(q -> "llm_error".equals(queryService.rewriteReason(q.text())))
                    .map(Query::id).toList();
            if (!pending.isEmpty()) {
                throw new IllegalStateException("Replay run refused: llm_error records present: " + pending);
            }
        }

        Map<Mode, List<Row>> rows = new EnumMap<>(Mode.class);
        for (Mode m : modes) rows.put(m, new ArrayList<>());
        List<Double> rewriteMs = new ArrayList<>();
        Map<String, List<ExternalSourceEvents.Event>> externalByQuery = new LinkedHashMap<>();

        try {
            if (retryLlmErrors) retryLlmErrors(queries);

            // Warm-up (discarded) for local modes only: ONNX init, JIT, DB buffers.
            if (modes.stream().anyMatch(m -> m != Mode.FULL)) {
                for (Query q : queries.subList(0, Math.min(WARMUP_QUERIES, queries.size()))) {
                    Prep p = prepare(q);
                    for (Mode m : modes) if (m != Mode.FULL) runLocal(m, p);
                }
            }

            for (Query q : queries) {
                Prep p = prepare(q);   // replays the recorded rewrite (no Gemini call for recorded queries)
                rewriteMs.add(p.rewriteMs());
                for (Mode m : modes) {
                    if (m == Mode.FULL) {
                        rows.get(m).add(runFullWithExternalPolicy(q));   // its enhanceQuery call replays the same record
                        externalByQuery.put(q.id(), lastExternal);
                    } else {
                        rows.get(m).add(runLocal(m, p));
                    }
                }
                System.out.println("[eval] " + q.id() + " done");
                externalCache.save();   // no-op unless recording
                Thread.sleep(500);
            }
        } finally {
            queryService.saveRewriteReplay();   // successes so far are kept even if the run stops
            externalCache.save();
        }

        // LLM-eligible = multi-word queries (single-word queries use the deterministic cleaner by design).
        long eligible = queries.stream().filter(q -> q.text().trim().split("\\s+").length > 1).count();
        int fallbacks = (int) queries.stream().filter(q -> queryService.wasRewriteFallback(q.text())).count();
        int geminiCalls = queryService.getGeminiCallCount() - callsAtStart;
        System.out.println("[eval] rewrite llm_error records: " + fallbacks + " of " + eligible
                + " LLM-eligible queries; Gemini HTTP calls this run: " + geminiCalls);
        Long books = jdbcTemplate.queryForObject("SELECT count(*) FROM books", Long.class);
        Long withEmb = jdbcTemplate.queryForObject("SELECT count(*) FROM books WHERE embedding IS NOT NULL", Long.class);
        String corpus = String.format(Locale.US, "Corpus: %d books in `books`; %d with embedding (%.1f%%).",
                books, withEmb, books == 0 ? 0.0 : 100.0 * withEmb / books);
        writeEvaluationOutputs(queries, rows, rewriteMs, fallbacks, (int) eligible, corpus);
        int externalCalls = externalCache.liveCalls() - externalAtStart;
        System.out.println("[eval] live external HTTP attempts this run: " + externalCalls
                + " (external mode " + externalCache.mode() + ", cached entries " + externalCache.entryCount() + ")");
        writeExternalReport(queries, externalByQuery, geminiCalls, externalCalls);
        if (requireReplay && geminiCalls != 0) {
            throw new IllegalStateException("Replay run made " + geminiCalls + " Gemini calls; expected 0.");
        }
        if (requireReplay && externalCalls != 0) {
            throw new IllegalStateException("Replay run made " + externalCalls + " external HTTP calls; expected 0.");
        }
    }

    /**
     * External policy for FULL. OFF: one run, unchanged. RECORD: a query with any Google/Open Library event is
     * re-run after backoff (successful responses are already cached, so only failed calls are repeated); after
     * MAX_RETRY_ATTEMPTS it STOPs. REPLAY: any event is a STOP (no live calls are expected).
     */
    private Row runFullWithExternalPolicy(Query q) throws InterruptedException {
        ExternalResponseCache.Mode mode = externalCache.mode();
        for (int attempt = 1; ; attempt++) {
            Row row = runFull(q);
            if (lastExternal.isEmpty() || mode == ExternalResponseCache.Mode.OFF) {
                return row;
            }
            String summary = lastExternal.stream()
                    .map(e -> e.source() + " " + e.kind() + " (" + e.detail() + ")")
                    .collect(Collectors.joining("; "));
            if (mode == ExternalResponseCache.Mode.REPLAY || attempt >= MAX_RETRY_ATTEMPTS) {
                throw new IllegalStateException("STOP: " + q.id() + " still has external failures after "
                        + attempt + " attempt(s) (" + mode + "): " + summary);
            }
            long wait = backoffMs(summary, attempt);
            System.out.println("[external] " + q.id() + " attempt " + attempt + " had failures; waiting "
                    + wait + " ms: " + summary);
            Thread.sleep(wait);
        }
    }

    /**
     * Retry phase (harness only): re-attempts every llm_error query, paced, with Retry-After or backoff.
     * Successful retries overwrite the error record. A query that still fails after MAX_RETRY_ATTEMPTS
     * stops the run; its error record is left as is (nothing new is recorded).
     */
    private void retryLlmErrors(List<Query> queries) throws InterruptedException {
        int retried = 0;
        for (Query q : queries) {
            if (!"llm_error".equals(queryService.rewriteReason(q.text()))) continue;
            retried++;
            boolean ok = false;
            String detail = "";
            for (int attempt = 1; attempt <= MAX_RETRY_ATTEMPTS && !ok; attempt++) {
                paceGemini();
                queryService.enhanceQuery(q.text());
                ok = !"llm_error".equals(queryService.rewriteReason(q.text()));
                if (ok) break;
                detail = String.valueOf(queryService.rewriteDetail(q.text()));
                System.out.println("[retry] " + q.id() + " attempt " + attempt + " failed: " + detail);
                if (attempt < MAX_RETRY_ATTEMPTS) Thread.sleep(backoffMs(detail, attempt));
            }
            if (!ok) {
                throw new IllegalStateException("STOP: " + q.id() + " ('" + q.text() + "') still llm_error after "
                        + MAX_RETRY_ATTEMPTS + " attempts (" + detail + "). Not recorded; run stopped.");
            }
            System.out.println("[retry] " + q.id() + " recorded as " + queryService.rewriteReason(q.text()));
        }
        System.out.println("[retry] llm_error queries retried: " + retried);
    }

    /** Waits so that consecutive Gemini HTTP attempts are at least GEMINI_GAP_MS apart. */
    private static void paceGemini() throws InterruptedException {
        long wait = lastGeminiCallMs + GEMINI_GAP_MS - System.currentTimeMillis();
        if (wait > 0) Thread.sleep(wait);
        lastGeminiCallMs = System.currentTimeMillis();
    }

    /** Retry-After seconds from the recorded detail if present, else exponential backoff 15s, 30s, ... */
    static long backoffMs(String detail, int attempt) {
        Matcher m = RETRY_AFTER.matcher(detail == null ? "" : detail);
        long ms = m.find() ? Long.parseLong(m.group(1)) * 1000L : 15_000L << (attempt - 1);
        return Math.min(Math.max(ms, GEMINI_GAP_MS), MAX_BACKOFF_MS);
    }

    /** Per-query external failures (Google Books, Open Library) for FULL runs. Report only. */
    private void writeExternalReport(List<Query> queries, Map<String, List<ExternalSourceEvents.Event>> byQuery,
                                     int geminiCalls, int externalCalls) throws IOException {
        Map<String, String> textById = new HashMap<>();
        for (Query q : queries) textById.put(q.id(), q.text());
        StringBuilder csv = new StringBuilder("query_id,query,source,kind,detail\n");
        StringBuilder md = new StringBuilder("\n## External source failures (FULL)\n\n");
        List<String> rowsMd = new ArrayList<>();
        for (Query q : queries) {
            List<ExternalSourceEvents.Event> ev = byQuery.getOrDefault(q.id(), List.of());
            if (ev.isEmpty()) continue;
            for (ExternalSourceEvents.Event e : ev) {
                csv.append(csvCell(q.id())).append(',').append(csvCell(textById.get(q.id()))).append(',')
                   .append(csvCell(e.source())).append(',').append(csvCell(e.kind())).append(',')
                   .append(csvCell(e.detail())).append('\n');
            }
            rowsMd.add("| " + q.id() + " | " + q.text() + " | " + ev.stream()
                    .map(e -> e.source() + " " + e.kind() + " (" + e.detail() + ")")
                    .collect(java.util.stream.Collectors.joining("; ")) + " |");
        }
        Files.writeString(OUT.resolve("external_failures.csv"), csv.toString());
        md.append("Queries with at least one Google Books or Open Library failure or timeout: **")
          .append(rowsMd.size()).append(" of ").append(queries.size()).append("**.\n\n");
        md.append("Gemini HTTP calls in this run: ").append(geminiCalls).append("\n\n");
        md.append("Live external HTTP attempts in this run: ").append(externalCalls)
          .append(" (external mode ").append(externalCache.mode()).append(", cached responses ")
          .append(externalCache.entryCount()).append(")\n\n");
        if (!rowsMd.isEmpty()) {
            md.append("| Query ID | Query | External events |\n|---|---|---|\n");
            rowsMd.forEach(r -> md.append(r).append('\n'));
        }
        Files.writeString(OUT.resolve("evaluation_summary.md"), md.toString(),
                java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
        System.out.println("[eval] external-failure flagged queries: " + rowsMd.size() + " of " + queries.size());
    }

    private static String csvCell(String v) {
        return "\"" + (v == null ? "" : v.replace("\"", "\"\"")) + "\"";
    }

    // =====================================================================
    // Benchmarks: (a) sequential vs parallel external, (b) cache miss vs hit,
    //             (c) alpha sweep on local hybrid rerank
    // =====================================================================
    @Test
    public void runBenchmarks() throws Exception {
        Files.createDirectories(OUT);
        requireDatabase();
        requireEvaluationConfig();
        queryService.enableRewriteReplay(REWRITES);
        List<Query> queries = loadQueries();
        StringBuilder md = new StringBuilder();
        StringBuilder csv = new StringBuilder("benchmark,key,value\n");
        md.append("# Benchmarks\n\nGenerated ").append(LocalDateTime.now()).append("\n\n");
        md.append("Config: ").append(searchProperties).append("\n\n");

        // ---- (a) external sequential vs parallel ----
        List<Double> seqMs = new ArrayList<>();
        List<Double> parMs = new ArrayList<>();
        List<Double> pairRatio = new ArrayList<>();
        int seqErr = 0, parErr = 0;
        for (int i = 0; i < queries.size(); i++) {
            String text = queries.get(i).text();
            double s, p;
            // Alternate order per query to reduce warm-up / network-state bias.
            if (i % 2 == 0) {
                double[] a = timeSequential(text); double[] b = timeParallel(text);
                s = a[0]; p = b[0]; seqErr += (int) a[1]; parErr += (int) b[1];
            } else {
                double[] b = timeParallel(text); double[] a = timeSequential(text);
                s = a[0]; p = b[0]; seqErr += (int) a[1]; parErr += (int) b[1];
            }
            seqMs.add(s); parMs.add(p);
            if (p > 0) pairRatio.add(s / p);
            Thread.sleep(500);
        }
        md.append("## (a) External APIs: sequential (Google then Open Library) vs parallel (`searchGoogleAndOpenLib`)\n\n");
        md.append("Order alternated per query. Sequential path has no timeouts; parallel path uses the production 5s/15s timeouts.\n\n");
        md.append("| Path | n | p50 ms | p95 ms | mean ms | errors |\n|---|---|---|---|---|---|\n");
        md.append(benchRow("Sequential", seqMs, seqErr)).append(benchRow("Parallel", parMs, parErr));
        md.append("\nMedian of per-query paired ratio (seq/par): ").append(fmt(percentile(pairRatio, 0.5))).append("\n\n");
        csv.append(String.format(Locale.US, "external_seq,p50_ms,%.1f%n", percentile(seqMs, 0.5)));
        csv.append(String.format(Locale.US, "external_seq,p95_ms,%.1f%n", percentile(seqMs, 0.95)));
        csv.append(String.format(Locale.US, "external_par,p50_ms,%.1f%n", percentile(parMs, 0.5)));
        csv.append(String.format(Locale.US, "external_par,p95_ms,%.1f%n", percentile(parMs, 0.95)));
        csv.append(String.format(Locale.US, "external_par,median_paired_ratio_seq_over_par,%.4f%n", percentile(pairRatio, 0.5)));

        // ---- (b) searchFastSources cache miss vs hit ----
        List<Double> missMs = new ArrayList<>();
        List<Double> hitMsCached = new ArrayList<>();
        List<Double> hitMsCachedSc = new ArrayList<>();
        int cachedCount = 0, scCount = 0, scCachedCount = 0, missErr = 0;
        for (Query q : queries) {
            clearSearchCache();
            long before = bookService.getShortCircuitCount();
            long t0 = System.nanoTime();
            boolean missFailed = false;
            try { bookService.searchFastSources(q.text()); } catch (RuntimeException e) { missFailed = true; missErr++; }
            double miss = (System.nanoTime() - t0) / 1e6;
            boolean sc = bookService.getShortCircuitCount() > before;
            if (sc) scCount++;
            if (!missFailed) missMs.add(miss);

            Cache cache = cacheManager.getCache(CACHE_NAME);
            boolean cachedBeforeHit = cache != null && cache.get(q.text()) != null;
            t0 = System.nanoTime();
            try { bookService.searchFastSources(q.text()); } catch (RuntimeException e) { missErr++; }
            double hit = (System.nanoTime() - t0) / 1e6;
            if (cachedBeforeHit) {
                cachedCount++;
                hitMsCached.add(hit);
                if (sc) { scCachedCount++; hitMsCachedSc.add(hit); }
            }
            Thread.sleep(500);
        }
        md.append("## (b) `searchFastSources` cache miss vs hit\n\n");
        md.append("Miss = cache cleared, then one call. Hit = immediate second call. A hit is only counted when the cache entry is present before the second call (the async eviction after external persistence can remove it for non-short-circuit queries).\n\n");
        md.append("| Series | n | p50 ms | p95 ms | mean ms |\n|---|---|---|---|---|\n");
        md.append(String.format(Locale.US, "| Miss (all queries) | %d | %s | %s | %s |%n", missMs.size(),
                fmt1(percentile(missMs, 0.5)), fmt1(percentile(missMs, 0.95)), fmt1(mean(missMs))));
        md.append(String.format(Locale.US, "| Hit (entry present before 2nd call) | %d | %s | %s | %s |%n", hitMsCached.size(),
                fmt1(percentile(hitMsCached, 0.5)), fmt1(percentile(hitMsCached, 0.95)), fmt1(mean(hitMsCached))));
        md.append(String.format(Locale.US, "| Hit, short-circuit queries only | %d | %s | %s | %s |%n", hitMsCachedSc.size(),
                fmt1(percentile(hitMsCachedSc, 0.5)), fmt1(percentile(hitMsCachedSc, 0.95)), fmt1(mean(hitMsCachedSc))));
        md.append(String.format(Locale.US, "%nShort-circuit queries on miss: %d / %d. Hits with entry present: %d / %d. Errors: %d.%n%n",
                scCount, queries.size(), cachedCount, queries.size(), missErr));
        csv.append(String.format(Locale.US, "cache_miss,p50_ms,%.1f%n", percentile(missMs, 0.5)));
        csv.append(String.format(Locale.US, "cache_hit_present,p50_ms,%.1f%n", percentile(hitMsCached, 0.5)));
        csv.append(String.format(Locale.US, "cache_hit_present,n,%d%n", hitMsCached.size()));
        csv.append(String.format(Locale.US, "cache_hit_sc,p50_ms,%.1f%n", percentile(hitMsCachedSc, 0.5)));
        csv.append(String.format(Locale.US, "cache_hit_sc,n,%d%n", hitMsCachedSc.size()));
        csv.append(String.format(Locale.US, "short_circuit_on_miss,count,%d%n", scCount));

        // ---- (c) alpha sweep: stratified dev/test split; alpha chosen on dev only ----
        Set<String> devIds = devIds(queries, SPLIT_SEED);
        Map<Double, Map<String, Row>> sweep = new LinkedHashMap<>();
        for (double a : SWEEP_ALPHAS) sweep.put(a, new LinkedHashMap<>());
        for (Query q : queries) {
            Prep p = prepare(q);
            Cand c = candidates(p, p.rewritten());
            for (double a : SWEEP_ALPHAS) {
                List<Book> ranked = BookUtils.reRankLocal(new ArrayList<>(c.books()), c.vector(),
                        q.text(), p.rewritten(), a, searchProperties.lexicalFilterEnabled());
                sweep.get(a).put(q.id(), makeRow(q, Mode.HYBRID_LOCAL_REWRITE,
                        titlesOf(ranked, Book::getTitle), 0, false, null));
            }
            Thread.sleep(200);
        }
        List<Query> devQ = queries.stream().filter(q -> devIds.contains(q.id())).toList();
        List<Query> testQ = queries.stream().filter(q -> !devIds.contains(q.id())).toList();
        Map<Double, Scores> devS = new LinkedHashMap<>(), testS = new LinkedHashMap<>(), allS = new LinkedHashMap<>();
        for (double a : SWEEP_ALPHAS) {
            devS.put(a, meanScores(rowsFor(sweep.get(a), devQ)));
            testS.put(a, meanScores(rowsFor(sweep.get(a), testQ)));
            allS.put(a, meanScores(rowsFor(sweep.get(a), queries)));
        }
        // Selection uses DEV ONLY: max dev NDCG@10, ties broken by closeness to the default alpha.
        double chosen = SWEEP_ALPHAS[0];
        for (double a : SWEEP_ALPHAS) {
            int cmp = Double.compare(devS.get(a).ndcg10(), devS.get(chosen).ndcg10());
            if (cmp > 0 || (cmp == 0 && Math.abs(a - DEFAULT_ALPHA_REF) < Math.abs(chosen - DEFAULT_ALPHA_REF))) {
                chosen = a;
            }
        }

        md.append("## (c) Alpha sweep (local hybrid rerank only; candidates precomputed per query; rewrite replayed)\n\n");
        md.append("Lexical filter kept at configured value. FULL mode also uses alpha for its short-circuit path and external rerank; this sweep does not cover that.\n\n");
        md.append(String.format(Locale.US, "Split: stratified by group, seed %d. Dev n=%d, test n=%d. Alpha selected on **dev** (max NDCG@10; ties to 0.70). Test is reported once, at the chosen alpha.%n%n",
                SPLIT_SEED, devQ.size(), testQ.size()));
        md.append("| alpha | dev NDCG@10 | dev MRR | dev P@10 | test NDCG@10 | test MRR | test P@10 | all-45 NDCG@10 | all-45 MRR | all-45 P@10 |\n");
        md.append("|---|---|---|---|---|---|---|---|---|---|\n");
        for (double a : SWEEP_ALPHAS) {
            Scores d = devS.get(a), t = testS.get(a), al = allS.get(a);
            md.append(String.format(Locale.US, "| %.1f | %s | %s | %s | %s | %s | %s | %s | %s | %s |%n", a,
                    fmt(d.ndcg10()), fmt(d.mrr()), fmt(d.p10()), fmt(t.ndcg10()), fmt(t.mrr()), fmt(t.p10()),
                    fmt(al.ndcg10()), fmt(al.mrr()), fmt(al.p10())));
            csv.append(String.format(Locale.US, "alpha_sweep,%.1f,dev_ndcg10=%.4f,test_ndcg10=%.4f,all_ndcg10=%.4f,test_mrr=%.4f,all_mrr=%.4f%n",
                    a, d.ndcg10(), t.ndcg10(), al.ndcg10(), t.mrr(), al.mrr()));
        }
        Scores testChosen = testS.get(chosen), testDefault = testS.get(DEFAULT_ALPHA_REF);
        md.append(String.format(Locale.US, "%nSelected alpha (dev): **%.1f**. Test NDCG@10 at selected %s vs default 0.70 %s (delta %+.4f). Test MRR at selected %s vs 0.70 %s.%n%n",
                chosen, fmt(testChosen.ndcg10()), fmt(testDefault.ndcg10()), testChosen.ndcg10() - testDefault.ndcg10(),
                fmt(testChosen.mrr()), fmt(testDefault.mrr())));
        csv.append(String.format(Locale.US, "alpha_selected,%.1f,test_ndcg10=%.4f,default_test_ndcg10=%.4f%n",
                chosen, testChosen.ndcg10(), testDefault.ndcg10()));
        new ObjectMapper().writerWithDefaultPrettyPrinter().writeValue(OUT.resolve("alpha_split.json").toFile(),
                Map.of("seed", SPLIT_SEED, "dev", devQ.stream().map(Query::id).sorted().toList(),
                        "test", testQ.stream().map(Query::id).sorted().toList()));
        queryService.saveRewriteReplay();
        md.append("Sensitivity: the all-45 column is descriptive only (it includes the dev queries used for selection).\n\n");

        md.append("\nSanity: alpha=").append(searchProperties.alpha())
          .append(" row should equal HYBRID_LOCAL_REWRITE in evaluation_summary.md when the config alpha is 0.70 (same code path).\n");

        Files.writeString(OUT.resolve("benchmarks.md"), md.toString(), StandardCharsets.UTF_8);
        Files.writeString(OUT.resolve("benchmarks.csv"), csv.toString(), StandardCharsets.UTF_8);
        System.out.println(md);
    }

    // =====================================================================
    // Alpha sweep: HYBRID_LOCAL_NO_REWRITE only. No Gemini and no external HTTP calls.
    // Alpha is chosen on the dev split only; the test split is reported once, at that alpha.
    // Run: mvn test -Dtest=EvaluationRunner#runAlphaSweep -Deval.out=target/eval/alpha
    // =====================================================================
    @Test
    public void runAlphaSweep() throws Exception {
        Files.createDirectories(OUT);
        requireDatabase();
        requireEvaluationConfig();
        List<Query> queries = loadQueries();
        Set<String> devIds = devIds(queries, SPLIT_SEED);
        List<Query> devQ = queries.stream().filter(q -> devIds.contains(q.id())).toList();
        List<Query> testQ = queries.stream().filter(q -> !devIds.contains(q.id())).toList();

        Map<Double, Map<String, Row>> sweep = new LinkedHashMap<>();
        for (double a : SWEEP_ALPHAS) sweep.put(a, new LinkedHashMap<>());
        Map<String, Row> production = new LinkedHashMap<>();   // production rankLocal at the configured alpha
        for (Query q : queries) {
            String cleaned = queryService.cleanQueryForAPI(q.text().trim());
            Prep p = new Prep(q, BookUtils.normalize(q.text()), cleaned, null, 0);
            Cand c = candidates(p, cleaned);
            for (double a : SWEEP_ALPHAS) {
                List<Book> ranked = BookUtils.reRankLocal(new ArrayList<>(c.books()), c.vector(),
                        q.text(), cleaned, a, searchProperties.lexicalFilterEnabled());
                sweep.get(a).put(q.id(), makeRow(q, Mode.HYBRID_LOCAL_NO_REWRITE,
                        titlesOf(ranked, Book::getTitle), 0, false, null));
            }
            production.put(q.id(), makeRow(q, Mode.HYBRID_LOCAL_NO_REWRITE,
                    titlesOf(rankLocal(p, cleaned), Book::getTitle), 0, false, null));
            Thread.sleep(200);
        }

        Map<Double, Scores> devS = new LinkedHashMap<>(), testS = new LinkedHashMap<>(), allS = new LinkedHashMap<>();
        for (double a : SWEEP_ALPHAS) {
            devS.put(a, meanScores(rowsFor(sweep.get(a), devQ)));
            testS.put(a, meanScores(rowsFor(sweep.get(a), testQ)));
            allS.put(a, meanScores(rowsFor(sweep.get(a), queries)));
        }
        // Selection uses DEV ONLY: max dev NDCG@10, ties broken by closeness to the default alpha.
        double chosen = SWEEP_ALPHAS[0];
        for (double a : SWEEP_ALPHAS) {
            int cmp = Double.compare(devS.get(a).ndcg10(), devS.get(chosen).ndcg10());
            if (cmp > 0 || (cmp == 0 && Math.abs(a - DEFAULT_ALPHA_REF) < Math.abs(chosen - DEFAULT_ALPHA_REF))) {
                chosen = a;
            }
        }
        Scores prodAll = meanScores(new ArrayList<>(production.values()));

        StringBuilder md = new StringBuilder("# Alpha sweep (HYBRID_LOCAL_NO_REWRITE)\n\n");
        StringBuilder csv = new StringBuilder("benchmark,key,value\n");
        md.append("Generated ").append(LocalDateTime.now()).append("\n\n");
        md.append("Config: ").append(searchProperties).append("\n\n");
        md.append("Retrieval: production semantic + keyword union, then `BookUtils.reRankLocal` with the swept alpha. Query = cleaned original text (no Gemini rewrite). No external API calls. Lexical filter: ")
          .append(searchProperties.lexicalFilterEnabled()).append(".\n\n");
        md.append(String.format(Locale.US, "Split: stratified by group, seed %d. Dev n=%d, test n=%d. Alpha selected on **dev** only (max NDCG@10; ties to 0.70). Test is reported once, at the selected alpha.%n%n",
                SPLIT_SEED, devQ.size(), testQ.size()));
        md.append("| alpha | dev NDCG@10 | dev MRR | dev P@10 | test NDCG@10 | test MRR | test P@10 | all-45 NDCG@10 | all-45 MRR | all-45 P@10 |\n");
        md.append("|---|---|---|---|---|---|---|---|---|---|\n");
        for (double a : SWEEP_ALPHAS) {
            Scores d = devS.get(a), t = testS.get(a), al = allS.get(a);
            md.append(String.format(Locale.US, "| %.1f | %s | %s | %s | %s | %s | %s | %s | %s | %s |%n", a,
                    fmt(d.ndcg10()), fmt(d.mrr()), fmt(d.p10()), fmt(t.ndcg10()), fmt(t.mrr()), fmt(t.p10()),
                    fmt(al.ndcg10()), fmt(al.mrr()), fmt(al.p10())));
            csv.append(String.format(Locale.US, "alpha_sweep,%.1f,dev_ndcg10=%.4f,test_ndcg10=%.4f,all_ndcg10=%.4f,test_mrr=%.4f,all_mrr=%.4f%n",
                    a, d.ndcg10(), t.ndcg10(), al.ndcg10(), t.mrr(), al.mrr()));
        }
        Scores testChosen = testS.get(chosen), testDefault = testS.get(DEFAULT_ALPHA_REF);
        md.append(String.format(Locale.US, "%nSelected alpha (dev): **%.1f**. Test NDCG@10 at selected %s vs 0.70 %s (delta %+.4f). Test MRR at selected %s vs 0.70 %s.%n%n",
                chosen, fmt(testChosen.ndcg10()), fmt(testDefault.ndcg10()), testChosen.ndcg10() - testDefault.ndcg10(),
                fmt(testChosen.mrr()), fmt(testDefault.mrr())));
        csv.append(String.format(Locale.US, "alpha_selected,%.1f,test_ndcg10=%.4f,default_test_ndcg10=%.4f%n",
                chosen, testChosen.ndcg10(), testDefault.ndcg10()));
        md.append("Sensitivity: the all-45 column is descriptive only (it includes the dev queries used for selection).\n\n");
        md.append(String.format(Locale.US, "Cross-check: production `rankLocal` at config alpha %.2f, all-45 NDCG@10 = %s, MRR = %s. The sweep row at 0.70 should match when the config alpha is 0.70.%n",
                searchProperties.alpha(), fmt(prodAll.ndcg10()), fmt(prodAll.mrr())));
        csv.append(String.format(Locale.US, "production_all,%.2f,ndcg10=%.4f,mrr=%.4f%n",
                searchProperties.alpha(), prodAll.ndcg10(), prodAll.mrr()));

        Files.writeString(OUT.resolve("alpha_sweep.md"), md.toString(), StandardCharsets.UTF_8);
        Files.writeString(OUT.resolve("alpha_sweep.csv"), csv.toString(), StandardCharsets.UTF_8);
        new ObjectMapper().writerWithDefaultPrettyPrinter().writeValue(OUT.resolve("alpha_split.json").toFile(),
                Map.of("seed", SPLIT_SEED,
                        "dev", devQ.stream().map(Query::id).sorted().toList(),
                        "test", testQ.stream().map(Query::id).sorted().toList()));
        System.out.println(md);
    }

    // =====================================================================
    // Mode implementations
    // =====================================================================
    private Prep prepare(Query q) {
        String cleaned = queryService.cleanQueryForAPI(q.text().trim());
        long t0 = System.nanoTime();
        String rewritten = queryService.enhanceQuery(q.text());
        double rewriteMs = (System.nanoTime() - t0) / 1e6;
        return new Prep(q, BookUtils.normalize(q.text()), cleaned, rewritten, rewriteMs);
    }

    private Row runLocal(Mode mode, Prep p) {
        Query q = p.q();
        return timed(mode, q, () -> switch (mode) {
            case FTS_ONLY -> titlesOf(bookService.searchLocalKeyword(p.normalized()), Book::getTitle);
            case SEMANTIC_ONLY -> titlesOf(semanticOnly(p.rewritten()), Book::getTitle);
            case HYBRID_LOCAL_NO_REWRITE -> titlesOf(rankLocal(p, p.cleaned()), Book::getTitle);
            case HYBRID_LOCAL_REWRITE -> titlesOf(rankLocal(p, p.rewritten()), Book::getTitle);
            default -> throw new IllegalStateException("not a local mode: " + mode);
        });
    }

    /** Production-equivalent hybrid retrieval: semantic + keyword union, then reRankLocal. Timed excluding rewrite. */
    private List<Book> rankLocal(Prep p, String apiQuery) {
        Cand c = candidates(p, apiQuery);
        return BookUtils.reRankLocal(new ArrayList<>(c.books()), c.vector(), p.q().text(), apiQuery,
                searchProperties.alpha(), searchProperties.lexicalFilterEnabled());
    }

    private Cand candidates(Prep p, String apiQuery) {
        float[] vec = embeddingService.createEmbedding(apiQuery);
        List<Book> sem = bookService.searchLocalSemantic(apiQuery, vec);
        List<Book> kw = bookService.searchLocalKeyword(p.normalized());
        Map<Integer, Book> union = new HashMap<>();
        for (Book b : kw) union.put(b.getId(), b);
        for (Book b : sem) union.put(b.getId(), b);
        return new Cand(vec, new ArrayList<>(union.values()));
    }

    /**
     * Pure semantic ranking: take the DB's top-30 ANN candidates (same LIMIT as production),
     * then sort by cosine similarity computed here. No distance threshold is applied in this mode.
     */
    private List<Book> semanticOnly(String apiQuery) {
        float[] vec = embeddingService.createEmbedding(apiQuery);
        if (vec == null) return List.of();
        float[] n = BookUtils.normalizeVector(vec);
        String vs = "[" + IntStream.range(0, n.length)
                .mapToObj(i -> String.format(Locale.US, "%.8f", n[i]))
                .collect(Collectors.joining(",")) + "]";
        List<Object[]> raw = bookRepository.findSemanticMatches(vs);
        List<Integer> ids = raw.stream().map(r -> Math.toIntExact(((Number) r[0]).longValue())).toList();
        if (ids.isEmpty()) return List.of();
        Map<Integer, Book> byId = bookRepository.findAllById(ids).stream()
                .collect(Collectors.toMap(Book::getId, b -> b, (a, b) -> a));
        List<Book> books = ids.stream().map(byId::get).filter(Objects::nonNull).toList();
        return books.stream()
                .sorted(Comparator.comparingDouble((Book b) -> -cosine(vec, b.getEmbedding())))
                .toList();
    }

    private static double cosine(float[] q, float[] b) {
        if (q == null || b == null || b.length != q.length) return 0.0;
        return BookUtils.cosineSimilarity(q, b);
    }

    /** Production FULL path: searchFastSources with the cache cleared. Includes its own rewrite call. */
    private Row runFull(Query q) {
        clearSearchCache();
        ExternalSourceEvents.drain();   // drop events from earlier calls
        long before = bookService.getShortCircuitCount();
        Row r = timed(Mode.FULL, q, () -> {
            BookSearchResponse resp = bookService.searchFastSources(q.text());
            List<String> titles = new ArrayList<>();
            titles.addAll(titlesOf(resp.getLocalResults(), Book::getTitle));
            titles.addAll(titlesOf(resp.getGoogleBookResults(), GoogleBookDto::getTitle));
            titles.addAll(titlesOf(resp.getOpenLibraryBookResults(), OpenLibraryBookDto::getTitle));
            return titles;
        });
        lastExternal = ExternalSourceEvents.drain();
        boolean sc = bookService.getShortCircuitCount() > before;
        return new Row(r.q(), r.mode(), r.titles(), r.s(), r.ms(), sc, r.error());
    }

    /** Timed (external) calls for the parallel vs sequential benchmark. Returns {ms, errorFlag}. */
    private double[] timeSequential(String text) {
        long t0 = System.nanoTime();
        try {
            googleBookService.searchGoogleBooks(text);
            openLibraryService.searchOpenLibraryBooks(text);
            return new double[]{(System.nanoTime() - t0) / 1e6, 0};
        } catch (RuntimeException e) {
            return new double[]{(System.nanoTime() - t0) / 1e6, 1};
        }
    }

    private double[] timeParallel(String text) {
        long t0 = System.nanoTime();
        try {
            ExternalSearchResults r = bookService.searchGoogleAndOpenLib(text);
            return new double[]{(System.nanoTime() - t0) / 1e6, 0};
        } catch (RuntimeException e) {
            return new double[]{(System.nanoTime() - t0) / 1e6, 1};
        }
    }

    private void clearSearchCache() {
        Cache c = cacheManager.getCache(CACHE_NAME);
        if (c != null) c.clear();
    }

    private Row timed(Mode mode, Query q, Supplier<List<String>> work) {
        long t0 = System.nanoTime();
        try {
            List<String> titles = work.get();
            double ms = (System.nanoTime() - t0) / 1e6;
            return makeRow(q, mode, titles, ms, false, null);
        } catch (RuntimeException e) {
            double ms = (System.nanoTime() - t0) / 1e6;
            System.err.println("[eval] " + mode + " query " + q.id() + " failed: " + e);
            return makeRow(q, mode, List.of(), ms, false, e.toString());
        }
    }

    private Row makeRow(Query q, Mode mode, List<String> titles, double ms, boolean sc, String err) {
        return new Row(q, mode, titles, score(titles, q), ms, sc, err);
    }

    // =====================================================================
    // Metrics (identical to SearchEvaluator)
    // =====================================================================
    static Scores score(List<String> results, Query q) {
        Set<String> rel = q.relevantTitles();
        List<String> d = dedupe(results, rel);
        return new Scores(
                precisionAtK(d, rel, 5), precisionAtK(d, rel, 10),
                recallAtK(d, rel, 5, q.relevantCount()), recallAtK(d, rel, 10, q.relevantCount()),
                ndcgAtK(d, q.relevance(), 5), ndcgAtK(d, q.relevance(), 10),
                reciprocalRank(d, rel));
    }

    static List<String> dedupe(List<String> results, Set<String> relevant) {
        Set<String> seen = new HashSet<>();
        List<String> out = new ArrayList<>();
        for (String t : results) {
            if (relevant.contains(t)) {
                if (seen.contains(t)) continue;
                seen.add(t);
            }
            out.add(t);
        }
        return out;
    }

    static double precisionAtK(List<String> results, Set<String> relevant, int k) {
        int hits = 0;
        for (int i = 0; i < Math.min(k, results.size()); i++) if (relevant.contains(results.get(i))) hits++;
        return (double) hits / k;
    }

    static double recallAtK(List<String> results, Set<String> relevant, int k, int totalRelevant) {
        if (totalRelevant == 0) return 0;
        int hits = 0;
        for (int i = 0; i < Math.min(k, results.size()); i++) if (relevant.contains(results.get(i))) hits++;
        return (double) hits / totalRelevant;
    }

    static double reciprocalRank(List<String> results, Set<String> relevant) {
        for (int i = 0; i < results.size(); i++) if (relevant.contains(results.get(i))) return 1.0 / (i + 1);
        return 0;
    }

    static double ndcgAtK(List<String> results, Map<String, Integer> rel, int k) {
        double dcg = 0;
        for (int i = 0; i < Math.min(k, results.size()); i++) {
            int r = rel.getOrDefault(results.get(i), 0);
            if (r > 0) dcg += (Math.pow(2, r) - 1) / (Math.log(i + 2) / Math.log(2));
        }
        List<Integer> rels = new ArrayList<>(rel.values());
        rels.sort(Comparator.reverseOrder());
        double idcg = 0;
        for (int i = 0; i < Math.min(k, rels.size()); i++) {
            int r = rels.get(i);
            if (r > 0) idcg += (Math.pow(2, r) - 1) / (Math.log(i + 2) / Math.log(2));
        }
        return idcg == 0 ? 0 : dcg / idcg;
    }

    static String normalizeTitle(String t) {
        if (t == null) return "";
        return t.toLowerCase().replaceAll("[^a-z0-9 ]", "").replaceAll("\\s+", " ").trim();
    }

    static <T> List<String> titlesOf(List<T> items, Function<? super T, String> f) {
        if (items == null) return List.of();
        return items.stream().map(x -> normalizeTitle(f.apply(x))).toList();
    }

    static Scores meanScores(List<Row> rows) {
        if (rows.isEmpty()) return new Scores(0, 0, 0, 0, 0, 0, 0);
        double[] a = new double[7];
        for (Row r : rows) {
            Scores s = r.s();
            a[0] += s.p5(); a[1] += s.p10(); a[2] += s.r5(); a[3] += s.r10();
            a[4] += s.ndcg5(); a[5] += s.ndcg10(); a[6] += s.mrr();
        }
        int n = rows.size();
        return new Scores(a[0] / n, a[1] / n, a[2] / n, a[3] / n, a[4] / n, a[5] / n, a[6] / n);
    }

    static double mean(List<Double> xs) {
        if (xs.isEmpty()) return 0;
        double s = 0; for (double x : xs) s += x; return s / xs.size();
    }

    /** Nearest-rank percentile. */
    static double percentile(List<Double> xs, double p) {
        if (xs.isEmpty()) return 0;
        List<Double> s = new ArrayList<>(xs);
        Collections.sort(s);
        int idx = (int) Math.ceil(p * s.size()) - 1;
        return s.get(Math.max(0, Math.min(s.size() - 1, idx)));
    }

    // =====================================================================
    // Input / output
    // =====================================================================
    private String requireDatabase() {
        String db = jdbcTemplate.queryForObject("SELECT current_database()", String.class);
        if (!EXPECTED_DB.equals(db)) {
            throw new IllegalStateException("Refusing to run: connected to database '" + db
                    + "', expected '" + EXPECTED_DB + "'.");
        }
        return db;
    }

    /** -Deval.modes=FULL,FTS_ONLY (default: all modes). */
    private static Set<Mode> selectedModes() {
        String raw = System.getProperty("eval.modes", "");
        if (raw.isBlank()) return EnumSet.allOf(Mode.class);
        return Arrays.stream(raw.split(",")).map(String::trim).map(Mode::valueOf)
                .collect(Collectors.toCollection(() -> EnumSet.noneOf(Mode.class)));
    }

    /** -Deval.limit=N to run only the first N queries (dry runs). */
    private static List<Query> limited(List<Query> qs) {
        int n = Integer.getInteger("eval.limit", 0);
        return n > 0 && n < qs.size() ? qs.subList(0, n) : qs;
    }

    private void requireEvaluationConfig() {
        if (searchProperties.hydrateExternalResults()) {
            throw new IllegalStateException("Run the evaluation with -Dsearch.hydrate-external-results=false "
                    + "so the database corpus does not change during the run.");
        }
    }

    /** Stratified split by group: ~half of each group goes to dev. Deterministic for a given seed. */
    static Set<String> devIds(List<Query> queries, long seed) {
        Set<String> dev = new HashSet<>();
        Random rnd = new Random(seed);
        Map<String, List<Query>> byGroup = queries.stream()
                .collect(Collectors.groupingBy(Query::group, TreeMap::new, Collectors.toList()));
        for (List<Query> g : byGroup.values()) {
            List<Query> shuffled = new ArrayList<>(g);
            shuffled.sort(Comparator.comparing(Query::id));
            Collections.shuffle(shuffled, rnd);
            int nDev = (shuffled.size() + 1) / 2;
            for (int i = 0; i < nDev; i++) dev.add(shuffled.get(i).id());
        }
        return dev;
    }

    static List<Row> rowsFor(Map<String, Row> byId, List<Query> subset) {
        return subset.stream().map(q -> byId.get(q.id())).filter(Objects::nonNull).toList();
    }

    private List<Query> loadQueries() throws IOException {
        List<Map<String, Object>> gt = new ObjectMapper().readValue(new File(GROUND_TRUTH),
                new TypeReference<List<Map<String, Object>>>() {});
        List<Query> out = new ArrayList<>();
        for (Map<String, Object> e : gt) {
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> books = (List<Map<String, Object>>) e.get("relevant_books");
            Map<String, Integer> relevance = new HashMap<>();
            for (Map<String, Object> b : books) {
                String t = normalizeTitle((String) b.get("title"));
                int r = ((Number) b.get("relevance")).intValue();
                relevance.merge(t, r, Math::max);
            }
            out.add(new Query(String.valueOf(e.get("query_id")), (String) e.get("query"),
                    String.valueOf(e.get("group")), new HashSet<>(relevance.keySet()), relevance, books.size()));
        }
        return out;
    }

    /** Top-10 results with no ground-truth label (normalized title not in the query's relevance map). */
    static double unjudged10(Row r) {
        long judged = r.titles().stream().limit(10)
                .filter(t -> r.q().relevance().containsKey(normalizeTitle(t))).count();
        return Math.min(10, r.titles().size()) - judged;
    }

    /** Same ranked list with unjudged results (normalized title not in the relevance map) removed, then re-scored. */
    static Row condensed(Row r) {
        List<String> judged = r.titles().stream().filter(t -> r.q().relevance().containsKey(t)).toList();
        return new Row(r.q(), r.mode(), judged, score(judged, r.q()), r.ms(), r.shortCircuit(), r.error());
    }

    private static String meanUnjudged(List<Row> r) {
        return r.isEmpty() ? "" : String.format(Locale.US, "%.2f",
                r.stream().mapToDouble(EvaluationRunner::unjudged10).average().orElse(0.0));
    }

    private void writeEvaluationOutputs(List<Query> queries, Map<Mode, List<Row>> rows, List<Double> rewriteMs,
                                        int fallbacks, int eligible, String corpus) throws IOException {
        List<String> groups = queries.stream().map(Query::group).distinct().sorted().toList();
        StringBuilder md = new StringBuilder();
        StringBuilder csv = new StringBuilder("scope,mode,n,p5,p10,r5,r10,ndcg5,ndcg10,mrr,p50_ms,p95_ms,errors,short_circuits\n");

        md.append("# Evaluation results\n\n");
        md.append("Generated ").append(LocalDateTime.now()).append(" | ground truth: `ground_truth_final.json` (")
          .append(queries.size()).append(" queries)\n\n");
        md.append("Config: ").append(searchProperties).append("\n\n");
        md.append(corpus).append("\n\n");
        md.append("Latency: FULL = end-to-end `searchFastSources` (includes its own rewrite, external APIs). Local modes = retrieval only, excluding the rewrite call. Rewrite latency reported separately. Cache cleared before each FULL call.\n\n");

        md.append("## Overall\n\n");
        md.append("| Mode | n | P@5 | P@10 | R@5 | R@10 | NDCG@5 | NDCG@10 | MRR | p50 ms | p95 ms | errors | short-circuits |\n");
        md.append("|---|---|---|---|---|---|---|---|---|---|---|---|---|\n");
        for (Mode m : rows.keySet()) {
            List<Row> r = rows.get(m);
            appendOverall(md, csv, "ALL", m.name(), r);
        }
        md.append(String.format(Locale.US, "| REWRITE (Gemini, separate) | %d | | | | | | | | %s | %s | | |%n",
                rewriteMs.size(), fmt1(percentile(rewriteMs, 0.5)), fmt1(percentile(rewriteMs, 0.95))));
        csv.append(String.format(Locale.US, "ALL,REWRITE,%d,,,,,,,,%.1f,%.1f,,%n",
                rewriteMs.size(), percentile(rewriteMs, 0.5), percentile(rewriteMs, 0.95)));

        md.append("\n## Condensed list (unjudged results removed before scoring)\n\n");
        md.append("Same ranked lists as Overall, with results that have no ground-truth label dropped first; NDCG@10, P@10 and MRR are then computed on the condensed list. P@10 keeps denominator 10, so it is lower when fewer than 10 judged results exist. Full and condensed values are shown side by side.\n\n");
        md.append("| Mode | P@10 full | P@10 condensed | NDCG@10 full | NDCG@10 condensed | MRR full | MRR condensed |\n");
        md.append("|---|---|---|---|---|---|---|\n");
        for (Mode m : rows.keySet()) {
            List<Row> r = rows.get(m);
            Scores full = meanScores(r);
            Scores cond = meanScores(r.stream().map(EvaluationRunner::condensed).toList());
            md.append(String.format(Locale.US, "| %s | %s | %s | %s | %s | %s | %s |%n", m.name(),
                    fmt(full.p10()), fmt(cond.p10()), fmt(full.ndcg10()), fmt(cond.ndcg10()), fmt(full.mrr()), fmt(cond.mrr())));
            csv.append(String.format(Locale.US, "CONDENSED_ALL,%s,%d,,%.4f,,,,%.4f,%.4f,,,,%n",
                    m.name(), r.size(), cond.p10(), cond.ndcg10(), cond.mrr()));
        }
        md.append("\n");

        md.append("\n## Per group\n\n");
        for (String g : groups) {
            md.append("### Group ").append(g).append("\n\n");
            md.append("| Mode | n | P@5 | P@10 | R@5 | R@10 | NDCG@5 | NDCG@10 | MRR | p50 ms | p95 ms | errors | short-circuits |\n");
            md.append("|---|---|---|---|---|---|---|---|---|---|---|---|---|\n");
            for (Mode m : rows.keySet()) {
                List<Row> r = rows.get(m).stream().filter(x -> x.q().group().equals(g)).toList();
                appendOverall(md, csv, "GROUP_" + g, m.name(), r);
            }
            md.append("\n");
        }

        md.append("\n## Unjudged@10 (mean per query: top-10 results with no ground-truth label)\n\n");
        md.append("| Group | ").append(rows.keySet().stream().map(Enum::name).collect(Collectors.joining(" | "))).append(" |\n");
        md.append("|---|").append("---|".repeat(rows.size())).append("\n");
        for (String g : groups) {
            md.append("| ").append(g);
            for (Mode m : rows.keySet()) md.append(" | ").append(meanUnjudged(rows.get(m).stream().filter(x -> x.q().group().equals(g)).toList()));
            md.append(" |\n");
        }
        md.append("| ALL");
        for (Mode m : rows.keySet()) md.append(" | ").append(meanUnjudged(rows.get(m)));
        md.append(" |\n\n");

        md.append("## Notes\n\n");
        md.append("- FULL's rewrite is called once by the harness (for `REWRITE` latency) and again inside `searchFastSources`; Gemini output may differ between calls.\n");
        md.append("- SEMANTIC_ONLY ranks the DB top-30 ANN candidates by cosine similarity computed in Java; no distance threshold is applied.\n");
        md.append("- Errors = exceptions caught per query (scored as empty result list).\n");
        md.append("- LLM rewrite fallbacks: ").append(fallbacks).append(" of ").append(eligible)
          .append(" LLM-eligible queries (multi-word). Fallbacks are recorded and replayed, so every mode sees the same rewrite.\n");

        Files.writeString(OUT.resolve("evaluation_summary.md"), md.toString(), StandardCharsets.UTF_8);
        Files.writeString(OUT.resolve("evaluation_summary.csv"), csv.toString(), StandardCharsets.UTF_8);

        for (Mode m : rows.keySet()) {
            StringBuilder pq = new StringBuilder("qid,group,query,p5,p10,r5,r10,ndcg5,ndcg10,rr,latency_ms,short_circuit,error\n");
            for (Row r : rows.get(m)) {
                Scores s = r.s();
                pq.append(String.format(Locale.US, "%s,%s,\"%s\",%.4f,%.4f,%.4f,%.4f,%.4f,%.4f,%.4f,%.1f,%b,%s%n",
                        r.q().id(), r.q().group(), r.q().text().replace("\"", "\"\""),
                        s.p5(), s.p10(), s.r5(), s.r10(), s.ndcg5(), s.ndcg10(), s.mrr(), r.ms(), r.shortCircuit(),
                        r.error() == null ? "" : r.error().replace(",", ";")));
            }
            Files.writeString(OUT.resolve("per_query_" + m.name() + ".csv"), pq.toString(), StandardCharsets.UTF_8);

            StringBuilder t10 = new StringBuilder("qid,group,rank,title,judged\n");
            for (Row r : rows.get(m)) {
                List<String> top = r.titles();
                for (int i = 0; i < Math.min(10, top.size()); i++) {
                    String t = top.get(i);
                    boolean judged = r.q().relevance().containsKey(normalizeTitle(t));
                    t10.append(r.q().id()).append(',').append(r.q().group()).append(',').append(i + 1).append(',')
                       .append(csvCell(t)).append(',').append(judged ? 1 : 0).append('\n');
                }
            }
            Files.writeString(OUT.resolve("top10_" + m.name() + ".csv"), t10.toString(), StandardCharsets.UTF_8);
        }

        System.out.println(md);
        System.out.println("[eval] wrote " + OUT.toAbsolutePath());
    }

    private void appendOverall(StringBuilder md, StringBuilder csv, String scope, String mode, List<Row> r) {
        Scores s = meanScores(r);
        List<Double> ms = r.stream().map(Row::ms).toList();
        long errors = r.stream().filter(x -> x.error() != null).count();
        long sc = r.stream().filter(Row::shortCircuit).count();
        md.append(String.format(Locale.US, "| %s | %d | %s | %s | %s | %s | %s | %s | %s | %s | %s | %d | %d |%n",
                mode, r.size(), fmt(s.p5()), fmt(s.p10()), fmt(s.r5()), fmt(s.r10()),
                fmt(s.ndcg5()), fmt(s.ndcg10()), fmt(s.mrr()),
                fmt1(percentile(ms, 0.5)), fmt1(percentile(ms, 0.95)), errors, sc));
        csv.append(String.format(Locale.US, "%s,%s,%d,%.4f,%.4f,%.4f,%.4f,%.4f,%.4f,%.4f,%.1f,%.1f,%d,%d%n",
                scope, mode, r.size(), s.p5(), s.p10(), s.r5(), s.r10(), s.ndcg5(), s.ndcg10(), s.mrr(),
                percentile(ms, 0.5), percentile(ms, 0.95), errors, sc));
    }

    private static String benchRow(String name, List<Double> xs, int errors) {
        return String.format(Locale.US, "| %s | %d | %s | %s | %s | %d |%n", name, xs.size(),
                fmt1(percentile(xs, 0.5)), fmt1(percentile(xs, 0.95)), fmt1(mean(xs)), errors);
    }

    private static String fmt(double x) { return String.format(Locale.US, "%.4f", x); }
    private static String fmt1(double x) { return String.format(Locale.US, "%.1f", x); }
}
