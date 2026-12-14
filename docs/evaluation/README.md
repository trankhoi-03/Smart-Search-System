# Evaluation artifacts

Saved outputs of the thesis evaluation harness (`src/test/java/com/project/smartsearchsystem/EvaluationRunner.java`).

| Path | Contents |
|---|---|
| `rewrites.json` | Recorded Gemini query rewrites for all 45 queries (42 `llm`, 3 `short_query`, 0 `llm_error`). Replay input. |
| `pass1/`, `pass2/` | Two independent replay runs of the four local modes (`FTS_ONLY`, `SEMANTIC_ONLY`, `HYBRID_LOCAL_NO_REWRITE`, `HYBRID_LOCAL_REWRITE`). `evaluation_summary.md/.csv`, `per_query_<MODE>.csv`, `top10_<MODE>.csv` (qid, group, rank, title, judged), `external_failures.csv`. |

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
- The alpha sweep and benchmarks are separate test methods; see the top-level README.
- Metric definitions match `SearchEvaluator`: relevant titles are de-duplicated, DCG uses log2 discounting with gain 2^rel − 1, and MRR is computed over the full list.
