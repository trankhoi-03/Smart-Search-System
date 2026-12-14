package com.project.smartsearchsystem.service;

import com.project.smartsearchsystem.config.SearchProperties;
import org.json.JSONArray;
import org.json.JSONObject;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestTemplate;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;


@Service
public class QueryService {
    private static final Logger log = LoggerFactory.getLogger(QueryService.class);
    private final RestTemplate restTemplate = new RestTemplate();
    private final SearchProperties searchProperties;

    // Record/replay of successful Gemini rewrites (evaluation only; disabled unless enableRewriteReplay is called).
    static final String REASON_LLM = "llm";
    static final String REASON_SHORT_QUERY = "short_query";   // by design: single word, no LLM call
    static final String REASON_LLM_ERROR = "llm_error";       // HTTP error, timeout, empty or unusable output
    private record Rewrite(String text, String reason, String detail) {}
    private final Map<String, Rewrite> rewriteRecords = new ConcurrentHashMap<>();
    private volatile Path rewriteReplayFile;
    private final java.util.concurrent.atomic.AtomicInteger geminiCalls = new java.util.concurrent.atomic.AtomicInteger();

    @Value("${gemini.api.key}")
    private String geminiApiKey;

    private static final String GEMINI_URL = "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=";

    public QueryService(SearchProperties searchProperties) {
        this.searchProperties = searchProperties;
    }

    /**
     * Enables record/replay of successful Gemini rewrites (evaluation only). Entries already in
     * {@code file} are returned without calling Gemini; new successful rewrites are added on {@link #saveRewriteReplay()}.
     * Fallback outputs (LLM failure or unusable output) are never recorded.
     */
    public void enableRewriteReplay(Path file) throws IOException {
        rewriteReplayFile = file;
        if (Files.exists(file)) {
            JSONObject saved = new JSONObject(Files.readString(file));
            for (String key : saved.keySet()) {
                JSONObject entry = saved.getJSONObject(key);
                String reason = entry.optString("reason", "");
                if (reason.isEmpty()) {  // legacy format: boolean "fallback"
                    reason = entry.optBoolean("fallback", false) ? REASON_LLM_ERROR : REASON_LLM;
                }
                rewriteRecords.put(key, new Rewrite(entry.getString("text"), reason, entry.optString("detail", "")));
            }
        }
    }

    public void saveRewriteReplay() throws IOException {
        Path file = rewriteReplayFile;
        if (file == null) {
            return;
        }
        Path parent = file.toAbsolutePath().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        JSONObject out = new JSONObject();
        new TreeMap<>(rewriteRecords).forEach((key, r) ->
                out.put(key, new JSONObject().put("text", r.text()).put("reason", r.reason())
                        .put("detail", r.detail())));
        Files.writeString(file, out.toString(2));
    }

    /** Number of Gemini HTTP attempts made by enhanceQuery (instrumentation only). */
    public int getGeminiCallCount() {
        return geminiCalls.get();
    }

    /** Failure detail recorded for this query (e.g. "HttpClientErrorException HTTP 429 retryAfter=12"), or null. */
    public String rewriteDetail(String rawQuery) {
        Rewrite r = rewriteRecords.get(rawQuery == null ? "" : rawQuery.trim());
        return r == null ? null : r.detail();
    }

    /** True if the recorded outcome for this query is an LLM error fallback (not the by-design short-query path). */
    public boolean wasRewriteFallback(String rawQuery) {
        return REASON_LLM_ERROR.equals(rewriteReason(rawQuery));
    }

    /** Recorded reason for this query (llm, short_query, llm_error), or null if not recorded. */
    public String rewriteReason(String rawQuery) {
        Rewrite r = rewriteRecords.get(rawQuery == null ? "" : rawQuery.trim());
        return r == null ? null : r.reason();
    }

    public String enhanceQuery(String rawQuery) {
        String query = rawQuery == null ? "" : rawQuery.trim();
        if (query.isEmpty()) {
            return "";
        }

        // Rewrite disabled by configuration → deterministic cleaner only (no LLM call)
        if (!searchProperties.queryRewriteEnabled()) {
            log.debug("Query rewrite disabled by configuration; using deterministic query cleaner");
            return cleanQueryForAPI(query);
        }

        // Replay: reuse a recorded llm or short_query outcome for this exact query (no Gemini call).
        // llm_error entries are never replayed: they are retried.
        if (rewriteReplayFile != null) {
            Rewrite recorded = rewriteRecords.get(query);
            if (recorded != null && !REASON_LLM_ERROR.equals(recorded.reason())) {
                return recorded.text();
            }
        }

        // Very short queries → fast path (no LLM cost)
        if (query.split("\\s+").length <= 1) {
            log.debug("Using deterministic query cleaner for short query");
            String cleaned = cleanQueryForAPI(query);
            if (rewriteReplayFile != null) {
                rewriteRecords.put(query, new Rewrite(cleaned, REASON_SHORT_QUERY, ""));
            }
            return cleaned;
        }

        String promptText = "You are an expert search query optimizer for a book database. " +
                "Your goal is to output ONLY the best search string, with no additional text or explanation. " +
                "CRITICAL RULES:\n" +
                "1. EXACT TITLES: If the user's query looks like a specific book title or author name, DO NOT CHANGE IT.\n" +
                "2. CONVERSATIONAL QUERIES: Extract and rewrite natural language questions into core search keywords.\n" +
                "3. SLANG & TYPOS: Fix typos, expand acronyms, and convert developer slang to official language names.\n" +
                "4. PRUNING: Remove author names, leaving only the book title. DO NOT remove context nouns like 'programming' or 'framework'.\n\n" +
                "Examples:\n" +
                "Input: what is the second book of harry potter\n" +
                "Output: Harry Potter and the Chamber of Secrets\n" +
                "Input: the coffee bean language\n" +
                "Output: Java\n" +
                "Input: spring boot craig walls\n" +
                "Output: Spring Boot\n" +
                "Input: .net programming\n" +
                "Output: .NET Programming\n" +
                "Input: " + query + "\n" +
                "Output:";

        String errorDetail = "no_usable_output";
        try {
            // Build request
            JSONObject part = new JSONObject().put("text", promptText);
            JSONObject content = new JSONObject().put("parts", new JSONArray().put(part));
            JSONObject requestBody = new JSONObject().put("contents", new JSONArray().put(content));

            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            HttpEntity<String> requestEntity = new HttpEntity<>(requestBody.toString(), headers);

            geminiCalls.incrementAndGet();
            ResponseEntity<String> response = restTemplate.postForEntity(
                    GEMINI_URL + geminiApiKey,
                    requestEntity,
                    String.class
            );

            if (response.getBody() != null) {
                JSONObject jsonResponse = new JSONObject(response.getBody());
                JSONArray candidates = jsonResponse.optJSONArray("candidates");

                if (candidates != null && !candidates.isEmpty()) {
                    JSONObject contentObj = candidates.getJSONObject(0).optJSONObject("content");
                    if (contentObj != null) {
                        JSONArray parts = contentObj.optJSONArray("parts");
                        if (parts != null && !parts.isEmpty()) {
                            String enhanced = parts.getJSONObject(0).optString("text", query).trim();

                            // Final safety cleaning (removes any accidental markdown/quotes)
                            enhanced = enhanced
                                    .replaceAll("[\"'`*]", "")
                                    .replaceAll("\\s+", " ")
                                    .trim();

                            if (enhanced.length() < 3) {
                                log.debug("LLM returned empty or unusable rewrite; using fallback");
                                return recordFallback(query, "empty_output");
                            }

                            log.debug("LLM query rewrite completed: inputLength={}, outputLength={}", rawQuery.length(), enhanced.length());
                            if (rewriteReplayFile != null) {
                                rewriteRecords.put(query, new Rewrite(enhanced, REASON_LLM, ""));
                            }
                            return enhanced;
                        }
                    }
                }
            }
        } catch (Exception e) {
            log.warn("LLM query enhancement failed; using deterministic fallback", e);
            errorDetail = describeLlmError(e);
        }

        // Ultimate fallback (error, timeout, or no usable body)
        log.debug("Using deterministic query-cleaning fallback");
        return recordFallback(query, errorDetail);
    }

    /** Failure detail for records: exception type, HTTP status and Retry-After (no URL, no key). */
    private static String describeLlmError(Exception e) {
        if (e instanceof HttpStatusCodeException h) {
            String retryAfter = h.getResponseHeaders() == null ? null : h.getResponseHeaders().getFirst(HttpHeaders.RETRY_AFTER);
            return e.getClass().getSimpleName() + " HTTP " + h.getStatusCode().value()
                    + (retryAfter == null ? "" : " retryAfter=" + retryAfter);
        }
        return e.getClass().getSimpleName();
    }

    /** Deterministic fallback for a failed LLM rewrite; recorded as llm_error with the failure detail. */
    private String recordFallback(String query, String detail) {
        String cleaned = cleanQueryForAPI(query);
        if (rewriteReplayFile != null) {
            rewriteRecords.put(query, new Rewrite(cleaned, REASON_LLM_ERROR, detail));
        }
        return cleaned;
    }

    public String callGemini(String prompt) {
        try {
            JSONObject part = new JSONObject().put("text", prompt);
            JSONObject content = new JSONObject().put("parts", new JSONArray().put(part));
            JSONObject requestBody = new JSONObject().put("contents", new JSONArray().put(content));

            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            HttpEntity<String> entity = new HttpEntity<>(requestBody.toString(), headers);

            ResponseEntity<String> response = restTemplate.postForEntity(
                    GEMINI_URL + geminiApiKey,
                    entity,
                    String.class
            );

            if (response.getBody() != null) {
                JSONObject json = new JSONObject(response.getBody());
                JSONArray candidates = json.optJSONArray("candidates");
                if (candidates != null && !candidates.isEmpty()) {
                    return candidates.getJSONObject(0)
                            .optJSONObject("content")
                            .optJSONArray("parts")
                            .getJSONObject(0)
                            .optString("text", "Sorry, I couldn't generate a reply.");
                }
            }
        } catch (Exception e) {
            log.warn("Gemini conversational call failed", e);
        }
        return "Sorry, I'm having a brain freeze right now. Can you try rephrasing";
    }

    public String generateText(String prompt) {
        try {
            JSONObject part = new JSONObject().put("text", prompt);
            JSONObject content = new JSONObject().put("parts", new JSONArray().put(part));
            JSONObject requestBody = new JSONObject().put("contents", new JSONArray().put(content));

            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            HttpEntity<String> entity = new HttpEntity<>(requestBody.toString(), headers);

            ResponseEntity<String> response = restTemplate.postForEntity(
                    GEMINI_URL + geminiApiKey,
                    entity,
                    String.class
            );

            if (response.getBody() != null) {
                JSONObject json = new JSONObject(response.getBody());
                JSONArray candidates = json.optJSONArray("candidates");
                if (candidates != null && !candidates.isEmpty()) {
                    return candidates.getJSONObject(0)
                            .optJSONObject("content")
                            .optJSONArray("parts")
                            .getJSONObject(0)
                            .optString("text", "Summary not available.");
                }
            }
        } catch (Exception e) {
            log.warn("Gemini text generation failed", e);
            // Throw an exception so the BookController's catch block can return a proper 500 error!
            throw new RuntimeException("Failed to reach Gemini AI");
        }
        throw new RuntimeException("Empty response from Gemini AI");
    }

    public String cleanQueryForAPI(String query) {
        if (query == null) return "";

        String cleaned = query.toLowerCase()
                // 1. Remove intent/action words
                .replaceAll("\\b(book|books|about|find|looking|for|search|show|me)\\b", "")
                // 2. Remove relational/ordinal words
                .replaceAll("\\b(first|second|third|last|sequel|prequel|part|volume|edition|series)\\b", "")
                // 3. NEW: Remove filler "stop words"
                .replaceAll("\\b(written by|author|like|similar to|of|the|a|an|in|on|with)\\b", "")
                .trim()
                .replaceAll("\\s+", " ");

        if (cleaned.length() < 2) return query;

        return cleaned;
    }
}
