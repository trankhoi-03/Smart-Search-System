# Evaluation artifacts

Saved outputs of the thesis evaluation harness (`src/test/java/com/project/smartsearchsystem/EvaluationRunner.java`).

| Path | Contents |
|---|---|
| `rewrites.json` | Recorded Gemini query rewrites for all 45 queries (42 `llm`, 3 `short_query`, 0 `llm_error`). Replay input. |
| `pass3-condensed/` | Latest replay of the four local modes with the condensed-list section (unjudged results removed before scoring, shown beside the full metrics). `bootstrap.md/csv`: paired bootstrap of per-query NDCG@10 (10,000 resamples, seed 42), standard and condensed. Same file layout as the passes. |
| `alpha-sweep/` | Alpha sweep for `HYBRID_LOCAL_NO_REWRITE` (no rewrite, no external calls). `alpha_sweep.md/.csv`, and `alpha_split.json` with the stratified dev/test ids (seed 42). |


The external response cache is deliberately not included.

## Reproducing the local-mode results

Requirements: PostgreSQL 17 with pgvector, database `smart_search_eval` (104,466 books, 62,984 with embeddings). The HNSW index DDL is in the top-level `README.md`.

Environment variables (names only; set values yourself, never commit them):
- `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD` (DB credentials; the harness refuses to run unless the connected database is `smart_search_eval`)
- `GEMINI_API_KEY`: needed only for live rewrites. Replay does not call Gemini.
- `GOOGLE_BOOKS_API_KEY`: optional; only used by the external (FULL) mode.

In replay mode the local modes make no Gemini calls and no external HTTP calls; only the database is used.

```bash
# 1. Restore the recorded rewrites where the harness reads them
mkdir -p target/eval
cp docs/evaluation/rewrites.json target/eval/rewrites.json

# 2. Run the four local modes in replay mode (no Gemini or external HTTP calls)
mvn test -Dtest=EvaluationRunner#evaluateAllModes -Dsurefire.failIfNoSpecifiedTests=false \
  -Deval.modes=FTS_ONLY,SEMANTIC_ONLY,HYBRID_LOCAL_NO_REWRITE,HYBRID_LOCAL_REWRITE \
  -Deval.requireReplay=true -Dsearch.hydrate-external-results=false \
  -Deval.out=target/eval/local-run
```

Outputs are written to `target/eval/local-run/`. Compare `evaluation_summary.csv` against `pass1/`: all metric columns should match exactly. Only the latency columns (`p50_ms`, `p95_ms`) vary between runs.

Notes:
- `-Dsearch.hydrate-external-results=false` is required so the corpus does not change during a run.
- `-Deval.requireReplay=true` aborts the run if any rewrite is missing or would call Gemini.
- The alpha sweep is a separate test method (no rewrite, no external calls). Run it with `mvn test -Dtest=EvaluationRunner#runAlphaSweep -Dsurefire.failIfNoSpecifiedTests=false -Dsearch.hydrate-external-results=false -Deval.out=target/eval/alpha`. Alpha is chosen on the dev split only.
- `EvaluationRunner#runBenchmarks` was removed. The alpha sweep is `runAlphaSweep` only. The external-API timing benchmarks are not part of this evaluation.
- `GOOGLE_BOOKS_API_KEY` (optional) is appended to Google Books request URLs only when non-empty. It is excluded from cache keys, the cache file and failure messages. It is not used by the local modes.
- Metric definitions match `SearchEvaluator`: relevant titles are de-duplicated, DCG uses log2 discounting with gain 2^rel − 1, and MRR is computed over the full list.

## Known nondeterminism: FTS tie ordering

The keyword (`FTS_ONLY`) SQL orders by rank only, with no tiebreaker. Results with equal rank can come back in a different order between runs. Tied results at ranks 5–10 for query Q043 (group F) were the observed case.

- Effect in the committed passes: FTS MRR (all 45 queries) is 0.48 in every pass at two decimals. At four decimals it varies between 0.4785 and 0.4786, because Q043's reciprocal rank moves between runs. Per-query NDCG@10 was identical in all three passes.
- The ordering was deliberately **not** changed, so that results stay comparable with earlier runs. Adding a tiebreaker would change behavior.
- To check a new run, diff `top10_FTS_ONLY.csv` against the committed copy. Expect small differences only among unjudged results.

Values in this folder are reported to four decimals; the top-level README reports two.
