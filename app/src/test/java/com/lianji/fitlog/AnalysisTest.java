package com.lianji.fitlog;

import org.junit.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static com.lianji.fitlog.Journal.*;
import static org.junit.Assert.*;

public class AnalysisTest {
    private final LocalDate day = LocalDate.of(2024, 3, 4);
    private final Goal loss = new Goal(69, Direction.LOSS);

    private List<Weight> series(int size) {
        List<Weight> result = new ArrayList<>();
        for (int i = size - 1; i >= 0; i--) result.add(new Weight(day.minusDays(i), 70, true));
        return result;
    }

    @Test public void requiresRecentObservationsAndAnOutstandingGoal() {
        assertNull(RecordForecast.estimate(series(2), day, loss));
        assertNull(RecordForecast.estimate(series(100), day.plusDays(5), loss));
        assertNull(RecordForecast.estimate(series(100), day, new Goal(70, Direction.LOSS)));
        assertNull(RecordForecast.estimate(series(100), day, new Goal(69, Direction.GAIN)));
        assertNull(RecordForecast.estimate(series(100), day, new Goal(69, Direction.UNSET)));
        assertNull(RecordForecast.estimate(series(100), day, null));
    }

    @Test public void calendarWindowsMatureBeforeUse() {
        for (int h = 0; h < 3; h++) {
            int size = RecordForecast.MIN_WINDOWS + RecordForecast.HORIZONS[h] + 2;
            RecordForecast before = RecordForecast.estimate(series(size - 1), day, loss);
            assertEquals(h, before.probability.length);
            RecordForecast ready = RecordForecast.estimate(series(size), day, loss);
            assertEquals(h + 1, ready.probability.length);
            assertEquals(20, ready.windows);
            assertEquals(1.0 / 22, ready.probability[h], 1e-12);
        }
    }

    @Test public void noFutureOrExpiredDataInfluencesEstimates() {
        List<Weight> history = series(120);
        RecordForecast expected = RecordForecast.estimate(history, day, loss);
        history.add(new Weight(day.plusDays(1), 65, true));
        history.add(new Weight(day.minusDays(365), 92, true));
        Collections.reverse(history);
        RecordForecast actual = RecordForecast.estimate(history, day, loss);
        assertEquals(expected.windows, actual.windows);
        assertArrayEquals(expected.probability, actual.probability, 0);
    }

    @Test public void missingDaysHaveNoImputedHit() {
        List<Weight> history = series(100);
        history.removeIf(w -> w.date.isAfter(day.minusDays(85)) && w.date.isBefore(day.minusDays(65)));
        RecordForecast result = RecordForecast.estimate(history, day, loss);
        assertTrue(result.windows < 42);
        for (double p : result.probability) assertEquals(1.0 / (result.windows + 2), p, 1e-12);
    }

    @Test public void inclusiveCrossingsMirroredAndCumulative() {
        List<Weight> history = series(100);
        history.set(50, new Weight(history.get(50).date, 69, true));
        RecordForecast a = RecordForecast.estimate(history, day, loss);
        history.set(50, new Weight(history.get(50).date, 71, true));
        RecordForecast b = RecordForecast.estimate(history, day, new Goal(71, Direction.GAIN));
        assertArrayEquals(a.probability, b.probability, 1e-12);
        assertTrue(a.probability[0] > 0);
        assertTrue(a.probability[1] > a.probability[0]);
        assertTrue(a.probability[2] > a.probability[1]);
        assertTrue(a.probability[2] < 1);
        assertEquals(1.5 / 44, a.probability[0], 1e-12);
    }

    private Session session(int ago, boolean temporary, boolean done, SetLog... sets) {
        Plan plan = new Plan(1, "计划", 127, 20,
                Arrays.asList(new Exercise("深蹲", 2), new Exercise("硬拉", 1)), temporary);
        return new Session(day.minusDays(ago), plan, done, temporary ? null : 60L, Arrays.asList(sets));
    }

    @Test public void equalPeriodsDistinctDaysAndSnapshots() {
        TrainingStats stats = new TrainingStats(day, Arrays.asList(
                session(28, false, true), session(27, false, true, new SetLog(0, 5, 10.0)),
                session(14, false, true), session(13, false, true),
                session(0, false, true, new SetLog(0, 4, 12.5), new SetLog(1, 2, 30.0)),
                session(0, true, true, new SetLog(0, 3, 20.0)), session(0, true, false), session(-1, true, true)));
        assertEquals(2, stats.previous.sessions);
        assertEquals(3, stats.recent.sessions);
        assertEquals(2, stats.recent.days.size());
        assertEquals(1, stats.recent.temporary);
        assertEquals(2, stats.recent.timed);
        assertEquals(120, stats.recent.seconds);
        assertEquals(170, stats.recent.total.volume, 0);
        assertEquals(9, stats.recent.total.reps);
        assertEquals(2, stats.movements.size());
        TrainingStats.Movement squat = stats.movements.get("深蹲");
        assertEquals(50, squat.previous.volume, 0);
        assertEquals(110, squat.recent.volume, 0);
        assertEquals(20, squat.recent.maxLoad, 0);
    }

    @Test public void missingFieldsAreDistinctFromZero() {
        TrainingStats stats = new TrainingStats(day, Collections.singletonList(session(0, false, true,
                new SetLog(1, 6, null), new SetLog(1, null, 10.0), new SetLog(0, 8, 0.0))));
        assertEquals(3, stats.recent.total.sets);
        assertEquals(2, stats.recent.total.withReps);
        assertEquals(1, stats.recent.total.withVolume);
        assertEquals(0, stats.recent.total.volume, 0);
        assertEquals(0, stats.movements.get("硬拉").recent.withVolume);
        assertEquals(10, stats.movements.get("硬拉").recent.maxLoad, 0);
        assertNull(stats.previous.total.maxLoad);
    }
}
