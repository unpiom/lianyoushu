package com.lianji.fitlog;

/**
 * Keeps every timestamp in a draft on one timeline. Its origin matches the
 * original wall timestamp, but only elapsedRealtime advances it during a boot.
 */
final class WorkoutClock {
    final long boot;
    final long elapsed;
    final long time;

    WorkoutClock(long boot, long elapsed, long time) {
        this.boot = boot;
        this.elapsed = elapsed;
        this.time = time;
    }

    long timeAt(long elapsedNow) {
        return time + Math.max(0, elapsedNow - elapsed);
    }

    WorkoutClock checkpoint(long elapsedNow) {
        return new WorkoutClock(boot, elapsedNow, timeAt(elapsedNow));
    }

    WorkoutClock resume(long currentBoot, long elapsedNow, long wallNow, long lastEvent) {
        // Pre-v7 drafts only have wall timestamps. Import once, never before the last event.
        if (time == 0) return new WorkoutClock(currentBoot, elapsedNow, Math.max(lastEvent, wallNow));
        if (currentBoot == boot && elapsedNow >= elapsed) return this;
        // A reboot breaks the monotonic timeline. Keep saved progress, excluding the unknown gap.
        return new WorkoutClock(currentBoot, elapsedNow, time);
    }
}
