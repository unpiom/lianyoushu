package com.lianji.fitlog;

import java.time.LocalDate;
import java.util.List;

final class Readings {
    final LocalDate today;
    final List<Journal.Weight> recent;
    final Double todayWeight;
    final double weekAverage;

    Readings(Store store, LocalDate today) {
        this.today = today;
        recent = store.weights(today.minusDays(Journal.FORECAST_WINDOW_DAYS - 1), today);
        Journal.Weight last = recent.isEmpty() ? null : recent.get(recent.size() - 1);
        todayWeight = last != null && today.equals(last.date) ? last.value : null;
        weekAverage = Journal.average(Journal.between(recent, today.minusDays(6), today));
    }
}
