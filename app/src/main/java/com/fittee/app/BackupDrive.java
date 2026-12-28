package com.fittee.app;

import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;

import java.io.File;
import java.io.IOException;
import java.time.LocalDate;
import java.util.UUID;

enum BackupDrive {
    GOOGLE("Google Drive", "com.google.android.apps.docs", 45),
    ONEDRIVE("OneDrive", "com.microsoft.skydrive", 46);

    final String label;
    final String packageName;
    final int request;

    BackupDrive(String label, String packageName, int request) {
        this.label = label;
        this.packageName = packageName;
        this.request = request;
    }

    Intent launchIntent(Context context) {
        return context.getPackageManager().getLaunchIntentForPackage(packageName);
    }

    boolean owns(Context context, Uri uri) {
        if (!"content".equals(uri.getScheme()) || uri.getAuthority() == null) return false;
        var provider = context.getPackageManager().resolveContentProvider(uri.getAuthority(), 0);
        return provider != null && packageName.equals(provider.packageName);
    }

    File stage(Context context, Backup.Data data) throws Exception {
        String name = "Fittee-" + LocalDate.now() + "-" + UUID.randomUUID() + ".json";
        File file = AppFiles.file(context, AppFiles.BACKUP, name);
        File dir = file.getParentFile();
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("无法准备备份文件");
        long expiry = System.currentTimeMillis() - 86_400_000L;
        File[] expired = dir.listFiles(entry -> entry.lastModified() < expiry);
        if (expired != null) for (File entry : expired) entry.delete();
        LocalStore.write(file, LocalStore.encode(data));
        return file;
    }

    Intent share(Context context, File file) {
        Uri uri = AppFiles.uri(context, AppFiles.BACKUP, file.getName());
        Intent intent = new Intent(Intent.ACTION_SEND).setPackage(packageName).setType("application/json")
                .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        intent.setClipData(ClipData.newRawUri(file.getName(), uri));
        return intent;
    }

    static BackupDrive fromRequest(int result) {
        for (BackupDrive drive : values()) if (drive.request == result) return drive;
        return null;
    }
}
