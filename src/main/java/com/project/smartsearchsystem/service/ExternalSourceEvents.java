package com.project.smartsearchsystem.service;

import org.springframework.http.HttpHeaders;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestClientException;

import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Instrumentation only: records failures of external book sources (Google Books, Open Library) so the
 * evaluation harness can report them per query. Recording never changes what the services return.
 * The queue is bounded so long-running servers do not grow it without limit.
 */
public final class ExternalSourceEvents {

    public record Event(String source, String kind, String detail) {}

    private static final int MAX_EVENTS = 1000;
    private static final Queue<Event> EVENTS = new ConcurrentLinkedQueue<>();
    private static final AtomicInteger SIZE = new AtomicInteger();

    private ExternalSourceEvents() {}

    /** Records a failure; kind is "timeout" for timeouts, otherwise "error". */
    public static void record(String source, Throwable t) {
        Throwable cause = (t instanceof CompletionException && t.getCause() != null) ? t.getCause() : t;
        String kind = cause instanceof TimeoutException ? "timeout" : "error";
        add(new Event(source, kind, describe(cause)));
    }

    /** Records a non-exception failure, e.g. a non-2xx status. */
    public static void record(String source, String kind, String detail) {
        add(new Event(source, kind, detail));
    }

    /** Returns and clears all recorded events. */
    public static List<Event> drain() {
        List<Event> out = new ArrayList<>();
        Event e;
        while ((e = EVENTS.poll()) != null) {
            SIZE.decrementAndGet();
            out.add(e);
        }
        return out;
    }

    private static void add(Event e) {
        EVENTS.add(e);
        if (SIZE.incrementAndGet() > MAX_EVENTS) {
            if (EVENTS.poll() != null) SIZE.decrementAndGet();
        }
    }

    /**
     * Carries only the description of a failure. Used to rethrow errors whose messages echo a request URL
     * containing a secret (an API key); no cause is attached so the URL cannot surface through it.
     */
    public static final class Redacted extends RuntimeException {
        public Redacted(String detail) {
            super(detail);
        }
    }

    /** Converts a RestTemplate failure into a {@link Redacted} with the same event detail and no URL. */
    public static RuntimeException redact(RestClientException e) {
        return new Redacted(describe(e));
    }

    /** Exception type and HTTP status only (no message, which may echo response bodies). */
    private static String describe(Throwable t) {
        if (t instanceof Redacted r) {
            return r.getMessage();
        }
        if (t instanceof HttpStatusCodeException h) {
            HttpHeaders headers = h.getResponseHeaders();
            String retryAfter = headers == null ? null : headers.getFirst(HttpHeaders.RETRY_AFTER);
            return t.getClass().getSimpleName() + " HTTP " + h.getStatusCode().value()
                    + (retryAfter == null ? "" : " retryAfter=" + retryAfter);
        }
        return t.getClass().getSimpleName();
    }
}
