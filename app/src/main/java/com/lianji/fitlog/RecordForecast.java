package com.lianji.fitlog;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;

/** Empirical probability of at least one recorded crossing, conditional on past logging habits. */
final class RecordForecast {
    static final int DAYS = 365;
    static final int MIN_WINDOWS = 20;
    static final int[] HORIZONS = {7, 14, 56};
    final int windows;
    final double[] probability;

    private RecordForecast(int windows, double[] probability) {
        this.windows = windows;
        this.probability = probability;
    }

    static RecordForecast estimate(List<Journal.Weight> history, LocalDate today, Journal.Goal goal) {
        return estimate(history, today, goal, true);
    }

    // The baseline uses raw changes from the last measurement, with no reflection.
    static RecordForecast estimate(List<Journal.Weight> history, LocalDate today, Journal.Goal goal,
                                   boolean stabilize) {
        if (goal == null || goal.direction == Journal.Direction.UNSET) return null;
        double[] weights = new double[DAYS];
        Arrays.fill(weights, Double.NaN);
        long first = today.toEpochDay() - DAYS + 1;
        for (Journal.Weight w : history) {
            long i = w.date.toEpochDay() - first;
            if (i >= 0 && i < DAYS) weights[(int) i] = w.value;
        }
        double[] anchors = new double[DAYS];
        Arrays.fill(anchors, Double.NaN);
        int[] eligible = new int[DAYS];
        for (int i = 6; i < DAYS; i++) {
            int count = 0;
            double sum = 0, last = Double.NaN;
            for (int j = i - 6; j <= i; j++) {
                if (Double.isNaN(weights[j])) continue;
                sum += weights[j];
                count++;
                last = weights[j];
            }
            if (i == DAYS - 1 && (count < 3 || goal.gap(last) <= 0)) return null;
            eligible[i] = eligible[i - 1];
            if (count >= 3) {
                anchors[i] = stabilize ? (sum / count + last) * 0.5 : last;
                eligible[i]++;
            }
        }

        // All displayed horizons use the same completed historical windows, ensuring monotonicity.
        int levels = HORIZONS.length;
        while (levels > 0 && eligible[DAYS - 1 - HORIZONS[levels - 1]] < MIN_WINDOWS) levels--;
        if (levels == 0) return new RecordForecast(eligible[DAYS - 1 - HORIZONS[0]], new double[0]);
        int limit = DAYS - 1 - HORIZONS[levels - 1];
        double[] hits = new double[levels];
        double gap = goal.gap(anchors[DAYS - 1]);
        for (int start = 6; start <= limit; start++) {
            if (Double.isNaN(anchors[start])) continue;
            int offset = 1;
            // Reflect the historical path to avoid assuming that a past weight change
            // will continue in the same direction. Both paths use the same observed dates.
            boolean reached = false, reflected = false;
            for (int k = 0; k < levels; k++) {
                while (offset <= HORIZONS[k]) {
                    double observed = weights[start + offset++];
                    if (Double.isNaN(observed)) continue;
                    double progress = goal.gap(anchors[start]) - goal.gap(observed);
                    reached |= progress >= gap - 1e-9;
                    reflected |= -progress >= gap - 1e-9;
                }
                if (reached) hits[k] += stabilize ? 0.5 : 1;
                if (stabilize && reflected) hits[k] += 0.5;
            }
        }
        int n = eligible[limit];
        for (int k = 0; k < levels; k++) hits[k] = (hits[k] + 1) / (n + 2);
        return new RecordForecast(n, hits);
    }
}
