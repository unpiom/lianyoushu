package com.lianji.fitlog;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

// One entry per home screen. Compare the actual inputs so restoring a backup also invalidates it.
final class ForecastCache {
    private LocalDate asOf;
    private Journal.Goal goal;
    private List<Journal.Weight> sample;
    private Journal.Distribution cached;

    Journal.Distribution get(LocalDate day, Journal.Goal target, List<Journal.Weight> weights) {
        if (target == null) {
            cached = null;
            return null;
        }
        if (cached == null || !day.equals(asOf) || target.kg != goal.kg || target.direction != goal.direction
                || !matches(weights)) {
            cached = Journal.distribution(weights, day, target);
            sample = new ArrayList<>(weights);
            goal = target;
            asOf = day;
        }
        return cached;
    }

    private boolean matches(List<Journal.Weight> weights) {
        if (weights.size() != sample.size()) return false;
        for (int i = 0; i < sample.size(); i++) {
            Journal.Weight a = sample.get(i), b = weights.get(i);
            if (!a.date.equals(b.date) || a.value != b.value) return false;
        }
        return true;
    }
}
