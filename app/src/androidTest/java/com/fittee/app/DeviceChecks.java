package com.fittee.app;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import java.time.LocalDate;
import java.util.Set;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;

public final class DeviceChecks extends Instrumentation {
    private Bundle options;

    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        options = arguments == null ? new Bundle() : arguments;
        start();
    }

    @Override public void onStart() {
        Bundle report = new Bundle();
        try {
            if (options.containsKey("feedback")) {
                FeedbackChecks.run(this);
                report.putString("stream", "\nFeedback editor, drafts, retries and duplicate protection passed.\n");
            } else if (options.containsKey("ux")) {
                testNavigationAndDraftMigration();
                report.putString("stream", "\nDrag tracking, snap/fling, cancel, bounds, nested gestures and legacy draft passed.\n");
            } else if (options.containsKey("weightLabels")) {
                testWeightLabels();
                report.putString("stream", "\nWeight chart labels passed for single, paired, distinct and tied points.\n");
            } else if (options.containsKey("updateFixture")) {
                openUpdateFixture();
                report.putString("stream", "\nClosed the verified update UI fixture.\n");
            } else if (options.containsKey("visionFixture")) {
                openVisionFixture();
                report.putString("stream", "\nClosed the HTTPS vision test fixture.\n");
            } else {
                testRestoreFailure();
                testApks();
                report.putString("stream", "\nFittee device checks passed.\n");
            }
            finish(Activity.RESULT_OK, report);
        } catch (Exception | AssertionError error) {
            report.putString("stream", "\nFittee device check failed: " + error + "\n");
            finish(Activity.RESULT_CANCELED, report);
        }
    }

    private void testWeightLabels() {
        var activity = (MainActivity) startActivitySync(new Intent(getTargetContext(), MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        try {
            runOnMainSync(() -> {
                Ui ui = new Ui(activity);
                var weight = new WeightAnalysis(activity, ui, ui.accent);
                assertWeightLabels(weight, ui, "最高 68.4，最低 68.4，最新 68.4", false, true, 68.4);
                assertWeightLabels(weight, ui, "最高 72.24，最低 66.5，最新 72.24", true, false, 66.5, 72.24);
                assertWeightLabels(weight, ui, "最高 72.24，最低 66.5，最新 69.1", true, true, 72.24, 66.5, 69.1);
                assertWeightLabels(weight, ui, "最高 72.24，最低 66.5，最新 66.5", true, false, 72.24, 66.5, 72.24, 66.5);
                assertWeightLabels(weight, ui, "最高 68.46，最低 68.43，最新 68.44", true, true,
                        68.45, 68.46, 68.43, 68.46, 68.44);
            });
        } finally {
            runOnMainSync(activity::finish);
        }
    }

    private void assertWeightLabels(WeightAnalysis weight, Ui ui, String summary,
                                    boolean extremes, boolean latest, double... values) {
        Backup.Data data = Backup.Data.empty();
        for (int i = 0; i < values.length; i++) {
            LocalDate date = LocalDate.of(2026, 1, 1).plusDays(i == 0 ? 0 : i + 30);
            data = data.withDay(date, new Backup.Day(values[i], Set.of()));
        }
        LinearLayout card = ui.card();
        weight.render(card, data);
        View chart = card.getChildAt(2);
        assertTrue(chart.getContentDescription().toString().endsWith(summary), "missing weight summary");
        int width = ui.dp(260);
        int height = ui.dp(164);
        chart.layout(0, 0, width, height);
        Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        try {
            chart.draw(new android.graphics.Canvas(bitmap));
            assertTrue(hasInk(bitmap, ui, 0, 24) == extremes, "unexpected highest label in upper row");
            assertTrue(hasInk(bitmap, ui, 115, 140) == extremes, "unexpected lowest label in lower row");
            assertTrue(hasInk(bitmap, ui, 29, 111) == latest, "unexpected latest label inside plot");
        } finally {
            bitmap.recycle();
        }
    }

    private boolean hasInk(Bitmap bitmap, Ui ui, int top, int bottom) {
        for (int y = ui.dp(top); y < ui.dp(bottom); y++) {
            for (int x = ui.dp(43); x < bitmap.getWidth(); x++) {
                int pixel = bitmap.getPixel(x, y);
                if ((pixel & 0xffffff) == (ui.ink & 0xffffff) && (pixel >>> 24) >= 128) return true;
            }
        }
        return false;
    }

    private void testNavigationAndDraftMigration() throws Exception {
        var activity = (MainActivity) startActivitySync(new Intent(getTargetContext(), MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        LinearLayout root = (LinearLayout) ((android.view.ViewGroup) activity.findViewById(android.R.id.content)).getChildAt(0);
        TabPager pages = (TabPager) root.getChildAt(0);
        LinearLayout tabs = (LinearLayout) root.getChildAt(1);
        int[] origin = new int[2];
        runOnMainSync(() -> pages.getLocationOnScreen(origin));
        float width = pages.getWidth();
        float y = origin[1] + new Ui(activity).dp(27);
        float middle = origin[0] + width * .64f;

        long down = pointer(0, MotionEvent.ACTION_DOWN, middle, y);
        pointer(down, MotionEvent.ACTION_MOVE, middle - width * .12f, y);
        runOnMainSync(() -> {
            assertTrue(pages.getChildCount() == 2, "adjacent page is missing during the drag");
            View current = pages.getChildAt(1);
            assertTrue(Math.abs(current.getTranslationX() + width * .12f) < 3, "active page did not follow the finger");
            assertTrue(activity.tab == MainActivity.Tab.CALENDAR && tabs.getChildAt(0).isSelected(),
                    "navigation changed before settling");
        });
        SystemClock.sleep(130);
        pointer(down, MotionEvent.ACTION_UP, middle - width * .12f, y);
        expectTab(activity, tabs, MainActivity.Tab.CALENDAR);

        down = pointer(0, MotionEvent.ACTION_DOWN, middle, y);
        pointer(down, MotionEvent.ACTION_MOVE, middle - width * .35f, y);
        pointer(down, MotionEvent.ACTION_CANCEL, middle - width * .35f, y);
        expectTab(activity, tabs, MainActivity.Tab.CALENDAR);
        slowSwipe(middle, middle - width * .37f, y);
        expectTab(activity, tabs, MainActivity.Tab.TRAINING);

        down = SystemClock.uptimeMillis() - 80;
        pointerAt(down, down, MotionEvent.ACTION_DOWN, middle, y);
        pointerAt(down, down + 14, MotionEvent.ACTION_MOVE, middle - width * .045f, y);
        pointerAt(down, down + 28, MotionEvent.ACTION_MOVE, middle - width * .09f, y);
        pointerAt(down, down + 42, MotionEvent.ACTION_MOVE, middle - width * .135f, y);
        pointerAt(down, down + 56, MotionEvent.ACTION_UP, middle - width * .18f, y);
        expectTab(activity, tabs, MainActivity.Tab.FOOD);
        slowSwipe(middle, middle - width * .37f, y);
        expectTab(activity, tabs, MainActivity.Tab.SETTINGS);
        slowSwipe(middle, middle - width * .37f, y);
        expectTab(activity, tabs, MainActivity.Tab.SETTINGS);
        slowSwipe(origin[0] + width * .33f, origin[0] + width * .74f, y);
        expectTab(activity, tabs, MainActivity.Tab.FOOD);

        runOnMainSync(() -> activity.switchTab(MainActivity.Tab.TRAINING));
        float lower = origin[1] + pages.getHeight() * .75f;
        down = pointer(0, MotionEvent.ACTION_DOWN, middle, lower);
        pointer(down, MotionEvent.ACTION_MOVE, middle - width * .04f, lower - 100);
        pointer(down, MotionEvent.ACTION_MOVE, middle - width * .04f, lower - 410);
        pointer(down, MotionEvent.ACTION_UP, middle - width * .04f, lower - 460);
        expectTab(activity, tabs, MainActivity.Tab.TRAINING);
        runOnMainSync(() -> assertTrue(((ScrollView) ((LinearLayout) pages.getChildAt(0)).getChildAt(1))
                .getScrollY() > 0, "training list did not scroll"));

        runOnMainSync(() -> activity.switchTab(MainActivity.Tab.CALENDAR));
        String monthBefore = activityState(activity).getString("month");
        slowSwipe(middle, middle - width * .37f, origin[1] + new Ui(activity).dp(170));
        expectTab(activity, tabs, MainActivity.Tab.CALENDAR);
        assertTrue(!monthBefore.equals(activityState(activity).getString("month")), "month swipe did not reach the calendar");

        Backup.Data original = activity.store.data();
        try {
            runOnMainSync(() -> {
                Bundle legacy = new Bundle();
                legacy.putString("draftDate", "2026-02-09");
                legacy.putStringArray("draftExercises", new String[]{"LAT_PULLDOWN", "PULLUP"});
                legacy.putDoubleArray("draftKg-LAT_PULLDOWN", new double[]{40, 50});
                legacy.putIntArray("draftReps-LAT_PULLDOWN", new int[]{10, 6});
                legacy.putDoubleArray("draftKg-PULLUP", new double[]{});
                legacy.putIntArray("draftReps-PULLUP", new int[]{});
                var ui = new Ui(activity);
                new TrainingPage(activity, ui, legacy).migrateOldState();
                new TrainingPage(activity, ui, legacy).migrateOldState();
            });
            var sessions = activity.store.data().sessions();
            assertTrue(sessions.size() == original.sessions().size() + 1, "legacy groups missing or duplicated");
            var migrated = sessions.get(sessions.size() - 1);
            assertTrue(migrated.setCount() == 2 && migrated.exercises().size() == 1
                    && migrated.exercises().get(0).exercise() == Training.Exercise.LAT_PULLDOWN
                    && migrated.start() == null, "legacy migration changed completed groups or invented data");
            testChartBelowViewport(activity);
        } finally {
            activity.store.save(original);
            runOnMainSync(activity::finish);
        }
    }

    private void testChartBelowViewport(MainActivity activity) {
        Ui ui = new Ui(activity);
        TrendView[] chart = new TrendView[1];
        runOnMainSync(() -> activity.screen("chart-test", "训练分析", null, null, body -> {
            ui.gap(body, 1600);
            var point = new TrendView.Point(0, 9.5);
            var line = new TrendView.Series("10% · 4.5 km/h", ui.accent, java.util.List.of(point));
            var model = new TrendView.Chart("爬坡时间（分钟）", java.util.List.of(LocalDate.of(2026, 2, 9)),
                    java.util.List.of(line));
            chart[0] = new TrendView(activity, ui, model);
            var window = new android.widget.HorizontalScrollView(activity);
            window.setFillViewport(true);
            window.addView(chart[0], new android.widget.HorizontalScrollView.LayoutParams(-1, ui.dp(125)));
            body.addView(window);
        }));
        waitForIdleSync();
        Rect visible = new Rect();
        runOnMainSync(() -> {
            var root = (LinearLayout) ((android.view.ViewGroup) activity.findViewById(android.R.id.content)).getChildAt(0);
            var pages = (TabPager) root.getChildAt(0);
            var screen = (LinearLayout) pages.getChildAt(0);
            var scroll = (ScrollView) screen.getChildAt(1);
            scroll.scrollTo(0, scroll.getChildAt(0).getHeight());
        });
        SystemClock.sleep(350);
        runOnMainSync(() -> chart[0].getGlobalVisibleRect(visible));
        assertTrue(!visible.isEmpty(), "chart did not enter the viewport");
        Bitmap screenshot = getUiAutomation().takeScreenshot();
        assertTrue(screenshot != null, "no screen capture");
        try {
            for (int y = visible.top; y < visible.bottom; y++) {
                for (int x = visible.left; x < visible.right; x++) {
                    if (screenshot.getPixel(x, y) == ui.accent) return;
                }
            }
        } finally {
            screenshot.recycle();
        }
        throw new AssertionError("the chart's data point did not draw after vertical scrolling");
    }

    private Bundle activityState(MainActivity activity) {
        Bundle bundle = new Bundle();
        runOnMainSync(() -> activity.calendar.saveState(bundle));
        return bundle;
    }

    private long pointer(long down, int action, float x, float y) {
        long time = SystemClock.uptimeMillis();
        if (down == 0) down = time;
        pointerAt(down, time, action, x, y);
        return down;
    }

    private void pointerAt(long down, long time, int action, float x, float y) {
        MotionEvent event = MotionEvent.obtain(down, time, action, x, y, 0);
        event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        try {
            sendPointerSync(event);
        } finally {
            event.recycle();
        }
    }

    private void slowSwipe(float from, float to, float y) {
        long down = pointer(0, MotionEvent.ACTION_DOWN, from, y);
        pointer(down, MotionEvent.ACTION_MOVE, (from + to) / 2, y);
        SystemClock.sleep(70);
        pointer(down, MotionEvent.ACTION_MOVE, to, y);
        SystemClock.sleep(100);
        pointer(down, MotionEvent.ACTION_UP, to, y);
    }

    private void expectTab(MainActivity activity, LinearLayout tabs, MainActivity.Tab expected) {
        SystemClock.sleep(250);
        runOnMainSync(() -> assertTrue(activity.tab == expected && tabs.getChildAt(expected.ordinal()).isSelected(),
                "expected tab " + expected + ", reached " + activity.tab));
    }

    private void openVisionFixture() throws Exception {
        var context = getTargetContext();
        File root = context.getCacheDir();
        KeyStore keys = KeyStore.getInstance(KeyStore.getDefaultType());
        keys.load(null);
        try (var input = new FileInputStream(new File(root, "vision-fixture.pem"))) {
            keys.setCertificateEntry("local-fixture", CertificateFactory.getInstance("X.509").generateCertificate(input));
        }
        TrustManagerFactory trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trust.init(keys);
        SSLContext ssl = SSLContext.getInstance("TLS");
        ssl.init(null, trust.getTrustManagers(), null);
        var defaults = HttpsURLConnection.getDefaultSSLSocketFactory();
        File done = new File(root, "vision-fixture.done");
        Files.deleteIfExists(done.toPath());
        try {
            HttpsURLConnection.setDefaultSSLSocketFactory(ssl.getSocketFactory());
            startActivitySync(new Intent(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            long deadline = android.os.SystemClock.uptimeMillis() + 300_000;
            while (!done.exists() && android.os.SystemClock.uptimeMillis() < deadline) Thread.sleep(250);
        } finally {
            HttpsURLConnection.setDefaultSSLSocketFactory(defaults);
            Files.deleteIfExists(done.toPath());
        }
    }

    private void testRestoreFailure() throws Exception {
        File directory = Files.createTempDirectory(getTargetContext().getCacheDir().toPath(), "rollback-test-").toFile();
        try {
            var store = new LocalStore(directory);
            var old = Backup.Data.empty().withDay(LocalDate.of(2026, 2, 11), new Backup.Day(71.25, Set.of(Training.Part.ARMS)));
            store.save(old);
            File tempPath = new File(directory, "fittee.json.pending");
            assertTrue(tempPath.mkdir(), "could not force atomic write failure");
            reject(() -> store.restore(Backup.Data.empty()), "pending");
            assertTrue(store.data().equals(old) && new LocalStore(directory).data().equals(old), "rollback changed data");
            assertTrue(store.snapshots().size() == 1 && LocalStore.readSnapshot(store.snapshots().get(0)).equals(old),
                    "restore failure lost snapshot");
            assertTrue(tempPath.delete(), "cannot unblock atomic writer");
            store.restore(Backup.Data.empty());
            store.restore(old);
            assertTrue(new LocalStore(directory).data().equals(old), "valid restore did not persist");
        } finally {
            try (var files = Files.walk(directory.toPath())) {
                for (var file : files.sorted(java.util.Comparator.reverseOrder()).toArray(java.nio.file.Path[]::new)) {
                    Files.delete(file);
                }
            }
        }
    }

    private void testApks() throws Exception {
        if (!options.containsKey("fixtures")) return;
        Updates updates = new Updates(getTargetContext());
        File fixture = new File(getTargetContext().getCacheDir(), "apk-fixtures");
        File matching = new File(fixture, "same.apk");
        Updates.Manifest manifest = manifest(matching);
        updates.validateApk(matching, manifest);
        reject(() -> updates.validateApk(new File(fixture, "tampered.apk"), manifest), "完整性");
        File foreign = new File(fixture, "foreign-id.apk");
        reject(() -> updates.validateApk(foreign, manifest(foreign)), "应用标识");
        File wrongSigner = new File(fixture, "foreign-key.apk");
        reject(() -> updates.validateApk(wrongSigner, manifest(wrongSigner)), "签名");
        File installed = new File(fixture, "same-version.apk");
        reject(() -> updates.validateApk(installed, manifest(installed)), "版本");
    }

    private void openUpdateFixture() throws Exception {
        var context = getTargetContext();
        Updates updates = new Updates(context);
        File staged = new File(new File(context.getCacheDir(), "apk-fixtures"), "same.apk");
        Updates.Manifest manifest = manifest(staged);
        updates.validateApk(staged, manifest);
        File cache = updates.cached(manifest);
        if (!cache.getParentFile().isDirectory() && !cache.getParentFile().mkdirs()) throw new IOException("cache directory");
        Files.copy(staged.toPath(), cache.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        var activity = (MainActivity) startActivitySync(new Intent(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        var checking = SettingsPage.class.getDeclaredField("checking");
        checking.setAccessible(true);
        boolean[] running = {true};
        long deadline = android.os.SystemClock.uptimeMillis() + 30_000;
        while (running[0] && android.os.SystemClock.uptimeMillis() < deadline) {
            runOnMainSync(() -> {
                try {
                    running[0] = checking.getBoolean(activity.settings);
                } catch (IllegalAccessException failure) {
                    throw new AssertionError(failure);
                }
            });
            if (running[0]) Thread.sleep(250);
        }
        assertTrue(!running[0], "Live startup check did not finish");
        var available = SettingsPage.class.getDeclaredField("available");
        available.setAccessible(true);
        runOnMainSync(() -> {
            try {
                available.set(activity.settings, new Updates.Release(manifest,
                        URI.create("https://github.com/Flo-Ari/fittee/releases/download/" + manifest.tag() + "/fittee.apk")));
                activity.switchTab(MainActivity.Tab.SETTINGS);
            } catch (IllegalAccessException failure) {
                throw new AssertionError(failure);
            }
        });
        File done = new File(context.getCacheDir(), "update-fixture.done");
        Files.deleteIfExists(done.toPath());
        long end = android.os.SystemClock.uptimeMillis() + 120_000;
        while (!done.exists() && android.os.SystemClock.uptimeMillis() < end) Thread.sleep(250);
    }

    private Updates.Manifest manifest(File apk) throws Exception {
        var info = getTargetContext().getPackageManager().getPackageArchiveInfo(apk.getPath(), 0);
        if (info == null) throw new IOException("Unreadable APK fixture " + apk.getName());
        return new Updates.Manifest("v" + info.versionName, info.versionName, info.getLongVersionCode(),
                getTargetContext().getPackageName(), Updates.sha256(apk), apk.length());
    }

    private static void reject(CheckedWork work, String match) throws Exception {
        try {
            work.run();
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains(match), "wrong reason: " + expected);
            return;
        }
        throw new AssertionError("expected operation to fail: " + match);
    }

    private static void assertTrue(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private interface CheckedWork {
        void run() throws Exception;
    }
}
