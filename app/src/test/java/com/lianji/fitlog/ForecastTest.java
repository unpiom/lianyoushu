package com.lianji.fitlog;

import org.junit.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static com.lianji.fitlog.Journal.Direction.*;
import static com.lianji.fitlog.Journal.ForecastStatus.*;
import static org.junit.Assert.*;

public class ForecastTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 19);

    private static List<Journal.Weight> readings(double... values) {
        List<Journal.Weight> result = new ArrayList<>();
        for (int i = 0; i < values.length; i++) {
            result.add(new Journal.Weight(TODAY.minusDays(values.length - 1 - i), values[i], true));
        }
        return result;
    }

    private static Journal.Forecast predict(List<Journal.Weight> sample, Journal.Direction direction, double kg, int days) {
        return Journal.forecast(sample, TODAY, new Journal.Goal(kg, direction), TODAY.plusDays(days));
    }

    @Test public void distributionReusedUntilInputsChange() {
        ForecastCache cache = new ForecastCache();
        Journal.Goal goal = new Journal.Goal(70, LOSS);
        List<Journal.Weight> sample = readings(71.8, 71, 70.6, 70.3, 70.1, 70.1);
        Journal.Distribution initial = cache.get(TODAY, goal, sample);
        for (int i = 0; i <= 7; i++) {
            assertSame(initial, cache.get(TODAY, new Journal.Goal(70, LOSS),
                    readings(71.8, 71, 70.6, 70.3, 70.1, 70.1)));
            assertEquals(predict(sample, LOSS, 70, i).probability, initial.at(TODAY, TODAY.plusDays(i)).probability, 0);
        }
        sample.set(5, new Journal.Weight(TODAY, 69, true));
        Journal.Distribution edited = cache.get(TODAY, goal, sample);
        assertNotSame(initial, edited);
        assertEquals(REACHED, edited.at(TODAY, TODAY).status);
        Journal.Distribution gain = cache.get(TODAY, new Journal.Goal(70, GAIN), sample);
        assertNotSame(edited, gain);
        Journal.Distribution higher = cache.get(TODAY, new Journal.Goal(71, GAIN), sample);
        assertNotSame(gain, higher);
        assertNotSame(higher, cache.get(TODAY.plusDays(1), new Journal.Goal(71, GAIN), sample));
        assertNull(cache.get(TODAY, null, sample));
    }

    @Test public void legacyGoalNeedsExplicitDirection() {
        Journal.Forecast result = predict(readings(60), UNSET, 65, 7);
        assertEquals(NEEDS_DIRECTION, result.status);
        assertTrue(Double.isNaN(result.probability));
        assertNull(result.date);
    }

    @Test public void measuredThresholdIsInclusiveAndDirectional() {
        assertEquals(WAITING, predict(readings(60), GAIN, 65, 7).status);
        assertEquals(WAITING, predict(readings(71), LOSS, 70, 7).status);
        assertEquals(REACHED, predict(readings(65), GAIN, 65, 7).status);
        assertEquals(REACHED, predict(readings(65), LOSS, 65, 7).status);
        assertEquals(REACHED, predict(readings(66), GAIN, 65, 7).status);
        assertEquals(REACHED, predict(readings(64), LOSS, 65, 7).status);
    }

    @Test public void latestMeasurementWinsEvenWhenInputIsUnsorted() {
        List<Journal.Weight> weights = readings(66, 64);
        Collections.reverse(weights);
        weights.add(new Journal.Weight(TODAY.plusDays(1), 67, true));
        assertEquals(WAITING, predict(weights, GAIN, 65, 0).status);
        Journal.Forecast reached = predict(weights, LOSS, 65, 0);
        assertEquals(REACHED, reached.status);
        assertEquals(TODAY, reached.date);
        assertTrue(Double.isNaN(reached.probability));
    }

    @Test public void estimatedCrossingTodayDoesNotMeanMeasuredSuccess() {
        List<Journal.Weight> weights = readings(71.8, 71, 70.6, 70.3, 70.1, 70.1);
        Journal.Forecast result = predict(weights, LOSS, 70, 0);
        assertEquals(ESTIMATED, result.status);
        assertEquals(TODAY, result.date);
        assertEquals(0.8042, result.probability, 0.001);
    }

    @Test public void mirroredGoalsHaveSameChancesAndOppositeWeightTrends() {
        List<Journal.Weight> gain = readings(60, 61, 60.5, 62, 62.5, 63);
        List<Journal.Weight> loss = readings(70, 69, 69.5, 68, 67.5, 67);
        double previous = 0;
        for (int day = 0; day <= 7; day++) {
            Journal.Forecast up = predict(gain, GAIN, 65, day);
            Journal.Forecast down = predict(loss, LOSS, 65, day);
            assertEquals(ESTIMATED, up.status);
            assertEquals(ESTIMATED, down.status);
            assertTrue(up.kgPerWeek > 0);
            assertEquals(-down.kgPerWeek, up.kgPerWeek, 1e-10);
            assertEquals(down.probability, up.probability, 0);
            assertNotNull(up.date);
            assertEquals(down.date, up.date);
            assertTrue(up.probability >= previous && up.probability <= 1);
            previous = up.probability;
        }
        assertTrue(previous > 0.5);
    }

    @Test public void insufficientStaleOrLinearDataHasNoEstimate() {
        assertEquals(WAITING, predict(readings(), LOSS, 60, 7).status);
        assertEquals(WAITING, predict(readings(61, 62, 64, 62, 63), GAIN, 65, 7).status);
        assertEquals(NO_VARIATION, predict(readings(61, 62, 63, 64, 65, 66), GAIN, 70, 7).status);
        List<Journal.Weight> old = new ArrayList<>();
        for (int day = 8; day < 14; day++) old.add(new Journal.Weight(TODAY.minusDays(day), 70, true));
        assertEquals(NEEDS_UPDATE, predict(old, LOSS, 60, 7).status);
    }

    @Test public void deadlinesRespectSampleSpanAndWindow() {
        for (int span : new int[]{5, 6, 7, 13, 14, 29, 30}) {
            List<Journal.Weight> weights = readings(60, 60.1, 61, 61.2, 62);
            weights.add(new Journal.Weight(TODAY.minusDays(span), 59, true));
            Journal.Forecast forecast = predict(weights, GAIN, 65, 56);
            if (span == 30) {
                assertEquals(WAITING, forecast.status);
                assertEquals(5, forecast.records);
            } else {
                int limit = span >= 14 ? 56 : span >= 7 ? 14 : 7;
                assertEquals(ESTIMATED, forecast.status);
                assertEquals(limit, forecast.maxDays);
                assertEquals(TODAY.plusDays(limit), forecast.deadline);
            }
        }
        assertThrows(IllegalArgumentException.class, () -> predict(readings(), LOSS, 70, -1));
        assertThrows(IllegalArgumentException.class, () -> predict(readings(), LOSS, 70, 57));
    }
}
