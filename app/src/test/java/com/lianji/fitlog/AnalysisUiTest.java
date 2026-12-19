package com.lianji.fitlog;

import android.app.AlertDialog;
import android.view.View;
import java.time.LocalDate;
import java.util.Collections;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlertDialog;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {26, 35})
public class AnalysisUiTest {
    @Test public void forecastsAndMovementsUseRealStorage() throws Exception {
        LocalDate today = LocalDate.now();
        try (Store store = new Store(RuntimeEnvironment.getApplication())) {
            for (int i = 0; i < 100; i++) store.saveWeight(today.minusDays(i), 70 + i % 4 * 0.2, true);
            store.saveGoal(new Journal.Goal(69, Journal.Direction.LOSS));
            Journal.Plan plan = new Journal.Plan(781, "力量", 127, 20,
                    Collections.singletonList(new Journal.Exercise("深蹲", 1)));
            store.checkIn(new Journal.Session(today.minusDays(16), plan, true, 20L,
                    Collections.singletonList(new Journal.SetLog(0, 10, 15.0))), 20L);
        }
        try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity activity = controller.get();
            AsyncUiTest.awaitText(activity, "称重达标记录预测");
            AsyncUiTest.awaitText(activity, "56 天内");
            AsyncUiTest.awaitText(activity, "了解估算方法").performClick();
            AlertDialog details = ShadowAlertDialog.getLatestAlertDialog();
            assertTrue(details.isShowing());
            details.dismiss();
            ((View) AsyncUiTest.find(activity, "复盘").getParent()).performClick();
            AsyncUiTest.awaitText(activity, "近 28 天训练分析");
            AsyncUiTest.awaitText(activity, "150.0 kg");
            AsyncUiTest.awaitText(activity, "按动作比较（1）").performClick();
            AlertDialog moves = ShadowAlertDialog.getLatestAlertDialog();
            assertTrue(moves.isShowing());
            assertNotSame(details, moves);
            moves.dismiss();
        }
    }
}
