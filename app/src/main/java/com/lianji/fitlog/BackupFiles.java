package com.lianji.fitlog;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** Storage Access Framework UI. All file I/O and database copies run off the UI thread. */
final class BackupFiles {
    private static final int EXPORT = 47;
    private static final int RESTORE = 48;

    private final MainActivity activity;
    private final Context context;
    private AlertDialog progress;
    private AlertDialog confirmation;
    private JournalBackup preview;

    BackupFiles(MainActivity activity) {
        this.activity = activity;
        context = activity.getApplicationContext();
    }

    void export() {
        new AlertDialog.Builder(activity).setTitle("导出完整备份")
                .setMessage("备份包含体重、腰围、目标、每周计划、独立卡片及历史版本、训练打卡、逐组记录、草稿和临时训练名称。\n\n"
                        + "文件含个人数据，未加密。请保存在可信位置，换机或卸载前请另存到设备外。")
                .setNegativeButton("取消", null)
                .setPositiveButton("选择保存位置", (dialog, which) -> {
                    String stamp = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.ROOT).format(LocalDateTime.now());
                    pick(new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/octet-stream")
                            .putExtra(Intent.EXTRA_TITLE, "练有数-" + stamp + ".lysb"), EXPORT);
                }).show();
    }

    void restore() {
        pick(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*"), RESTORE);
    }

    private void pick(Intent intent, int request) {
        if (progress != null || confirmation != null) return;
        try {
            activity.startActivityForResult(intent.addCategory(Intent.CATEGORY_OPENABLE), request);
        } catch (ActivityNotFoundException unavailable) {
            show("无法打开系统文件选择器。");
        }
    }

    void onActivityResult(int request, int result, Intent data) {
        if ((request != EXPORT && request != RESTORE) || result != Activity.RESULT_OK || data == null) return;
        Uri uri = data.getData();
        if (uri == null || !"content".equals(uri.getScheme())) {
            show("无法打开所选文件。");
            return;
        }
        boolean exporting = request == EXPORT;
        run(exporting ? "正在生成并校验备份…" : "正在校验备份…",
                () -> prepare(uri, exporting),
                exporting ? "完整备份已导出。" : null,
                exporting ? "导出失败，请检查可用空间和保存位置。"
                        : "无法读取或校验备份，请选择完整的 .lysb 文件并检查可用空间。原数据未更改。");
    }

    private JournalBackup prepare(Uri uri, boolean exporting) throws IOException {
        File file = File.createTempFile("journal-", ".lysb", context.getCacheDir());
        try {
            if (exporting) {
                try (Store store = new Store(context); OutputStream out = new FileOutputStream(file)) {
                    JournalBackup.write(store, out);
                }
                // Make sure the new file is readable before reporting a successful export.
                try (JournalBackup checked = JournalBackup.read(context, file);
                     InputStream in = new FileInputStream(file);
                     OutputStream out = context.getContentResolver().openOutputStream(uri, "wt")) {
                    JournalBackup.copy(in, out);
                }
                return null;
            }
            try (InputStream in = context.getContentResolver().openInputStream(uri);
                 OutputStream out = new FileOutputStream(file)) {
                JournalBackup.copy(in, out);
            }
            return JournalBackup.read(context, file);
        } finally {
            file.delete();
        }
    }

    private void confirm(JournalBackup backup, String summary) {
        preview = backup;
        confirmation = new AlertDialog.Builder(activity).setTitle("确认覆盖本机记录？")
                .setMessage(summary + "\n\n恢复将替换本机所有记录、目标、每周计划、独立卡片和草稿，不会合并。"
                        + "建议先另存当前备份。请只恢复自己可信的文件。")
                .setNegativeButton("取消", null)
                .setPositiveButton("覆盖并恢复", (dialog, which) -> {
                    preview = null;
                    run("正在恢复记录…", () -> {
                        try (JournalBackup selected = backup; Store store = new Store(context)) {
                            selected.restore(store);
                        }
                        return null;
                    }, "已恢复完整备份。", "恢复失败，原数据已保留。请检查可用空间。");
                }).setOnDismissListener(dialog -> {
                    confirmation = null;
                    if (preview != null) preview.close();
                    preview = null;
                }).show();
    }

    private static String summary(JournalBackup backup) {
        String date = DateTimeFormatter.ofPattern("yyyy年M月d日 HH:mm", Locale.SIMPLIFIED_CHINESE)
                .format(Instant.ofEpochMilli(backup.createdAt).atZone(ZoneId.systemDefault()));
        return "备份时间  " + date
                + "\n体重 " + backup.count("weights") + " 条，腰围 " + backup.count("waist") + " 条"
                + "\n每周计划 " + (backup.count("plans") - backup.independentCards()) + " 个，独立卡片 "
                + backup.independentCards() + " 个，历史版本 " + backup.count("plan_versions") + " 个"
                + "\n训练打卡 " + backup.count("check_ins") + " 次，草稿 " + backup.count("workout_drafts") + " 份"
                + "\n目标体重" + (backup.count("goal") == 0 ? "未设置" : "已设置")
                + "，临时训练名称 " + backup.count("temporary_names") + " 个";
    }

    private interface Operation {
        JournalBackup run() throws IOException;
    }

    private void run(String status, Operation operation, String success, String failure) {
        progress = new AlertDialog.Builder(activity).setMessage(status).setCancelable(false).show();
        new Thread(() -> {
            JournalBackup result = null;
            String message = success;
            String details = null;
            try {
                result = operation.run();
                if (result != null) details = summary(result);
            } catch (JournalBackup.UnsupportedVersion unsupported) {
                message = "此备份格式暂不支持，请检查应用版本。原数据未更改。";
            } catch (IOException | RuntimeException error) {
                if (result != null) result.close();
                result = null;
                message = failure;
            }
            JournalBackup checked = result;
            String outcome = message;
            String counts = details;
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) {
                    if (checked != null) checked.close();
                    return;
                }
                progress.dismiss();
                progress = null;
                if (checked != null) {
                    confirm(checked, counts);
                } else {
                    activity.refresh();
                    show(outcome);
                }
            });
        }, "journal-backup").start();
    }

    private void show(String message) {
        Toast.makeText(activity, message, Toast.LENGTH_LONG).show();
    }

    void close() {
        if (progress != null) progress.dismiss();
        if (confirmation != null) confirmation.dismiss();
    }
}
