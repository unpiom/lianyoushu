package com.lianji.fitlog;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Looper;
import android.view.View;
import android.widget.TextView;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowActivity;
import org.robolectric.shadows.ShadowAlertDialog;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.time.LocalDate;
import java.util.ArrayList;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {28, 35})
public class BackupUiTest {
    private static final Uri DOCUMENT = Uri.parse("content://test/backup.lysb");

    @Test public void exportPreviewCancelAndConfirm() throws Exception {
        try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
             Store store = new Store(controller.get())) {
            MainActivity activity = controller.get();
            LocalDate day = LocalDate.now();
            store.saveWeight(day, 65.5, true);
            ByteArrayOutputStream file = new ByteArrayOutputStream();
            shadowOf(activity.getContentResolver()).registerOutputStream(DOCUMENT, file);
            click(activity, "导出完整备份");
            AlertDialog warning = ShadowAlertDialog.getLatestAlertDialog();
            assertTrue(message(warning).contains("未加密"));
            warning.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            shadowOf(Looper.getMainLooper()).idle();
            pick(activity, Intent.ACTION_CREATE_DOCUMENT);
            assertTrue(file.size() > 32);
            store.updateWeight(day, 77.5);

            for (int button : new int[]{AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_POSITIVE}) {
                shadowOf(activity.getContentResolver()).registerInputStream(DOCUMENT, new ByteArrayInputStream(file.toByteArray()));
                click(activity, "恢复备份");
                pick(activity, Intent.ACTION_OPEN_DOCUMENT);
                AlertDialog preview = ShadowAlertDialog.getLatestAlertDialog();
                assertTrue(message(preview).contains("体重 1 条"));
                assertEquals(77.5, store.weight(day).value, 0);
                preview.getButton(button).performClick();
                shadowOf(Looper.getMainLooper()).idle();
                if (button == AlertDialog.BUTTON_POSITIVE) {
                    waitForDismissal(ShadowAlertDialog.getLatestAlertDialog());
                    assertEquals(65.5, store.weight(day).value, 0);
                } else {
                    assertEquals(77.5, store.weight(day).value, 0);
                }
            }
        }
    }

    private static String message(AlertDialog dialog) {
        return ((TextView) dialog.findViewById(android.R.id.message)).getText().toString();
    }

    private static void click(MainActivity activity, String label) throws InterruptedException {
        AsyncUiTest.awaitText(activity, label);
        ArrayList<View> matches = new ArrayList<>();
        activity.getWindow().getDecorView().findViewsWithText(matches, label, View.FIND_VIEWS_WITH_TEXT);
        for (View view : matches) {
            if (view instanceof TextView && label.contentEquals(((TextView) view).getText())) {
                assertTrue(view.performClick());
                return;
            }
        }
        fail("Missing button " + label);
    }

    private static void pick(MainActivity activity, String action) throws InterruptedException {
        ShadowActivity.IntentForResult request = shadowOf(activity).getNextStartedActivityForResult();
        assertEquals(action, request.intent.getAction());
        activity.onActivityResult(request.requestCode, Activity.RESULT_OK, new Intent().setData(DOCUMENT));
        waitForDismissal(ShadowAlertDialog.getLatestAlertDialog());
    }

    private static void waitForDismissal(AlertDialog dialog) throws InterruptedException {
        long end = System.nanoTime() + 10_000_000_000L;
        while (dialog.isShowing() && System.nanoTime() < end) {
            shadowOf(Looper.getMainLooper()).idle();
            Thread.sleep(10);
        }
        assertFalse("File operation did not finish", dialog.isShowing());
    }
}
