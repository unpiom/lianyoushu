package com.lianji.fitlog;

import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** Two equal calendar periods ending on the day selected in Review. */
final class TrainingStats {
    static final class Totals {
        int sets, withReps, withVolume;
        long reps;
        double volume;
        Double maxLoad;

        void add(Journal.SetLog set) {
            sets++;
            if (set.reps != null) {
                withReps++;
                reps += set.reps;
            }
            if (set.loadKg != null) {
                if (maxLoad == null || set.loadKg > maxLoad) maxLoad = set.loadKg;
                if (set.reps != null) {
                    withVolume++;
                    volume += set.loadKg * set.reps;
                }
            }
        }
    }

    static final class Period {
        final Set<LocalDate> days = new HashSet<>();
        final Totals total = new Totals();
        int sessions, temporary, timed;
        long seconds;

        void add(Journal.Session session) {
            sessions++;
            days.add(session.date);
            if (session.plan.temporary) temporary++;
            if (session.durationSeconds != null) {
                timed++;
                seconds += session.durationSeconds;
            }
            for (Journal.SetLog log : session.sets) total.add(log);
        }
    }

    static final class Movement {
        final Totals previous = new Totals(), recent = new Totals();
    }

    final Period previous = new Period(), recent = new Period();
    final Map<String, Movement> movements = new TreeMap<>();
    final LocalDate end;

    TrainingStats(LocalDate end, List<Journal.Session> history) {
        this.end = end;
        LocalDate first = end.minusDays(27);
        LocalDate middle = end.minusDays(13);
        for (Journal.Session session : history) {
            if (!session.done || session.date.isBefore(first) || session.date.isAfter(end)) continue;
            Period period = session.date.isBefore(middle) ? previous : recent;
            period.add(session);
            for (Journal.SetLog log : session.sets) {
                if (log.exerciseIndex < 0 || log.exerciseIndex >= session.plan.exercises.size()) continue;
                String name = session.plan.exercises.get(log.exerciseIndex).name.trim();
                Movement movement = movements.computeIfAbsent(name, key -> new Movement());
                (period == recent ? movement.recent : movement.previous).add(log);
            }
        }
    }
}
