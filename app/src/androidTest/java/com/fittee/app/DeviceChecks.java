package com.fittee.app;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.os.Bundle;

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
            if (options.containsKey("updateFixture")) {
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
        var sameVersion = new Updates.Manifest("v0.1.0", "0.1.0", 1, "com.fittee.app", Updates.sha256(installed), installed.length());
        reject(() -> updates.validateApk(installed, sameVersion), "版本");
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
                        URI.create("https://github.com/Flo-Ari/fittee/releases/download/v0.1.1/fittee.apk"), "Emulator update fixture"));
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

    private static Updates.Manifest manifest(File apk) throws Exception {
        return new Updates.Manifest("v0.1.1", "0.1.1", 2, "com.fittee.app", Updates.sha256(apk), apk.length());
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
