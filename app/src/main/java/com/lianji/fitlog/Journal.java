package com.lianji.fitlog;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;

final class Journal {
    static class Measurement {
        final LocalDate date;
        final double value;

        Measurement(LocalDate date, double value) {
            this.date = date;
            this.value = value;
        }
    }

    static final class Weight extends Measurement {
        final boolean locked;

        Weight(LocalDate date, double kg, boolean locked) {
            super(date, kg);
            this.locked = locked;
        }
    }

    static final class Exercise {
        final String name;
        final int sets;

        Exercise(String name, int sets) {
            this.name = name;
            this.sets = sets;
        }
    }

    static final class Plan {
        final long id;
        final String name;
        final int days;
        final int minutes;
        final List<Exercise> exercises;
        final boolean temporary;
        final LocalDate effectiveFrom;
        final LocalDate effectiveUntil;

        Plan(long id, String name, int days, int minutes, List<Exercise> exercises) {
            this(id, name, days, minutes, exercises, false);
        }

        Plan(long id, String name, int days, int minutes, List<Exercise> exercises, boolean temporary) {
            this(id, name, days, minutes, exercises, temporary, LocalDate.MIN, LocalDate.MAX);
        }

        Plan(long id, String name, int days, int minutes, List<Exercise> exercises, boolean temporary,
             LocalDate effectiveFrom, LocalDate effectiveUntil) {
            this.id = id;
            this.name = name;
            this.days = days;
            this.minutes = minutes;
            this.exercises = exercises;
            this.temporary = temporary;
            this.effectiveFrom = effectiveFrom;
            this.effectiveUntil = effectiveUntil;
        }

        boolean repeatsOn(LocalDate date) {
            return !temporary && !date.isBefore(effectiveFrom) && date.isBefore(effectiveUntil)
                    && (days & dayBit(date.getDayOfWeek())) != 0;
        }
    }

    enum Source { FIXED, FLEXIBLE, TEMPORARY }

    static String newSessionId() {
        return java.util.UUID.randomUUID().toString().replace("-", "");
    }

    static final class Session {
        final String sessionId;
        final Source source;
        final LocalDate date;
        final Plan plan;
        final boolean done;
        final Long durationSeconds;
        final List<SetLog> sets;

        Session(LocalDate date, Plan plan, boolean done) {
            this(date, plan, done, null, new ArrayList<>());
        }

        Session(LocalDate date, Plan plan, boolean done, Long durationSeconds, List<SetLog> sets) {
            this(date, plan, done, durationSeconds, sets, null,
                    plan.temporary ? Source.TEMPORARY : plan.days == 0 ? Source.FLEXIBLE : Source.FIXED);
        }

        static Session card(LocalDate day, Plan template) {
            return new Session(day, template, false, null, Collections.emptyList(), null, Source.FLEXIBLE);
        }

        Session(LocalDate date, Plan plan, boolean done, Long durationSeconds, List<SetLog> sets,
                String sessionId, Source source) {
            this.sessionId = sessionId;
            this.source = source;
            this.date = date;
            this.plan = plan;
            this.done = done;
            this.durationSeconds = durationSeconds;
            this.sets = sets;
        }
    }

    static final class SetLog {
        final int exerciseIndex;
        final Integer reps;
        final Double loadKg;
        final Long durationSeconds;

        SetLog(int exerciseIndex, Integer reps, Double loadKg) {
            this(exerciseIndex, reps, loadKg, null);
        }

        SetLog(int exerciseIndex, Integer reps, Double loadKg, Long durationSeconds) {
            this.exerciseIndex = exerciseIndex;
            this.reps = reps;
            this.loadKg = loadKg;
            this.durationSeconds = durationSeconds;
        }
    }

    static final class WorkoutDraft {
        static final int DEFAULT_REST_SECONDS = 60;

        final LocalDate date;
        final Plan plan;
        final long startedAt;
        final int restSeconds;
        final long restUntil;
        final List<SetLog> sets;
        final long setStartedAt;
        final int activeExerciseIndex;
        final WorkoutClock clock;
        final String sessionId;
        final Source source;

        static WorkoutDraft start(LocalDate date, Plan plan, WorkoutClock clock) {
            return start(new Session(date, plan, false), clock);
        }

        static WorkoutDraft start(Session session, WorkoutClock clock) {
            return new WorkoutDraft(session.date, session.plan, clock.time, DEFAULT_REST_SECONDS, 0,
                    Collections.emptyList(), session.plan.exercises.isEmpty() ? 0 : clock.time, 0, clock,
                    newSessionId(), session.source);
        }

        WorkoutDraft(LocalDate date, Plan plan, long startedAt, int restSeconds, long restUntil, List<SetLog> sets,
                     long setStartedAt, int activeExerciseIndex, WorkoutClock clock) {
            this(date, plan, startedAt, restSeconds, restUntil, sets, setStartedAt, activeExerciseIndex, clock,
                    newSessionId(), plan.temporary ? Source.TEMPORARY : plan.days == 0 ? Source.FLEXIBLE : Source.FIXED);
        }

        WorkoutDraft(LocalDate date, Plan plan, long startedAt, int restSeconds, long restUntil, List<SetLog> sets,
                     long setStartedAt, int activeExerciseIndex, WorkoutClock clock, String sessionId, Source source) {
            this.sessionId = sessionId;
            this.source = source;
            this.date = date;
            this.plan = plan;
            this.startedAt = startedAt;
            this.restSeconds = restSeconds;
            this.restUntil = restUntil;
            this.sets = sets;
            this.setStartedAt = setStartedAt;
            this.activeExerciseIndex = activeExerciseIndex;
            this.clock = clock;
        }

        WorkoutDraft resume(long boot, long elapsedNow, long wallNow) {
            long lastEvent = Math.max(Math.max(startedAt, setStartedAt), restUntil - restSeconds * 1000L);
            WorkoutClock resumed = clock.resume(boot, elapsedNow, wallNow, lastEvent);
            if (resumed == clock) return this;
            return new WorkoutDraft(date, plan, startedAt, restSeconds, restUntil, sets, setStartedAt,
                    activeExerciseIndex, resumed, sessionId, source);
        }

        boolean setRunning() {
            return setStartedAt > 0;
        }

        boolean hasSetRemaining(int exerciseIndex) {
            return exerciseIndex >= 0 && exerciseIndex < plan.exercises.size()
                    && (plan.temporary || completedSets(exerciseIndex) < plan.exercises.get(exerciseIndex).sets);
        }

        WorkoutDraft startSet(int exerciseIndex, long elapsedNow) {
            if (setRunning() || !hasSetRemaining(exerciseIndex)) return this;
            return new WorkoutDraft(date, plan, startedAt, restSeconds, 0, sets, clock.timeAt(elapsedNow),
                    exerciseIndex, clock, sessionId, source);
        }

        WorkoutDraft completeSet(Integer reps, Double loadKg, long elapsedNow) {
            if (!setRunning()) return this;
            List<SetLog> updated = new ArrayList<>(sets);
            updated.add(new SetLog(activeExerciseIndex, reps, loadKg, setElapsedSeconds(elapsedNow)));
            long until = clock.timeAt(elapsedNow) + restSeconds * 1000L;
            return new WorkoutDraft(date, plan, startedAt, restSeconds, until, updated, 0, activeExerciseIndex, clock, sessionId, source);
        }

        WorkoutDraft undoSet() {
            if (sets.isEmpty()) return this;
            List<SetLog> updated = new ArrayList<>(sets);
            SetLog removed = updated.remove(updated.size() - 1);
            int exercise = setRunning() ? activeExerciseIndex : removed.exerciseIndex;
            return new WorkoutDraft(date, plan, startedAt, restSeconds, 0, updated, setStartedAt, exercise, clock, sessionId, source);
        }

        WorkoutDraft skipRest() {
            return new WorkoutDraft(date, plan, startedAt, restSeconds, 0, sets, setStartedAt, activeExerciseIndex, clock, sessionId, source);
        }

        WorkoutDraft changeRest(int seconds, long elapsedNow) {
            long now = clock.timeAt(elapsedNow);
            long until = restUntil > now ? now + seconds * 1000L : restUntil;
            return new WorkoutDraft(date, plan, startedAt, seconds, until, sets, setStartedAt, activeExerciseIndex, clock, sessionId, source);
        }

        long restRemainingSeconds(long elapsedNow) {
            return Math.max(0, (restUntil - clock.timeAt(elapsedNow) + 999) / 1000);
        }

        long elapsedSeconds(long elapsedNow) {
            return Math.max(0, (clock.timeAt(elapsedNow) - startedAt) / 1000);
        }

        long setElapsedSeconds(long elapsedNow) {
            return setRunning() ? Math.max(0, (clock.timeAt(elapsedNow) - setStartedAt) / 1000) : 0;
        }

        int completedSets(int exerciseIndex) {
            int count = 0;
            for (SetLog set : sets) {
                if (set.exerciseIndex == exerciseIndex) count++;
            }
            return count;
        }

        int plannedSets() {
            int count = 0;
            for (Exercise exercise : plan.exercises) count += exercise.sets;
            return count;
        }
    }

    static final class Week {
        final LocalDate start;
        final List<Session> sessions = new ArrayList<>();

        Week(LocalDate today, List<Plan> plans, List<Session> checkIns, List<WorkoutDraft> drafts) {
            start = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            for (int offset = 0; offset < 7; offset++) {
                for (Session session : sessionsOn(start.plusDays(offset), plans, checkIns, drafts)) {
                    if (!session.plan.temporary) sessions.add(session);
                }
            }
        }

        List<Session> on(LocalDate date) {
            List<Session> result = new ArrayList<>();
            for (Session session : sessions) {
                if (session.date.equals(date)) result.add(session);
            }
            return result;
        }

        int completed() {
            int count = 0;
            for (Session session : sessions) {
                if (session.done) count++;
            }
            return count;
        }
    }

    static List<Session> sessionsOn(LocalDate date, List<Plan> plans, List<Session> checkIns) {
        return sessionsOn(date, plans, checkIns, Collections.emptyList());
    }

    static List<Session> sessionsOn(LocalDate date, List<Plan> plans, List<Session> checkIns, List<WorkoutDraft> drafts) {
        Map<Long, Session> sessions = new TreeMap<>();
        for (Plan plan : plans) {
            if (plan.repeatsOn(date)) {
                sessions.put(plan.id, new Session(date, plan, false));
            }
        }
        for (WorkoutDraft draft : drafts) {
            if (draft.date.equals(date) && (draft.source == Source.FIXED || sessions.containsKey(draft.plan.id))) {
                sessions.put(draft.plan.id, new Session(date, draft.plan, false));
            }
        }
        for (Session checkIn : checkIns) {
            if (checkIn.date.equals(date) && (checkIn.source == Source.FIXED || sessions.containsKey(checkIn.plan.id))) {
                sessions.put(checkIn.plan.id, checkIn);
            }
        }
        return new ArrayList<>(sessions.values());
    }

    static int dayBit(DayOfWeek weekday) {
        return 1 << (weekday.getValue() - 1);
    }

    static <T extends Measurement> List<T> between(List<T> readings, LocalDate first, LocalDate last) {
        List<T> result = new ArrayList<>();
        for (T reading : readings) {
            if (!reading.date.isBefore(first) && !reading.date.isAfter(last)) result.add(reading);
        }
        return result;
    }

    static double average(List<Weight> weights) {
        double sum = 0;
        for (Weight weight : weights) sum += weight.value;
        return weights.isEmpty() ? Double.NaN : sum / weights.size();
    }

    enum Direction { UNSET, LOSS, GAIN }

    static final class Goal {
        final double kg;
        final Direction direction;

        Goal(double kg, Direction direction) {
            this.kg = kg;
            this.direction = direction;
        }

        // Express both directions as a gap that shrinks to zero on reaching the goal.
        double gap(double weight) {
            if (direction == Direction.UNSET) throw new IllegalStateException("Missing goal direction");
            return direction == Direction.GAIN ? kg - weight : weight - kg;
        }
    }

    enum ForecastStatus { NEEDS_DIRECTION, WAITING, REACHED, NEEDS_UPDATE, NO_VARIATION, ESTIMATED }

    static final int FORECAST_WINDOW_DAYS = 30;
    static final int MIN_FORECAST_RECORDS = 6;
    static final int MIN_FORECAST_SPAN_DAYS = 5;
    static final int MAX_LAST_RECORD_AGE_DAYS = 7;
    static final int MAX_FORECAST_DAYS = 56;
    private static final int FORECAST_DRAWS = 4096;

    static final class Forecast {
        final ForecastStatus status;
        final int records;
        final long span;
        final double kgPerWeek;
        final LocalDate date;
        final double probability;
        final int maxDays;
        final LocalDate deadline;

        Forecast(ForecastStatus status, int records, long span, double kgPerWeek, LocalDate date,
                 int maxDays, LocalDate deadline) {
            this(status, records, span, kgPerWeek, date, Double.NaN, maxDays, deadline);
        }

        Forecast(ForecastStatus status, int records, long span, double kgPerWeek, LocalDate date,
                 double probability, int maxDays, LocalDate deadline) {
            this.status = status;
            this.records = records;
            this.span = span;
            this.kgPerWeek = kgPerWeek;
            this.date = date;
            this.probability = probability;
            this.maxDays = maxDays;
            this.deadline = deadline;
        }
    }

    static Forecast forecast(List<Weight> weights, LocalDate today, Goal goal, LocalDate requestedDeadline) {
        return distribution(weights, today, goal).at(today, requestedDeadline);
    }

    static final class Distribution {
        private final Forecast summary;
        private final double[] probabilities;

        Distribution(Forecast summary, double[] probabilities) {
            this.summary = summary;
            this.probabilities = probabilities;
        }

        Forecast at(LocalDate today, LocalDate requestedDeadline) {
            long days = ChronoUnit.DAYS.between(today, requestedDeadline);
            if (days < 0 || days > MAX_FORECAST_DAYS) {
                throw new IllegalArgumentException("Deadline outside forecast horizon");
            }
            int index = (int) Math.min(days, summary.maxDays);
            return new Forecast(summary.status, summary.records, summary.span, summary.kgPerWeek, summary.date,
                    probabilities == null ? Double.NaN : probabilities[index], summary.maxDays, today.plusDays(index));
        }
    }

    static Distribution distribution(List<Weight> weights, LocalDate today, Goal goal) {
        List<Weight> sample = between(weights, today.minusDays(FORECAST_WINDOW_DAYS - 1), today);
        sample.sort(Comparator.comparing(weight -> weight.date));
        int count = sample.size();
        LocalDate start = count == 0 ? today : sample.get(0).date;
        LocalDate lastDay = count == 0 ? today : sample.get(count - 1).date;
        long span = ChronoUnit.DAYS.between(start, lastDay);
        int maxDays = forecastLimit(span);
        if (goal.direction == Direction.UNSET) {
            return new Distribution(new Forecast(ForecastStatus.NEEDS_DIRECTION, count, span, 0, null, maxDays, today), null);
        }
        if (count > 0 && goal.gap(sample.get(count - 1).value) <= 0) {
            return new Distribution(new Forecast(ForecastStatus.REACHED, count, span, 0, lastDay, maxDays, today), null);
        }
        if (count < MIN_FORECAST_RECORDS || span < MIN_FORECAST_SPAN_DAYS) {
            return new Distribution(new Forecast(ForecastStatus.WAITING, count, span, 0, null, maxDays, today), null);
        }
        if (lastDay.isBefore(today.minusDays(MAX_LAST_RECORD_AGE_DAYS))) {
            return new Distribution(new Forecast(ForecastStatus.NEEDS_UPDATE, count, span, 0, null, maxDays, today), null);
        }

        double meanDay = 0;
        for (Weight weight : sample) meanDay += ChronoUnit.DAYS.between(start, weight.date);
        meanDay /= count;
        double meanWeight = average(sample);
        double variance = 0;
        double covariance = 0;
        for (Weight weight : sample) {
            double dayDelta = ChronoUnit.DAYS.between(start, weight.date) - meanDay;
            variance += dayDelta * dayDelta;
            covariance += dayDelta * (weight.value - meanWeight);
        }
        double slope = covariance / variance;
        double weekly = slope * 7;
        double squaredError = 0;
        for (Weight weight : sample) {
            double day = ChronoUnit.DAYS.between(start, weight.date) - meanDay;
            double error = weight.value - (meanWeight + slope * day);
            squaredError += error * error;
        }
        if (squaredError <= 1e-12) {
            return new Distribution(new Forecast(ForecastStatus.NO_VARIATION, count, span, weekly, null, maxDays, today), null);
        }
        double todayOffset = ChronoUnit.DAYS.between(start, today) - meanDay;
        double gapSlope = goal.direction == Direction.GAIN ? -slope : slope;
        int[] crossings = crossingDays(count, squaredError, variance, goal.gap(meanWeight), gapSlope, todayOffset, maxDays);
        int reached = 0;
        double[] probabilities = new double[crossings.length];
        LocalDate estimated = null;
        for (int day = 0; day < crossings.length; day++) {
            reached += crossings[day];
            probabilities[day] = (double) reached / FORECAST_DRAWS;
            if (estimated == null && reached * 2 >= FORECAST_DRAWS) estimated = today.plusDays(day);
        }
        Forecast summary = new Forecast(ForecastStatus.ESTIMATED, count, span, weekly, estimated, maxDays, today);
        return new Distribution(summary, probabilities);
    }

    private static int forecastLimit(long span) {
        if (span >= 14) return MAX_FORECAST_DAYS;
        if (span >= 7) return 14;
        return 7;
    }

    private static int[] crossingDays(int count, double squaredError, double daySumOfSquares,
                                      double meanGap, double slope, double todayOffset, int maxDays) {
        // Sample the fitted line's joint posterior under a Gaussian residual model with unknown variance.
        // Centering the days makes the intercept and slope independent conditional on that variance.
        Random random = new Random(0L);
        double meanScale = 1.0 / Math.sqrt(count);
        double slopeScale = 1.0 / Math.sqrt(daySumOfSquares);
        int[] crossings = new int[maxDays + 1];
        for (int draw = 0; draw < FORECAST_DRAWS; draw++) {
            double chiSquare = 0;
            for (int degree = 0; degree < count - 2; degree++) {
                double normal = random.nextGaussian();
                chiSquare += normal * normal;
            }
            double residualScale = Math.sqrt(squaredError / chiSquare);
            double sampledGap = meanGap + residualScale * meanScale * random.nextGaussian();
            double sampledSlope = slope + residualScale * slopeScale * random.nextGaussian();
            double gapToday = sampledGap + sampledSlope * todayOffset;
            if (gapToday <= 0) {
                crossings[0]++;
            } else if (sampledSlope < 0) {
                double day = Math.ceil(gapToday / -sampledSlope);
                if (day <= maxDays) crossings[(int) day]++;
            }
        }
        return crossings;
    }

    private Journal() { }
}
