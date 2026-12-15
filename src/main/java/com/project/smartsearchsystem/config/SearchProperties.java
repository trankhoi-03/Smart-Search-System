package com.project.smartsearchsystem.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Tunable parameters for the hybrid search pipeline.
 *
 * Every default equals the value that was previously hardcoded, so the
 * behaviour is unchanged unless a property is set explicitly under the
 * {@code search.*} prefix (e.g. {@code search.alpha=0.5}).
 */
@ConfigurationProperties(prefix = "search")
public record SearchProperties(
        /** Weight of the keyword score in the hybrid formula: alpha * keyword + (1 - alpha) * vector. */
        @DefaultValue("0.70") double alpha,
        /** Minimum blended top-result score for local results to short-circuit external APIs. */
        @DefaultValue("0.85") double shortCircuitScore,
        /** Minimum number of local results required (together with shortCircuitScore) to short-circuit. */
        @DefaultValue("10") int shortCircuitMinResults,
        /** Maximum pgvector cosine distance accepted as a semantic match. */
        @DefaultValue("0.55") double semanticDistanceThreshold,
        /** When false, the Gemini query rewrite is skipped and the deterministic cleaner is used. */
        @DefaultValue("true") boolean queryRewriteEnabled,
        /** When false, the lexical trap filter (C++, C#, C, Go, .NET) is not applied to local candidates. */
        @DefaultValue("true") boolean lexicalFilterEnabled,
        /**
         * When false, external (Google Books / Open Library) results are still returned to the caller
         * but are NOT persisted to the local database. Used to freeze the corpus during evaluation.
         */
        @DefaultValue("true") boolean hydrateExternalResults
) {
}
