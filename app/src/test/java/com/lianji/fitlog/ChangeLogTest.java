package com.lianji.fitlog;

import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.widget.TextView;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlertDialog;

import java.util.Arrays;
import java.util.ArrayList;
import java.util.Map;
import java.util.TreeMap;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {26, 35})
public class ChangeLogTest {
    @Test public void everyUpgradePath() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        PackageInfo installed = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
        ChangeLog.Entry[] entries = ChangeLog.HISTORY;
        assertEquals(installed.versionName, entries[0].version);
        assertEquals(installed.versionCode, entries[0].code);
        for (int from = 0; from < entries.length; from++) {
            if (from > 0) {
                assertTrue(entries[from - 1].code > entries[from].code);
                assertTrue(Updates.compareVersions(entries[from - 1].version, entries[from].version) > 0);
            }
            String notes = ChangeLog.between(entries[from].code, installed.versionCode);
            int offset = -1;
            for (int i = 0; i < entries.length; i++) {
                String part = "v" + entries[i].version + "\n" + entries[i].text;
                int index = notes.indexOf(part);
                if (i >= from) assertEquals(-1, index);
                else {
                    assertTrue(index > offset);
                    assertEquals(index, notes.lastIndexOf(part));
                    offset = index;
                }
            }
        }
        assertTrue(ChangeLog.between(19, 18).isEmpty());
        assertTrue(ChangeLog.between(10, 13).startsWith("v1.5.0\n"));
        assertFalse(ChangeLog.between(10, 13).contains("v1.5.1"));
    }

    @Test public void upgradeDialogOnlyOnce() {
        Context context = RuntimeEnvironment.getApplication();
        SharedPreferences prefs = context.getSharedPreferences("app_updates", 0);
        prefs.edit().putLong("last_opened_version", 15).commit();
        try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup()) {
            AlertDialog alert = ShadowAlertDialog.getLatestAlertDialog();
            TextView message = alert.findViewById(android.R.id.message);
            assertEquals(ChangeLog.between(15, ChangeLog.HISTORY[0].code), message.getText().toString());
            alert.dismiss();
            controller.pause().resume();
            assertSame(alert, ShadowAlertDialog.getLatestAlertDialog());
            assertFalse(alert.isShowing());
        }
    }

    @Test public void previewUsesStableSemanticVersions() throws Exception {
        JSONArray list = new JSONArray();
        for (String tag : new String[]{"v1.9.0","v1.10.0","v1.9.0","v2.0.0","v1.8.0","invalid","v1.7.0"}) {
            list.put(new JSONObject().put("tag_name",tag).put("body", "说明"));
        }
        list.put(new JSONObject().put("tag_name","v1.9.1").put("draft",true));
        list.put(new JSONObject().put("tag_name","v1.9.2").put("prerelease",true));
        Map<String,String> history = new TreeMap<>((a,b) -> Updates.compareVersions(b,a));
        assertTrue(Updates.collect(history,list,"1.8.0","1.10.0"));
        assertEquals(Arrays.asList("1.10.0","1.9.0"), new ArrayList<>(history.keySet()));
    }
}
