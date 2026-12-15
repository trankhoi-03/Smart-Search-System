# Evaluation results

Generated 2026-12-14T20:38:08.873012200 | ground truth: `ground_truth_final.json` (45 queries)

Config: SearchProperties[alpha=0.7, shortCircuitScore=0.85, shortCircuitMinResults=10, semanticDistanceThreshold=0.55, queryRewriteEnabled=true, lexicalFilterEnabled=true, hydrateExternalResults=false]

Corpus: 104466 books in `books`; 62984 with embedding (60.3%).

Latency: FULL = end-to-end `searchFastSources` (includes its own rewrite, external APIs). Local modes = retrieval only, excluding the rewrite call. Rewrite latency reported separately. Cache cleared before each FULL call.

## Overall

| Mode | n | P@5 | P@10 | R@5 | R@10 | NDCG@5 | NDCG@10 | MRR | p50 ms | p95 ms | errors | short-circuits |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| FTS_ONLY | 45 | 0.3378 | 0.3333 | 0.1925 | 0.3220 | 0.3572 | 0.4057 | 0.4785 | 10.8 | 333.4 | 0 | 0 |
| SEMANTIC_ONLY | 45 | 0.5111 | 0.4289 | 0.2367 | 0.3563 | 0.4909 | 0.4727 | 0.6742 | 27.9 | 159.7 | 0 | 0 |
| HYBRID_LOCAL_NO_REWRITE | 45 | 0.6622 | 0.6022 | 0.3154 | 0.5030 | 0.7448 | 0.7434 | 0.8624 | 35.3 | 389.2 | 0 | 0 |
| HYBRID_LOCAL_REWRITE | 45 | 0.5956 | 0.5289 | 0.2898 | 0.4530 | 0.6612 | 0.6596 | 0.8248 | 29.0 | 177.8 | 0 | 0 |
| REWRITE (Gemini, separate) | 45 | | | | | | | | 0.0 | 0.0 | | |

## Condensed list (unjudged results removed before scoring)

Same ranked lists as Overall, with results that have no ground-truth label dropped first; NDCG@10, P@10 and MRR are then computed on the condensed list. P@10 keeps denominator 10, so it is lower when fewer than 10 judged results exist. Full and condensed values are shown side by side.

| Mode | P@10 full | P@10 condensed | NDCG@10 full | NDCG@10 condensed | MRR full | MRR condensed |
|---|---|---|---|---|---|---|
| FTS_ONLY | 0.3333 | 0.5644 | 0.4057 | 0.6999 | 0.4785 | 0.8000 |
| SEMANTIC_ONLY | 0.4289 | 0.5956 | 0.4727 | 0.6750 | 0.6742 | 0.9111 |
| HYBRID_LOCAL_NO_REWRITE | 0.6022 | 0.6778 | 0.7434 | 0.8191 | 0.8624 | 0.9333 |
| HYBRID_LOCAL_REWRITE | 0.5289 | 0.6267 | 0.6596 | 0.7597 | 0.8248 | 0.9333 |


## Per group

### Group A

| Mode | n | P@5 | P@10 | R@5 | R@10 | NDCG@5 | NDCG@10 | MRR | p50 ms | p95 ms | errors | short-circuits |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| FTS_ONLY | 8 | 0.2000 | 0.1875 | 0.0750 | 0.1188 | 0.1980 | 0.2118 | 0.3083 | 13.9 | 122.6 | 0 | 0 |
| SEMANTIC_ONLY | 8 | 0.3000 | 0.2875 | 0.0955 | 0.1795 | 0.2447 | 0.2476 | 0.5409 | 28.3 | 159.7 | 0 | 0 |
| HYBRID_LOCAL_NO_REWRITE | 8 | 0.4750 | 0.4625 | 0.1696 | 0.3026 | 0.5014 | 0.5057 | 0.7730 | 36.0 | 177.8 | 0 | 0 |
| HYBRID_LOCAL_REWRITE | 8 | 0.4750 | 0.4625 | 0.1696 | 0.3026 | 0.5014 | 0.5057 | 0.7730 | 34.2 | 177.8 | 0 | 0 |

### Group B

| Mode | n | P@5 | P@10 | R@5 | R@10 | NDCG@5 | NDCG@10 | MRR | p50 ms | p95 ms | errors | short-circuits |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| FTS_ONLY | 6 | 0.3333 | 0.4667 | 0.1258 | 0.3772 | 0.2808 | 0.4003 | 0.3443 | 11.2 | 655.2 | 0 | 0 |
| SEMANTIC_ONLY | 6 | 0.5667 | 0.5000 | 0.2480 | 0.4218 | 0.5473 | 0.5131 | 0.7588 | 27.0 | 31.0 | 0 | 0 |
| HYBRID_LOCAL_NO_REWRITE | 6 | 0.7333 | 0.6833 | 0.3141 | 0.5821 | 0.7753 | 0.7450 | 0.8333 | 28.0 | 389.2 | 0 | 0 |
| HYBRID_LOCAL_REWRITE | 6 | 0.7333 | 0.6833 | 0.3141 | 0.5821 | 0.7753 | 0.7450 | 0.8333 | 33.0 | 556.9 | 0 | 0 |

### Group C

| Mode | n | P@5 | P@10 | R@5 | R@10 | NDCG@5 | NDCG@10 | MRR | p50 ms | p95 ms | errors | short-circuits |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| FTS_ONLY | 12 | 0.4833 | 0.5000 | 0.1921 | 0.3856 | 0.4654 | 0.5418 | 0.7208 | 10.8 | 166.8 | 0 | 0 |
| SEMANTIC_ONLY | 12 | 0.7500 | 0.6667 | 0.2750 | 0.4681 | 0.7741 | 0.7758 | 0.9167 | 28.1 | 49.5 | 0 | 0 |
| HYBRID_LOCAL_NO_REWRITE | 12 | 0.8667 | 0.8417 | 0.3167 | 0.5894 | 0.8959 | 0.9331 | 1.0000 | 31.4 | 145.7 | 0 | 0 |
| HYBRID_LOCAL_REWRITE | 12 | 0.8667 | 0.8000 | 0.3167 | 0.5519 | 0.8930 | 0.9141 | 1.0000 | 24.2 | 176.5 | 0 | 0 |

### Group D

| Mode | n | P@5 | P@10 | R@5 | R@10 | NDCG@5 | NDCG@10 | MRR | p50 ms | p95 ms | errors | short-circuits |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| FTS_ONLY | 8 | 0.2750 | 0.1500 | 0.1188 | 0.1250 | 0.2984 | 0.2586 | 0.3750 | 3.1 | 6.4 | 0 | 0 |
| SEMANTIC_ONLY | 8 | 0.4500 | 0.3625 | 0.1938 | 0.2625 | 0.3343 | 0.3194 | 0.5729 | 16.9 | 28.5 | 0 | 0 |
| HYBRID_LOCAL_NO_REWRITE | 8 | 0.6750 | 0.5500 | 0.2750 | 0.3813 | 0.7882 | 0.7519 | 0.8750 | 23.9 | 44.2 | 0 | 0 |
| HYBRID_LOCAL_REWRITE | 8 | 0.4500 | 0.3375 | 0.1938 | 0.2500 | 0.4527 | 0.4391 | 0.7813 | 19.8 | 48.1 | 0 | 0 |

### Group E

| Mode | n | P@5 | P@10 | R@5 | R@10 | NDCG@5 | NDCG@10 | MRR | p50 ms | p95 ms | errors | short-circuits |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| FTS_ONLY | 6 | 0.4333 | 0.3833 | 0.5667 | 0.7333 | 0.5962 | 0.6666 | 0.6111 | 4.6 | 333.4 | 0 | 0 |
| SEMANTIC_ONLY | 6 | 0.5000 | 0.3167 | 0.4167 | 0.4833 | 0.5370 | 0.4497 | 0.6667 | 43.1 | 2800.0 | 0 | 0 |
| HYBRID_LOCAL_NO_REWRITE | 6 | 0.5667 | 0.4333 | 0.6167 | 0.7667 | 0.8470 | 0.8220 | 0.9167 | 18.8 | 41.1 | 0 | 0 |
| HYBRID_LOCAL_REWRITE | 6 | 0.5667 | 0.4333 | 0.6167 | 0.7667 | 0.8470 | 0.8220 | 0.9167 | 23.2 | 51.4 | 0 | 0 |

### Group F

| Mode | n | P@5 | P@10 | R@5 | R@10 | NDCG@5 | NDCG@10 | MRR | p50 ms | p95 ms | errors | short-circuits |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| FTS_ONLY | 5 | 0.2000 | 0.2400 | 0.1300 | 0.2500 | 0.2511 | 0.3185 | 0.3371 | 11.0 | 3550.3 | 0 | 0 |
| SEMANTIC_ONLY | 5 | 0.3200 | 0.2400 | 0.2100 | 0.2900 | 0.3325 | 0.3294 | 0.3754 | 22.8 | 47.3 | 0 | 0 |
| HYBRID_LOCAL_NO_REWRITE | 5 | 0.4800 | 0.4400 | 0.2500 | 0.4000 | 0.5427 | 0.5587 | 0.6250 | 52.6 | 769.3 | 0 | 0 |
| HYBRID_LOCAL_REWRITE | 5 | 0.2400 | 0.2200 | 0.1500 | 0.2500 | 0.3347 | 0.3507 | 0.4368 | 38.3 | 1782.9 | 0 | 0 |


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

Live external HTTP attempts in this run: 0 (external mode OFF, cached responses 0)

