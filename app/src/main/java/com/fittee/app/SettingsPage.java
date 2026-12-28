package com.fittee.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.io.IOException;
import java.time.LocalDate;
import java.util.Locale;

final class SettingsPage {
    private static final int EXPORT = 42;
    private static final int IMPORT = 43;
    private static final int INSTALL_PERMISSION = 44;
    private final MainActivity app;
    private final Ui ui;
    private final Updates updates;
    private final String installedVersion;
    private Updates.Release available;
    private Updates.Manifest downloaded;
    private boolean loadingCache;
    private boolean checking;
    private boolean updateBusy;
    private TextView progressLabel;
    private String updateStatus = "尚未检查";

    SettingsPage(MainActivity app, Ui ui) throws Exception {
        this.app = app;
        this.ui = ui;
        updates = new Updates(app);
        installedVersion = updates.installed().version();
    }

    boolean hasUpdate() {
        return available != null || downloaded != null;
    }

    void show() {
        app.screen("settings", "设置", null, null, body -> {
            ui.heading(body, "数据");
            action(body, "备份与恢复", "导出到文件、恢复备份和本机快照", false, this::backup);
            ui.gap(body, 6);
            ui.heading(body, "偏好");
            action(body, "每周起始日", app.store.data().mondayFirst() ? "星期一" : "星期日", false, this::weekStart);
            action(body, "视觉服务", "配置拍照识别的服务、密钥和模型", false, this::visionSettings);
            ui.gap(body, 6);
            ui.heading(body, "应用");
            action(body, "应用版本", hasUpdate() ? "当前 v" + installedVersion + " · 有新版" : "v" + installedVersion,
                    hasUpdate(), this::version);
        });
    }

    private void action(LinearLayout parent, String label, String detail, boolean dot, Runnable run) {
        LinearLayout card = ui.card();
        LinearLayout cap = ui.row();
        cap.addView(ui.text(label, 16, Ui.INK, true));
        if (dot) {
            ui.gap(cap, 6);
            View badge = new View(app);
            badge.setBackground(ui.shape(Ui.RUST, 6, 0));
            cap.addView(badge, new LinearLayout.LayoutParams(ui.dp(8), ui.dp(8)));
        }
        LinearLayout labels = ui.column();
        labels.addView(cap);
        ui.note(labels, detail);
        LinearLayout row = ui.row();
        row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(new Ui.Glyph(app, "chevron", Ui.MUTED), new LinearLayout.LayoutParams(ui.dp(19), ui.dp(19)));
        card.addView(row);
        card.setContentDescription(label + "，" + detail);
        ui.click(card, Ui.SURFACE, 16, Ui.LINE, run);
        ui.addCard(parent, card);
    }

    private void weekStart() {
        int index = app.store.data().mondayFirst() ? 0 : 1;
        new AlertDialog.Builder(app).setTitle("每周起始日")
                .setSingleChoiceItems(new String[]{"星期一", "星期日"}, index, (dialog, choice) -> {
                    Backup.Data current = app.store.data();
                    if (app.save(new Backup.Data(current.days(), current.sessions(), choice == 0))) {
                        dialog.dismiss();
                        show();
                    }
                }).setNegativeButton("取消", null).show();
    }

    void visionSettings() {
        Vision.Config existing = null;
        try {
            existing = app.food.vault.load();
        } catch (Exception ignored) {
            // Re-entering all fields can replace an unreadable configuration.
        }
        Vision.Config old = existing;
        app.screen("vision", "视觉服务", null, this::show, body -> {
            LinearLayout card = ui.card();
            int plain = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS;
            EditText address = ui.field("例如 https://api.example.com/v1", old == null ? "" : old.address(),
                    plain | InputType.TYPE_TEXT_VARIATION_URI, 512);
            EditText key = ui.field(old == null ? "输入 API 密钥" : "留空保留已保存密钥", "",
                    InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD, 2048);
            EditText model = ui.field("输入服务提供的视觉模型 ID", old == null ? "" : old.model(), plain, 150);
            key.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
            key.setSaveEnabled(false);
            field(card, "HTTPS 服务地址", address);
            field(card, "API 密钥", key);
            field(card, "视觉模型", model);
            ui.note(card, "使用 OpenAI 兼容的 Chat Completions 图片输入接口。每次发送照片前都会预览并询问。" );
            ui.addCard(body, card);
            body.addView(ui.button("保存配置", true, () -> {
                String secret = key.getText().toString().strip();
                if (secret.isEmpty() && old != null) secret = old.key();
                Vision.Config config = new Vision.Config(address.getText().toString().strip(), secret,
                        model.getText().toString().strip());
                try {
                    Vision.validate(config);
                } catch (IllegalArgumentException invalid) {
                    app.alert("请检查配置", "请填写有效的 HTTPS 地址、API 密钥和视觉模型 ID。地址无需查询参数。");
                    return;
                }
                try {
                    app.food.vault.save(config);
                    key.setText("");
                    app.hideKeyboard();
                    app.toast("视觉服务配置已保存");
                    visionSettings();
                } catch (Exception failure) {
                    app.alert("保存失败", "设备安全存储不可用。");
                }
            }));
            ui.gap(body, 7);
            body.addView(ui.button("清除凭据", Ui.PAPER, Ui.RUST, () -> new AlertDialog.Builder(app)
                    .setTitle("清除本机视觉服务配置？").setNegativeButton("取消", null)
                    .setPositiveButton("清除", (dialog, which) -> {
                        try {
                            app.food.vault.clear();
                            app.hideKeyboard();
                            visionSettings();
                        } catch (Exception failure) {
                            app.alert("清除失败", "设备安全存储不可用。");
                        }
                    }).show()));
        });
    }

    private void field(LinearLayout card, String label, EditText entry) {
        card.addView(ui.text(label, 15, Ui.INK, true));
        card.addView(entry);
        ui.gap(card, 10);
    }

    private void backup() {
        app.screen("backup", "备份与恢复", null, this::show, body -> {
            action(body, "导出备份", "使用系统文件界面保存至设备或云盘", false, this::exportFile);
            action(body, "从文件恢复", "选择备份文件，预览后确认恢复", false, this::importFile);
            action(body, "本机快照", "找回恢复操作之前的数据", false, this::snapshots);
            ui.heading(body, "云盘");
            for (BackupDrive drive : BackupDrive.values()) {
                action(body, drive.label, drive.launchIntent(app) == null ? "需安装云盘应用" : "上传新备份或从云盘恢复",
                        false, () -> drive(drive));
            }
            ui.note(body, "备份包含体重、手选部位、训练与正式组、每周起始日。视觉服务配置保存在此设备的安全存储中。");
        });
    }

    private void drive(BackupDrive drive) {
        app.screen("drive/" + drive.name(), drive.label, null, this::backup, body -> {
            if (drive.launchIntent(app) == null) {
                ui.note(body, "请先安装并登录 " + drive.label + "，然后返回。也可从系统文件导入已下载的备份。");
                return;
            }
            action(body, "上传新备份", "在云盘中选择账号和上传位置", false, () -> shareBackup(drive));
            action(body, "恢复备份", "在系统文件选择器中选择此云盘", false, () -> {
                new AlertDialog.Builder(app).setTitle("从 " + drive.label + " 选择备份")
                        .setMessage("在文件选择器的侧栏打开 " + drive.label + "。读取并校验后会显示恢复预览。")
                        .setNegativeButton("取消", null)
                        .setPositiveButton("选择文件", (dialog, which) -> openPicker(backupPicker(), drive.request)).show();
            });
            action(body, "打开云盘", "查看上传结果或管理已有备份", false, () -> {
                try {
                    app.startActivity(drive.launchIntent(app));
                } catch (RuntimeException error) {
                    app.alert("无法打开云盘", "请检查云盘应用是否已安装。");
                }
            });
        });
    }

    private void shareBackup(BackupDrive drive) {
        new AlertDialog.Builder(app).setTitle("将备份交给 " + drive.label + "？")
                .setMessage("备份含有体重和训练记录。请在云盘中确认账号、位置和上传结果。已有文件由云盘管理。")
                .setNegativeButton("取消", null).setPositiveButton("转交云盘", (dialog, which) -> {
                    Backup.Data data = app.store.data();
                    AlertDialog wait = busy("正在准备备份…");
                    app.async(() -> drive.stage(app, data), file -> {
                        wait.dismiss();
                        try {
                            app.startActivity(drive.share(app, file));
                            app.toast("已转交，请在云盘确认上传");
                        } catch (RuntimeException error) {
                            file.delete();
                            app.alert("云盘未接收备份", "可通过「导出备份」使用系统文件选择器保存。");
                        }
                    }, error -> {
                        wait.dismiss();
                        app.alert("无法准备备份", "请检查设备可用空间后重试。");
                    });
                }).show();
    }

    void resume(String page) {
        if (page == null) return;
        if (page.equals("version")) version();
        if (page.equals("backup")) backup();
        if (page.equals("snapshots")) snapshots();
        if (page.startsWith("drive/")) drive(BackupDrive.valueOf(page.substring(6)));
    }

    private void exportFile() {
        Intent export = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/json").putExtra(Intent.EXTRA_TITLE, "Fittee-" + LocalDate.now() + ".json");
        openPicker(export, EXPORT);
    }

    private void importFile() {
        openPicker(backupPicker(), IMPORT);
    }

    private Intent backupPicker() {
        return new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
    }

    private void openPicker(Intent intent, int request) {
        try {
            app.startActivityForResult(intent, request);
        } catch (RuntimeException error) {
            app.alert("无法打开系统文件界面", "此设备没有可用的文件选择器。");
        }
    }

    void activityResult(int code, int result, Intent data) {
        if (code == INSTALL_PERMISSION) {
            if ("version".equals(app.page)) version();
            return;
        }
        BackupDrive drive = BackupDrive.fromRequest(code);
        if ((code != EXPORT && code != IMPORT && drive == null) || result != Activity.RESULT_OK
                || data == null || data.getData() == null) return;
        Uri file = data.getData();
        if (drive != null && !drive.owns(app, file)) {
            app.alert("所选文件不在 " + drive.label, "请在系统文件选择器的侧栏打开所选云盘。已下载到本机的文件可用「从文件恢复」。");
            return;
        }
        if (code == EXPORT) {
            Backup.Data snapshot = app.store.data();
            AlertDialog wait = busy("正在写入备份文件…");
            app.async(() -> {
                byte[] bytes = LocalStore.encode(snapshot);
                try (var output = app.getContentResolver().openOutputStream(file, "wt")) {
                    if (output == null) throw new IOException("无法打开导出文件");
                    output.write(bytes);
                    output.flush();
                }
                return null;
            }, value -> {
                wait.dismiss();
                app.toast("已导出备份");
            }, error -> {
                wait.dismiss();
                app.alert("导出失败", "无法完成写入。请检查所选位置的权限及可用空间。");
            });
        } else {
            readBackup(drive == null ? "系统文件" : drive.label, () -> {
                try (var input = app.getContentResolver().openInputStream(file)) {
                    return Backup.decode(Backup.read(input, Backup.MAX_BYTES));
                }
            });
        }
    }

    private void snapshots() {
        app.screen("snapshots", "本机快照", null, this::backup, body -> {
            var files = app.store.snapshots();
            if (files.isEmpty()) ui.note(body, "确认一次恢复后，恢复前的数据会出现在这里。");
            for (File file : files) {
                String name = file.getName();
                String stamp = name.length() > 23 ? name.substring(0, 23) : name;
                String label = stamp.length() == 23 ? stamp.substring(0, 10) + " "
                        + stamp.substring(11, 19).replace('-', ':') : stamp;
                action(body, label, "预览并恢复快照", false, () -> readBackup("本机快照", () -> LocalStore.readSnapshot(file)));
            }
        });
    }

    private void readBackup(String source, java.util.concurrent.Callable<Backup.Data> read) {
        AlertDialog wait = busy("正在校验备份…");
        app.async(read, data -> {
            wait.dismiss();
            preview(source, data);
        }, error -> {
            wait.dismiss();
            app.alert("无法读取备份", "文件无效、无法读取或版本不受支持。现有记录已保留。");
        });
    }

    private void preview(String source, Backup.Data incoming) {
        long weights = incoming.days().values().stream().filter(day -> day.weight() != null).count();
        long parts = incoming.days().values().stream().filter(day -> !day.parts().isEmpty()).count();
        long sets = incoming.sessions().stream().mapToLong(Training.Session::setCount).sum();
        int training = incoming.sessions().size();
        String message = String.format(Locale.ROOT, "体重 %d 天\n手选部位 %d 天\n训练 %d 次，共 %d 组\n每周起始日 · 星期%s",
                weights, parts, training, sets, incoming.mondayFirst() ? "一" : "日");
        new AlertDialog.Builder(app).setTitle("恢复预览")
                .setMessage("来源 · " + source + "\n\n" + message
                        + "\n\n确认后会先保存本机快照，再用备份替换本机记录和每周起始日。")
                .setNegativeButton("取消", null).setPositiveButton("确认恢复", (dialog, which) -> restore(incoming)).show();
    }

    private void restore(Backup.Data incoming) {
        AlertDialog wait = busy("正在保存快照并恢复…");
        app.async(() -> {
            app.store.restore(incoming);
            return null;
        }, value -> {
            wait.dismiss();
            app.toast("恢复完成");
            backup();
        }, error -> {
            wait.dismiss();
            app.alert("恢复失败", "无法安全完成替换。现有记录已保留，可在本机快照中查看已保存的快照。");
        });
    }

    void version() {
        app.screen("version", "应用版本", null, this::show, body -> {
            LinearLayout card = ui.card();
            card.addView(ui.text("v" + installedVersion, 23, Ui.INK, true));
            ui.note(card, updateStatus);
            ui.addCard(body, card);
            body.addView(ui.button(checking ? "正在检查…" : "检查更新", false, this::checkUpdates));
            ui.gap(body, 10);
            if (available != null && !available.manifest().equals(downloaded)) {
                Updates.Release release = available;
                LinearLayout update = ui.card();
                ui.heading(update, "v" + release.manifest().version() + " 可用");
                update.addView(ui.button("下载更新", true, () -> download(release)));
                ui.addCard(body, update);
            }
            if (downloaded != null) {
                LinearLayout cache = ui.card();
                ui.heading(cache, "已缓存 v" + downloaded.version());
                cache.addView(ui.button("安装已缓存版本", true, this::installCached));
                ui.gap(cache, 8);
                cache.addView(ui.button("清除更新缓存", false, this::clearUpdateCache));
                ui.addCard(body, cache);
            }
            progressLabel = ui.text(updateBusy ? "正在处理更新…" : "", 14, Ui.MUTED, false);
            body.addView(progressLabel);
        });
    }

    void startUpdates() {
        loadingCache = true;
        app.async(updates::readCache, manifest -> {
            downloaded = manifest;
            startOnlineCheck();
        }, error -> startOnlineCheck());
    }

    private void startOnlineCheck() {
        loadingCache = false;
        refreshUpdateViews();
        checkUpdates();
    }

    private void checkUpdates() {
        if (checking || loadingCache || updateBusy) return;
        checking = true;
        updateStatus = "正在检查更新…";
        if ("version".equals(app.page)) version();
        app.async(updates::check, result -> {
            checking = false;
            available = result;
            updateStatus = result == null ? "暂无更新" : "发现更新";
            refreshUpdateViews();
        }, error -> {
            checking = false;
            updateStatus = "检查更新失败，请检查网络或稍后重试";
            refreshUpdateViews();
        });
    }

    private void refreshUpdateViews() {
        app.refreshNav();
        if ("version".equals(app.page)) version();
        else if ("settings".equals(app.page)) show();
    }

    private void download(Updates.Release release) {
        if (updateBusy || checking || loadingCache) return;
        updateBusy = true;
        version();
        app.async(() -> {
            updates.download(release, percent -> app.runOnUiThread(() -> {
                if (!app.isDestroyed() && "version".equals(app.page)) {
                    progressLabel.setText(percent < 100 ? app.getString(R.string.update_download_progress, percent) : "正在校验安装包…");
                }
            }));
            return release.manifest();
        }, manifest -> {
            updateBusy = false;
            downloaded = manifest;
            refreshUpdateViews();
            if (!"version".equals(app.page)) {
                app.toast("更新已缓存，可在应用版本中安装");
                return;
            }
            new AlertDialog.Builder(app).setTitle("v" + manifest.version() + " 已缓存")
                    .setMessage("安装包已通过校验，可以现在安装，也可以稍后继续。")
                    .setNegativeButton("稍后", null).setPositiveButton("继续安装", (dialog, which) -> installCached()).show();
        }, error -> {
            updateBusy = false;
            if ("version".equals(app.page)) version();
            String message = error instanceof IOException && error.getMessage() != null
                    && error.getMessage().matches("[\\p{IsHan} APKGitHub]+") ? error.getMessage()
                    : "无法下载或通过版本、应用标识、签名及文件完整性验证。";
            app.alert("更新失败", message);
        });
    }

    private void installCached() {
        if (updateBusy || loadingCache || downloaded == null) return;
        updateBusy = true;
        version();
        app.async(updates::readCache, manifest -> {
            downloaded = manifest;
            updateBusy = false;
            refreshUpdateViews();
            if (manifest == null) app.alert("无法安装缓存版本", "缓存已丢失或校验失败，请重新下载。");
            else if ("version".equals(app.page)) requestInstall(updates.cached(manifest));
        }, error -> {
            updateBusy = false;
            refreshUpdateViews();
            app.alert("无法读取更新缓存", "请检查设备存储后重试。");
        });
    }

    private void clearUpdateCache() {
        if (updateBusy || loadingCache) return;
        updateBusy = true;
        version();
        app.async(() -> {
            updates.clearCache();
            return null;
        }, value -> {
            downloaded = null;
            updateBusy = false;
            refreshUpdateViews();
        }, error -> {
            updateBusy = false;
            refreshUpdateViews();
            app.alert("无法清除更新缓存", "请检查设备存储后重试。");
        });
    }

    private void requestInstall(File file) {
        if (!app.getPackageManager().canRequestPackageInstalls()) {
            new AlertDialog.Builder(app).setTitle("允许 Fittee 安装更新")
                    .setMessage("请在系统设置允许来自 Fittee 的安装，返回后点击「安装已缓存版本」。")
                    .setNegativeButton("稍后", null).setPositiveButton("打开系统设置", (dialog, which) -> {
                        Intent permission = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.parse("package:" + app.getPackageName()));
                        openPicker(permission, INSTALL_PERMISSION);
                    }).show();
            return;
        }
        try {
            app.startActivity(installIntent(app, file));
        } catch (RuntimeException error) {
            app.alert("无法打开系统安装器", "更新文件已校验。请检查此设备的应用安装权限。");
        }
    }

    static Intent installIntent(android.content.Context app, File file) {
        var apk = AppFiles.uri(app, AppFiles.UPDATE, file.getName());
        Intent install = new Intent(Intent.ACTION_VIEW).setDataAndType(apk, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        install.setClipData(ClipData.newRawUri("Fittee 更新", apk));
        return install;
    }

    private AlertDialog busy(String label) {
        LinearLayout layout = ui.row();
        layout.setGravity(Gravity.CENTER_VERTICAL);
        ui.pad(layout, 21, 19);
        android.widget.ProgressBar spinner = new android.widget.ProgressBar(app);
        layout.addView(spinner, new LinearLayout.LayoutParams(ui.dp(32), ui.dp(32)));
        ui.gap(layout, 12);
        layout.addView(ui.text(label, 16, Ui.INK, false));
        return new AlertDialog.Builder(app).setView(layout).setCancelable(false).show();
    }
}
