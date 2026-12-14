# Evaluation results

Generated 2026-12-14T15:03:06.406788600 | ground truth: `ground_truth_final.json` (45 queries)

Config: SearchProperties[alpha=0.7, shortCircuitScore=0.85, shortCircuitMinResults=10, semanticDistanceThreshold=0.55, queryRewriteEnabled=true, lexicalFilterEnabled=true, hydrateExternalResults=false]

Corpus: 104466 books in `books`; 62984 with embedding (60.3%).

Latency: FULL = end-to-end `searchFastSources` (includes its own rewrite, external APIs). Local modes = retrieval only, excluding the rewrite call. Rewrite latency reported separately. Cache cleared before each FULL call.

## Overall

| Mode | n | P@5 | P@10 | R@5 | R@10 | NDCG@5 | NDCG@10 | MRR | p50 ms | p95 ms | errors | short-circuits |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| FTS_ONLY | 45 | 0.3378 | 0.3333 | 0.1925 | 0.3220 | 0.3572 | 0.4057 | 0.4786 | 16.9 | 458.5 | 0 | 0 |
| SEMANTIC_ONLY | 45 | 0.5111 | 0.4289 | 0.2367 | 0.3563 | 0.4909 | 0.4727 | 0.6742 | 39.0 | 54.4 | 0 | 0 |
| HYBRID_LOCAL_NO_REWRITE | 45 | 0.6622 | 0.6022 | 0.3154 | 0.5030 | 0.7448 | 0.7434 | 0.8624 | 49.5 | 424.1 | 0 | 0 |
| HYBRID_LOCAL_REWRITE | 45 | 0.5956 | 0.5289 | 0.2898 | 0.4530 | 0.6612 | 0.6596 | 0.8248 | 52.8 | 384.4 | 0 | 0 |
| REWRITE (Gemini, separate) | 45 | | | | | | | | 0.0 | 0.0 | | |

## Per group

### Group A

| Mode | n | P@5 | P@10 | R@5 | R@10 | NDCG@5 | NDCG@10 | MRR | p50 ms | p95 ms | errors | short-circuits |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| FTS_ONLY | 8 | 0.2000 | 0.1875 | 0.0750 | 0.1188 | 0.1980 | 0.2118 | 0.3083 | 20.8 | 141.4 | 0 | 0 |
| SEMANTIC_ONLY | 8 | 0.3000 | 0.2875 | 0.0955 | 0.1795 | 0.2447 | 0.2476 | 0.5409 | 37.5 | 90.4 | 0 | 0 |
| HYBRID_LOCAL_NO_REWRITE | 8 | 0.4750 | 0.4625 | 0.1696 | 0.3026 | 0.5014 | 0.5057 | 0.7730 | 63.4 | 229.6 | 0 | 0 |
| HYBRID_LOCAL_REWRITE | 8 | 0.4750 | 0.4625 | 0.1696 | 0.3026 | 0.5014 | 0.5057 | 0.7730 | 78.0 | 227.3 | 0 | 0 |

### Group B

| Mode | n | P@5 | P@10 | R@5 | R@10 | NDCG@5 | NDCG@10 | MRR | p50 ms | p95 ms | errors | short-circuits |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| FTS_ONLY | 6 | 0.3333 | 0.4667 | 0.1258 | 0.3772 | 0.2808 | 0.4003 | 0.3443 | 20.2 | 1180.4 | 0 | 0 |
| SEMANTIC_ONLY | 6 | 0.5667 | 0.5000 | 0.2480 | 0.4218 | 0.5473 | 0.5131 | 0.7588 | 36.9 | 39.1 | 0 | 0 |
| HYBRID_LOCAL_NO_REWRITE | 6 | 0.7333 | 0.6833 | 0.3141 | 0.5821 | 0.7753 | 0.7450 | 0.8333 | 55.7 | 1066.4 | 0 | 0 |
| HYBRID_LOCAL_REWRITE | 6 | 0.7333 | 0.6833 | 0.3141 | 0.5821 | 0.7753 | 0.7450 | 0.8333 | 49.6 | 1106.2 | 0 | 0 |

### Group C

| Mode | n | P@5 | P@10 | R@5 | R@10 | NDCG@5 | NDCG@10 | MRR | p50 ms | p95 ms | errors | short-circuits |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| FTS_ONLY | 12 | 0.4833 | 0.5000 | 0.1921 | 0.3856 | 0.4654 | 0.5418 | 0.7208 | 24.6 | 458.5 | 0 | 0 |
| SEMANTIC_ONLY | 12 | 0.7500 | 0.6667 | 0.2750 | 0.4681 | 0.7741 | 0.7758 | 0.9167 | 42.5 | 54.4 | 0 | 0 |
| HYBRID_LOCAL_NO_REWRITE | 12 | 0.8667 | 0.8417 | 0.3167 | 0.5894 | 0.8959 | 0.9331 | 1.0000 | 58.4 | 424.1 | 0 | 0 |
| HYBRID_LOCAL_REWRITE | 12 | 0.8667 | 0.8000 | 0.3167 | 0.5519 | 0.8930 | 0.9141 | 1.0000 | 67.1 | 384.4 | 0 | 0 |

### Group D

| Mode | n | P@5 | P@10 | R@5 | R@10 | NDCG@5 | NDCG@10 | MRR | p50 ms | p95 ms | errors | short-circuits |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| FTS_ONLY | 8 | 0.2750 | 0.1500 | 0.1188 | 0.1250 | 0.2984 | 0.2586 | 0.3750 | 4.9 | 7.2 | 0 | 0 |
| SEMANTIC_ONLY | 8 | 0.4500 | 0.3625 | 0.1938 | 0.2625 | 0.3343 | 0.3194 | 0.5729 | 34.1 | 40.7 | 0 | 0 |
| HYBRID_LOCAL_NO_REWRITE | 8 | 0.6750 | 0.5500 | 0.2750 | 0.3813 | 0.7882 | 0.7519 | 0.8750 | 35.7 | 47.0 | 0 | 0 |
| HYBRID_LOCAL_REWRITE | 8 | 0.4500 | 0.3375 | 0.1938 | 0.2500 | 0.4527 | 0.4391 | 0.7813 | 34.0 | 46.5 | 0 | 0 |

### Group E

| Mode | n | P@5 | P@10 | R@5 | R@10 | NDCG@5 | NDCG@10 | MRR | p50 ms | p95 ms | errors | short-circuits |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| FTS_ONLY | 6 | 0.4333 | 0.3833 | 0.5667 | 0.7333 | 0.5962 | 0.6666 | 0.6111 | 9.3 | 16.9 | 0 | 0 |
| SEMANTIC_ONLY | 6 | 0.5000 | 0.3167 | 0.4167 | 0.4833 | 0.5370 | 0.4497 | 0.6667 | 39.0 | 75.8 | 0 | 0 |
| HYBRID_LOCAL_NO_REWRITE | 6 | 0.5667 | 0.4333 | 0.6167 | 0.7667 | 0.8470 | 0.8220 | 0.9167 | 44.0 | 67.2 | 0 | 0 |
| HYBRID_LOCAL_REWRITE | 6 | 0.5667 | 0.4333 | 0.6167 | 0.7667 | 0.8470 | 0.8220 | 0.9167 | 46.5 | 79.2 | 0 | 0 |

### Group F

| Mode | n | P@5 | P@10 | R@5 | R@10 | NDCG@5 | NDCG@10 | MRR | p50 ms | p95 ms | errors | short-circuits |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| FTS_ONLY | 5 | 0.2000 | 0.2400 | 0.1300 | 0.2500 | 0.2511 | 0.3185 | 0.3372 | 18.6 | 1326.6 | 0 | 0 |
| SEMANTIC_ONLY | 5 | 0.3200 | 0.2400 | 0.2100 | 0.2900 | 0.3325 | 0.3294 | 0.3754 | 35.6 | 42.4 | 0 | 0 |
| HYBRID_LOCAL_NO_REWRITE | 5 | 0.4800 | 0.4400 | 0.2500 | 0.4000 | 0.5427 | 0.5587 | 0.6250 | 48.8 | 1581.3 | 0 | 0 |
| HYBRID_LOCAL_REWRITE | 5 | 0.2400 | 0.2200 | 0.1500 | 0.2500 | 0.3347 | 0.3507 | 0.4368 | 72.0 | 1490.0 | 0 | 0 |


## Unjudged@10 (mean per query: top-10 results with no ground-truth label)

| Group | FTS_ONLY | SEMANTIC_ONLY | HYBRID_LOCAL_NO_REWRITE | HYBRID_LOCAL_REWRITE |
|---|---|---|---|---|
| A | 6.88 | 7.13 | 4.38 | 4.38 |
| B | 5.33 | 5.00 | 2.67 | 2.67 |
| C | 2.92 | 2.67 | 1.17 | 1.58 |
| D | 0.13 | 5.88 | 3.38 | 6.00 |
| E | 3.00 | 6.83 | 4.33 | 4.33 |
| F | 7.20 | 6.80 | 4.60 | 6.80 |
| ALL | 3.93 | 5.36 | 3.13 | 3.96 |

## Notes

- FULL's rewrite is called once by the harness (for `REWRITE` latency) and again inside `searchFastSources`; Gemini output may differ between calls.
- SEMANTIC_ONLY ranks the DB top-30 ANN candidates by cosine similarity computed in Java; no distance threshold is applied.
- Errors = exceptions caught per query (scored as empty result list).
- LLM rewrite fallbacks: 0 of 42 LLM-eligible queries (multi-word). Fallbacks are recorded and replayed, so every mode sees the same rewrite.

## External source failures (FULL)

Queries with at least one Google Books or Open Library failure or timeout: **0 of 45**.

Gemini HTTP calls in this run: 0

