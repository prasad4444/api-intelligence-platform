package com.apiintel.developerstudio;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Pure baseline-vs-current comparison for post-deployment verification.
 *
 * <p>{@code errorRate} is expressed in percent (2.5 means 2.5%),
 * {@code p95Ms} is the 95th-percentile latency in milliseconds,
 * {@code volume} is the request count over the window, and
 * {@code signatures} are the distinct error signatures observed.</p>
 */
public final class SplunkComparison {

    public enum Verdict {
        HEALTHY, DEGRADED, CRITICAL
    }

    public record Snapshot(double errorRate, double p95Ms, long volume, Set<String> signatures) {
        public Snapshot {
            signatures = signatures == null ? Set.of() : Set.copyOf(signatures);
        }
    }

    public record Result(Verdict verdict, List<String> reasons, List<String> newSignatures) {
    }

    private SplunkComparison() {
    }

    public static Result compare(Snapshot baseline, Snapshot current) {
        if (baseline == null || current == null) {
            throw new IllegalArgumentException("baseline and current snapshots are required");
        }
        List<String> reasons = new ArrayList<>();
        Verdict verdict = Verdict.HEALTHY;

        // --- Error rate (percentage points + relative movement) ---
        double errorDelta = current.errorRate() - baseline.errorRate();
        double errorRelative = baseline.errorRate() > 0
                ? errorDelta / baseline.errorRate() : (errorDelta > 0 ? Double.POSITIVE_INFINITY : 0);
        if (errorDelta >= 2.0 || (current.errorRate() >= 5.0 && errorDelta >= 1.0)) {
            verdict = worst(verdict, Verdict.CRITICAL);
            reasons.add(String.format(
                    "Error rate rose %.2f%% -> %.2f%% (+%.2f points)", baseline.errorRate(),
                    current.errorRate(), errorDelta));
        } else if (errorDelta >= 0.5 && errorRelative >= 0.5) {
            verdict = worst(verdict, Verdict.DEGRADED);
            reasons.add(String.format(
                    "Error rate rose %.2f%% -> %.2f%% (+%.2f points)", baseline.errorRate(),
                    current.errorRate(), errorDelta));
        }

        // --- p95 latency ---
        if (baseline.p95Ms() > 0) {
            double latencyRatio = current.p95Ms() / baseline.p95Ms();
            if (latencyRatio >= 2.0) {
                verdict = worst(verdict, Verdict.CRITICAL);
                reasons.add(String.format("p95 latency doubled: %.0fms -> %.0fms",
                        baseline.p95Ms(), current.p95Ms()));
            } else if (latencyRatio >= 1.25) {
                verdict = worst(verdict, Verdict.DEGRADED);
                reasons.add(String.format("p95 latency up %.0f%%: %.0fms -> %.0fms",
                        (latencyRatio - 1) * 100, baseline.p95Ms(), current.p95Ms()));
            }
        }

        // --- Volume collapse (possible outage / traffic not arriving) ---
        if (baseline.volume() > 0) {
            double volumeRatio = (double) current.volume() / baseline.volume();
            if (volumeRatio <= 0.3) {
                verdict = worst(verdict, Verdict.CRITICAL);
                reasons.add(String.format("Request volume collapsed: %d -> %d",
                        baseline.volume(), current.volume()));
            } else if (volumeRatio <= 0.6) {
                verdict = worst(verdict, Verdict.DEGRADED);
                reasons.add(String.format("Request volume down sharply: %d -> %d",
                        baseline.volume(), current.volume()));
            }
        }

        // --- New error signatures ---
        Set<String> newSignatures = new LinkedHashSet<>(current.signatures());
        newSignatures.removeAll(baseline.signatures());
        if (newSignatures.size() >= 3) {
            verdict = worst(verdict, Verdict.CRITICAL);
            reasons.add(newSignatures.size() + " new error signatures appeared");
        } else if (!newSignatures.isEmpty()) {
            verdict = worst(verdict, Verdict.DEGRADED);
            reasons.add(newSignatures.size() + " new error signature(s) appeared");
        }

        if (reasons.isEmpty()) {
            reasons.add("Error rate, p95 latency, volume, and error signatures are in line with baseline.");
        }
        return new Result(verdict, List.copyOf(reasons), List.copyOf(newSignatures));
    }

    private static Verdict worst(Verdict a, Verdict b) {
        return a.ordinal() >= b.ordinal() ? a : b;
    }
}
