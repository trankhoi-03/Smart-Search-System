package com.project.smartsearchsystem;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Dry run for EvaluationRunner's pure metric and split code. Needs no database or Spring context. */
class EvaluationMetricsTest {

    private static EvaluationRunner.Query query(String id, String group, int n) {
        Map<String, Integer> rel = Map.of("a", 3, "c", 1);
        return new EvaluationRunner.Query(id, "q" + id, group, Set.of("a", "c"), rel, n);
    }

    @Test
    void precisionAndRecallAtK() {
        List<String> results = List.of("a", "b", "c", "d", "e");
        Set<String> rel = Set.of("a", "c");
        assertEquals(0.4, EvaluationRunner.precisionAtK(results, rel, 5), 1e-9);
        assertEquals(2.0 / 3.0, EvaluationRunner.recallAtK(results, rel, 5, 3), 1e-9);
    }

    @Test
    void reciprocalRankUsesFirstRelevantHit() {
        assertEquals(0.5, EvaluationRunner.reciprocalRank(List.of("x", "c", "a"), Set.of("a", "c")), 1e-9);
        assertEquals(0.0, EvaluationRunner.reciprocalRank(List.of("x"), Set.of("a")), 1e-9);
    }

    @Test
    void ndcgMatchesHandComputedValue() {
        // rel: a=3, c=1. Ranking [c, x, a]: DCG = 1/log2(2) + 0 + 7/log2(4) = 1 + 3.5 = 4.5.
        // Ideal [a, c]: IDCG = 7/log2(2) + 1/log2(3) = 7 + 0.6309 = 7.6309.
        Map<String, Integer> rel = Map.of("a", 3, "c", 1);
        double expected = 4.5 / (7 + 1 / (Math.log(3) / Math.log(2)));
        assertEquals(expected, EvaluationRunner.ndcgAtK(List.of("c", "x", "a"), rel, 10), 1e-9);
        // Ideal ordering gives 1.0.
        assertEquals(1.0, EvaluationRunner.ndcgAtK(List.of("a", "c"), rel, 10), 1e-9);
    }

    @Test
    void dedupeKeepsOnlyFirstRelevantOccurrence() {
        List<String> d = EvaluationRunner.dedupe(List.of("a", "x", "a", "c"), Set.of("a", "c"));
        assertEquals(List.of("a", "x", "c"), d);
    }

    @Test
    void nearestRankPercentile() {
        List<Double> xs = new ArrayList<>();
        for (int i = 1; i <= 10; i++) xs.add((double) i);
        assertEquals(5.0, EvaluationRunner.percentile(xs, 0.5), 1e-9);
        assertEquals(10.0, EvaluationRunner.percentile(xs, 0.95), 1e-9);
    }

    @Test
    void devSplitIsStratifiedAndDeterministic() {
        List<EvaluationRunner.Query> queries = new ArrayList<>();
        String[] groups = {"A", "B", "C", "D", "E", "F"};
        int id = 0;
        for (String g : groups) {
            for (int i = 0; i < 8; i++) queries.add(query("q" + (id++), g, 1));
        }
        Set<String> dev1 = EvaluationRunner.devIds(queries, 42L);
        Set<String> dev2 = EvaluationRunner.devIds(queries, 42L);
        assertEquals(dev1, dev2);
        // Each group of 8 contributes exactly 4 to dev.
        assertEquals(24, dev1.size());
        for (String g : groups) {
            long inDev = queries.stream().filter(q -> q.group().equals(g) && dev1.contains(q.id())).count();
            assertEquals(4, inDev, "group " + g);
        }
    }

    @Test
    void bootstrapOfConstantDiffsHasZeroWidthCi() {
        double[] r = EvaluationRunner.bootstrapCi(new double[]{0.25, 0.25, 0.25}, 500, 42L);
        assertEquals(0.25, r[0], 1e-12);
        assertEquals(0.25, r[1], 1e-12);
        assertEquals(0.25, r[2], 1e-12);
    }

    @Test
    void bootstrapIsDeterministicForFixedSeedAndBracketsMean() {
        double[] diffs = {0.0, 1.0, 0.5, -0.5, 0.2, 0.8, 0.1, 0.0};
        double[] a = EvaluationRunner.bootstrapCi(diffs, 2000, 42L);
        double[] b = EvaluationRunner.bootstrapCi(diffs, 2000, 42L);
        assertEquals(a[1], b[1]);
        assertEquals(a[2], b[2]);
        assertEquals(0.2625, a[0], 1e-12);
        assertEquals(true, a[1] <= a[0] && a[0] <= a[2], "CI must bracket the mean");
    }
}
