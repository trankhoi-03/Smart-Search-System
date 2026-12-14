# Alpha sweep (HYBRID_LOCAL_NO_REWRITE)

Generated 2026-12-14T20:39:02.127969400

Config: SearchProperties[alpha=0.7, shortCircuitScore=0.85, shortCircuitMinResults=10, semanticDistanceThreshold=0.55, queryRewriteEnabled=true, lexicalFilterEnabled=true, hydrateExternalResults=false]

Retrieval: production semantic + keyword union, then `BookUtils.reRankLocal` with the swept alpha. Query = cleaned original text (no Gemini rewrite). No external API calls. Lexical filter: true.

Split: stratified by group, seed 42. Dev n=23, test n=22. Alpha selected on **dev** only (max NDCG@10; ties to 0.70). Test is reported once, at the selected alpha.

| alpha | dev NDCG@10 | dev MRR | dev P@10 | test NDCG@10 | test MRR | test P@10 | all-45 NDCG@10 | all-45 MRR | all-45 P@10 |
|---|---|---|---|---|---|---|---|---|---|
| 0.5 | 0.6822 | 0.7707 | 0.5217 | 0.7992 | 0.9375 | 0.6773 | 0.7394 | 0.8522 | 0.5978 |
| 0.6 | 0.6820 | 0.7696 | 0.5217 | 0.8014 | 0.9375 | 0.6864 | 0.7404 | 0.8517 | 0.6022 |
| 0.7 | 0.6820 | 0.7689 | 0.5217 | 0.8076 | 0.9602 | 0.6864 | 0.7434 | 0.8624 | 0.6022 |
| 0.8 | 0.6820 | 0.7710 | 0.5217 | 0.8081 | 0.9602 | 0.6864 | 0.7436 | 0.8635 | 0.6022 |
| 0.9 | 0.6776 | 0.7712 | 0.5174 | 0.8096 | 0.9602 | 0.6864 | 0.7422 | 0.8636 | 0.6000 |

Selected alpha (dev): **0.5**. Test NDCG@10 at selected 0.7992 vs 0.70 0.8076 (delta -0.0085). Test MRR at selected 0.9375 vs 0.70 0.9602.

Sensitivity: the all-45 column is descriptive only (it includes the dev queries used for selection).

Cross-check: production `rankLocal` at config alpha 0.70, all-45 NDCG@10 = 0.7434, MRR = 0.8624. The sweep row at 0.70 should match when the config alpha is 0.70.
