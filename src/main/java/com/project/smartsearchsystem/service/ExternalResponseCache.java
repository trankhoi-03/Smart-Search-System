package com.project.smartsearchsystem.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Opt-in record/replay of external book API responses (Google Books, Open Library), for evaluation only.
 *
 * <ul>
 *   <li>{@code off} (default): the request is made exactly as before; nothing is read or written.</li>
 *   <li>{@code record}: a cached body is reused; otherwise the request is paced and made live, and only
 *       2xx bodies are stored. 429s, timeouts and other errors are never stored.</li>
 *   <li>{@code replay}: only cached bodies are used; a miss throws, so no live call is ever made.</li>
 * </ul>
 * Entries are keyed by source plus the exact outgoing URL (the Google and Open Library URLs carry no API key).
 */
@Component
public class ExternalResponseCache {

    public enum Mode { OFF, RECORD, REPLAY }

    private final Mode mode;
    private final Path file;
    private final long gapMs;
    private final Map<String, String> entries = new ConcurrentHashMap<>();
    private final Map<String, Long> nextAllowedMs = new ConcurrentHashMap<>();
    private final AtomicInteger liveCalls = new AtomicInteger();
    private final ObjectMapper mapper = new ObjectMapper();

    public ExternalResponseCache(@Value("${eval.external.mode:off}") String mode,
                                 @Value("${eval.external.file:target/eval/external_responses.json}") String file,
                                 @Value("${eval.external.gapMs:1500}") long gapMs) throws IOException {
        this.mode = Mode.valueOf(mode.trim().toUpperCase(Locale.ROOT));
        this.file = Paths.get(file);
        this.gapMs = gapMs;
        if (this.mode != Mode.OFF && Files.exists(this.file)) {
            entries.putAll(mapper.readValue(Files.readString(this.file), new TypeReference<Map<String, String>>() {}));
        }
        if (this.mode == Mode.REPLAY && !Files.exists(this.file)) {
            throw new IllegalStateException("External replay requested but no recording exists at " + this.file);
        }
    }

    public Mode mode() {
        return mode;
    }

    /** Number of live HTTP attempts made through this cache (any status). */
    public int liveCalls() {
        return liveCalls.get();
    }

    public ResponseEntity<String> get(String source, RestTemplate rt, String url) {
        return get(source, rt, url, url);
    }

    /**
     * Sends {@code liveUrl} but keys the cache by {@code cacheUrl}. Used when the live URL carries a secret
     * (e.g. an API key) that must not reach cache keys or the cache file.
     */
    public ResponseEntity<String> get(String source, RestTemplate rt, String liveUrl, String cacheUrl) {
        if (mode == Mode.OFF) {
            return rt.getForEntity(liveUrl, String.class);
        }
        return fetch(source, cacheUrl, () -> rt.getForEntity(liveUrl, String.class));
    }

    public ResponseEntity<String> get(String source, RestTemplate rt, URI uri) {
        if (mode == Mode.OFF) {
            return rt.getForEntity(uri, String.class);
        }
        return fetch(source, uri.toString(), () -> rt.getForEntity(uri, String.class));
    }

    private ResponseEntity<String> fetch(String source, String url, java.util.function.Supplier<ResponseEntity<String>> live) {
        String key = source + " " + url;
        String cached = entries.get(key);
        if (cached != null) {
            return ResponseEntity.ok(cached);
        }
        if (mode == Mode.REPLAY) {
            throw new IllegalStateException("External replay miss: " + source);
        }
        pace(source);
        liveCalls.incrementAndGet();
        ResponseEntity<String> response = live.get();
        if (response.getStatusCode().is2xxSuccessful() && response.getBody() != null) {
            entries.put(key, response.getBody());
        }
        return response;
    }

    /** Keeps live calls to one source at least gapMs apart (record mode only). */
    private void pace(String source) {
        long sleep;
        synchronized (nextAllowedMs) {
            long now = System.currentTimeMillis();
            long next = nextAllowedMs.getOrDefault(source, 0L);
            sleep = Math.max(0L, next - now);
            nextAllowedMs.put(source, Math.max(now, next) + gapMs);
        }
        if (sleep > 0) {
            try {
                Thread.sleep(sleep);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted while pacing " + source, e);
            }
        }
    }

    /** Writes the recorded entries (record mode only). Atomic replace, so a crash cannot leave a half-written file. */
    public synchronized void save() throws IOException {
        if (mode != Mode.RECORD) {
            return;
        }
        Path parent = file.toAbsolutePath().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(tmp, mapper.writerWithDefaultPrettyPrinter().writeValueAsString(new TreeMap<>(entries)));
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
    }

    public int entryCount() {
        return entries.size();
    }
}
