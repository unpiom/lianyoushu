package com.lianji.fitlog;

import org.junit.Test;

import java.time.LocalDate;
import java.util.Collections;

import static org.junit.Assert.*;

public class WorkoutClockTest {
    private static final long WALL = 1_700_000_000_000L;
    private static final long START = 800_000L;
    private static final long BOOT = 20;
    private static final LocalDate DAY = LocalDate.of(2026, 12, 19);
    private static final Journal.Plan PLAN = new Journal.Plan(1, "卧推", 1, 30,
            Collections.singletonList(new Journal.Exercise("卧推", 2)));

    private static Journal.WorkoutDraft start() {
        return Journal.WorkoutDraft.start(DAY, PLAN, new WorkoutClock(BOOT, START, WALL));
    }

    private static Journal.WorkoutDraft checkpoint(Journal.WorkoutDraft draft, long elapsed) {
        return new Journal.WorkoutDraft(draft.date, draft.plan, draft.startedAt, draft.restSeconds, draft.restUntil,
                draft.sets, draft.setStartedAt, draft.activeExerciseIndex, draft.clock.checkpoint(elapsed));
    }

    @Test public void ninetySecondWorkoutIgnoresWallClockChanges() {
        for (long shift : new long[]{0, -3_600_000, 3_600_000}) {
            long end = START + 90_000;
            Journal.WorkoutDraft draft = start().resume(BOOT, end, WALL + 90_000 + shift);
            assertEquals(90, draft.elapsedSeconds(end));
            assertEquals(90, draft.setElapsedSeconds(end));
            Journal.WorkoutDraft done = draft.completeSet(10, 30.0, end);
            assertEquals(Long.valueOf(90), done.sets.get(0).durationSeconds);
            assertEquals(60, done.restRemainingSeconds(end));
            assertSame(done, done.completeSet(null, null, end));
        }
    }

    @Test public void restAndNextSetUseTheSameTimelineAfterReload() {
        long end = START + 30_000;
        Journal.WorkoutDraft rest = checkpoint(start().completeSet(null, null, end), end + 1_000)
                .resume(BOOT, end + 15_000, WALL - 3_600_000);
        assertEquals(45, rest.restRemainingSeconds(end + 15_001));
        assertEquals(1, rest.restRemainingSeconds(end + 59_999));
        assertEquals(0, rest.restRemainingSeconds(end + 60_000));
        assertEquals(0, rest.changeRest(90, end + 60_000).restRemainingSeconds(end + 60_000));
        Journal.WorkoutDraft longer = rest.changeRest(90, end + 20_000);
        assertEquals(90, longer.restRemainingSeconds(end + 20_000));
        assertEquals(0, longer.skipRest().restRemainingSeconds(end + 20_000));
        Journal.WorkoutDraft next = longer.startSet(0, end + 21_000);
        assertEquals(0, next.restRemainingSeconds(end + 21_000));
        assertEquals(10, next.setElapsedSeconds(end + 31_000));
        assertEquals(61, next.elapsedSeconds(end + 31_000));
        assertEquals(10, next.undoSet().setElapsedSeconds(end + 31_000));
        assertSame(next, next.startSet(0, end + 32_000));
    }

    @Test public void sameBootIncludesSleepAndTimeOutsideApp() {
        Journal.WorkoutDraft saved = checkpoint(start(), START + 15_000);
        Journal.WorkoutDraft resumed = saved.resume(BOOT, START + 75_000, WALL + 5_000);
        assertEquals(75, resumed.elapsedSeconds(START + 75_000));
        assertEquals(75, resumed.setElapsedSeconds(START + 75_000));
    }

    @Test public void rebootResumesLastCheckpointEvenWithHigherUptime() {
        Journal.WorkoutDraft saved = checkpoint(start(), START + 42_500);
        for (long elapsed : new long[]{5_000, START + 150_000}) {
            Journal.WorkoutDraft resumed = saved.resume(BOOT + 1, elapsed, WALL + 86_400_000);
            assertEquals(42, resumed.elapsedSeconds(elapsed));
            assertEquals(43, resumed.setElapsedSeconds(elapsed + 500));
            assertEquals(50, resumed.elapsedSeconds(elapsed + 7_500));
        }
    }

    @Test public void uptimeResetNeverMakesAnActiveRestLonger() {
        Journal.WorkoutDraft saved = checkpoint(start().completeSet(8, null, START + 30_000), START + 45_000);
        Journal.WorkoutDraft resumed = saved.resume(BOOT, 1000, WALL - 86_400_000);
        assertEquals(45, resumed.restRemainingSeconds(1000));
        assertEquals(0, resumed.restRemainingSeconds(46_000));
        assertEquals(90, resumed.elapsedSeconds(46_000));
        assertEquals(Long.valueOf(30), resumed.sets.get(0).durationSeconds);
    }

    @Test public void legacyDraftImportsWallTimeOnlyOnce() {
        Journal.WorkoutDraft old = new Journal.WorkoutDraft(DAY, PLAN, WALL, 60, 0, Collections.emptyList(),
                WALL + 30_000, 0, new WorkoutClock(0, 0, 0));
        Journal.WorkoutDraft resumed = old.resume(BOOT, START, WALL + 40_000);
        assertEquals(40, resumed.elapsedSeconds(START));
        assertEquals(10, resumed.setElapsedSeconds(START));
        assertSame(resumed, resumed.resume(BOOT, START + 10_000, WALL - 3_600_000));
        assertEquals(20, resumed.setElapsedSeconds(START + 10_000));
        assertEquals(30, old.resume(BOOT, START, WALL - 1).elapsedSeconds(START));
    }

    @Test public void emptyPlanOnlyTimesTheWorkout() {
        Journal.Plan plan = new Journal.Plan(2, "跑步", 1, 30, Collections.emptyList());
        Journal.WorkoutDraft draft = Journal.WorkoutDraft.start(DAY, plan, new WorkoutClock(BOOT, START, WALL));
        assertFalse(draft.setRunning());
        assertSame(draft, draft.startSet(0, START));
        assertEquals(0, draft.setElapsedSeconds(START + 60_000));
        assertEquals(60, draft.elapsedSeconds(START + 60_000));
    }
}
