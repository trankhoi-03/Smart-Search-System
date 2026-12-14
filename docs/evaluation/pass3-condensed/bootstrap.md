# Paired bootstrap: NDCG@10 difference (HYBRID_LOCAL_NO_REWRITE minus comparison)

Resamples: 10000, seed 42. Queries are resampled with replacement; both modes use the same resampled queries. 95% CI = 2.5th and 97.5th percentiles of the resampled means. Positive = reference is higher.

| Comparison | n | Standard: mean diff [95% CI] | Condensed: mean diff [95% CI] |
|---|---|---|---|
| HYBRID_LOCAL_NO_REWRITE − FTS_ONLY | 45 | +0.34 [+0.25, +0.42] | +0.12 [+0.01, +0.23] |
| HYBRID_LOCAL_NO_REWRITE − SEMANTIC_ONLY | 45 | +0.27 [+0.19, +0.35] | +0.14 [+0.07, +0.22] |
| HYBRID_LOCAL_NO_REWRITE − HYBRID_LOCAL_REWRITE | 45 | +0.08 [+0.03, +0.15] | +0.06 [+0.02, +0.11] |
