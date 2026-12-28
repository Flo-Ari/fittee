package com.fittee.app;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.function.IntConsumer;

import javax.net.ssl.HttpsURLConnection;

final class Updates {
    private static final Object CACHE_LOCK = new Object();
    private static final String REPO = "Flo-Ari/fittee";
    private static final URI LATEST = URI.create("https://api.github.com/repos/" + REPO + "/releases/latest");
    private static final String MANIFEST = "android-update.json";
    private static final String APK = "fittee.apk";
    private static final int MAX_JSON = 256 * 1024;
    private static final long MAX_APK = 200L * 1024 * 1024;
    private static final Set<String> ASSET_HOSTS = Set.of("github.com", "release-assets.githubusercontent.com",
            "objects.githubusercontent.com", "github-releases.githubusercontent.com");

    record Manifest(String tag, String version, long versionCode, String applicationId, String sha256, long size) {}
    record Release(Manifest manifest, URI download) {}
    private record Asset(URI url, long size, String digest) {}

    private final Context context;

    Updates(Context context) {
        this.context = context.getApplicationContext();
    }

    Manifest installed() throws PackageManager.NameNotFoundException {
        PackageInfo info = installedInfo();
        return new Manifest("v" + info.versionName, info.versionName, info.getLongVersionCode(), info.packageName, "", 0);
    }

    Release check() throws Exception {
        HttpsURLConnection request = open(LATEST);
        request.setRequestProperty("Accept", "application/vnd.github+json");
        request.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
        JSONObject release;
        try {
            int status = request.getResponseCode();
            if (status == 404) return null;
            if (status != 200) throw new IOException("GitHub 更新查询失败");
            try (var input = request.getInputStream()) {
                release = Backup.object(Backup.utf8(Backup.read(input, MAX_JSON)));
            }
        } finally {
            request.disconnect();
        }
        if (!Boolean.FALSE.equals(release.get("draft")) || !Boolean.FALSE.equals(release.get("prerelease"))) {
            return null;
        }
        String tag = Backup.string(release.get("tag_name"));
        if (!validTag(tag)) throw new IOException("更新标签格式无效");
        JSONArray assets = release.getJSONArray("assets");
        Asset manifestAsset = asset(assets, tag, MANIFEST);
        Asset apkAsset = asset(assets, tag, APK);
        if (manifestAsset.size() > MAX_JSON || apkAsset.size() > MAX_APK) throw new IOException("发布附件过大");
        HttpsURLConnection source = assetConnection(manifestAsset.url());
        byte[] json;
        try (var input = source.getInputStream()) {
            json = Backup.read(input, MAX_JSON);
        } finally {
            source.disconnect();
        }
        if (manifestAsset.size() != json.length || (!manifestAsset.digest().isEmpty()
                && !manifestAsset.digest().equals(digest(MessageDigest.getInstance("SHA-256").digest(json))))) {
            throw new IOException("更新清单校验失败");
        }
        Manifest manifest = parse(Backup.object(Backup.utf8(json)), tag, context.getPackageName());
        if (manifest.size() != apkAsset.size() || (!apkAsset.digest().isEmpty()
                && !manifest.sha256().equals(apkAsset.digest()))) {
            throw new IOException("发布附件与更新清单不一致");
        }
        if (manifest.versionCode() <= installed().versionCode()) return null;
        return new Release(manifest, apkAsset.url());
    }

    static Manifest parse(JSONObject json, String releaseTag, String appId) throws JSONException {
        String tag = Backup.string(json.get("tag"));
        String version = Backup.string(json.get("version"));
        String applicationId = Backup.string(json.get("applicationId"));
        String hash = Backup.string(json.get("sha256"));
        long code = Backup.integer(json, "versionCode");
        long size = Backup.integer(json, "size");
        if (Backup.integer(json, "schemaVersion") != 1 || !APK.equals(json.get("asset")) || !validTag(tag)
                || !tag.equals(releaseTag) || !tag.equals("v" + version) || !appId.equals(applicationId)
                || !hash.matches("[a-f0-9]{64}") || code < 1 || size < 1 || size > MAX_APK) {
            throw new JSONException("更新清单不符合应用与发布版本要求");
        }
        return new Manifest(tag, version, code, applicationId, hash, size);
    }

    Manifest readCache() throws Exception {
        synchronized (CACHE_LOCK) {
            if (!cacheIndex().isFile()) return null;
            try (var input = new FileInputStream(cacheIndex())) {
                JSONObject json = Backup.object(Backup.utf8(Backup.read(input, MAX_JSON)));
                Manifest manifest = parse(json, Backup.string(json.get("tag")), context.getPackageName());
                validateApk(cached(manifest), manifest);
                return manifest;
            } catch (Exception invalid) {
                clearCache();
                return null;
            }
        }
    }

    void clearCache() throws IOException {
        synchronized (CACHE_LOCK) {
            Files.deleteIfExists(cacheIndex().toPath());
            pruneCache(null);
        }
    }

    private File cacheIndex() {
        return new File(new File(context.getCacheDir(), AppFiles.UPDATE), "manifest.json");
    }

    private void pruneCache(File keep) {
        File[] files = cacheIndex().getParentFile().listFiles();
        if (files == null) return;
        for (File file : files) {
            if (file.getName().endsWith(".apk") && !file.equals(keep)) file.delete();
        }
    }

    void download(Release release, IntConsumer progress) throws Exception {
        synchronized (CACHE_LOCK) {
            Manifest manifest = release.manifest();
            File apk = downloadApk(release, progress);
            JSONObject metadata = new JSONObject().put("schemaVersion", 1).put("tag", manifest.tag())
                    .put("version", manifest.version()).put("versionCode", manifest.versionCode())
                    .put("applicationId", manifest.applicationId()).put("asset", APK)
                    .put("sha256", manifest.sha256()).put("size", manifest.size());
            LocalStore.write(cacheIndex(), metadata.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            pruneCache(apk);
        }
    }

    private File downloadApk(Release release, IntConsumer progress) throws Exception {
        Manifest manifest = release.manifest();
        File apk = cached(manifest);
        if (apk.isFile()) {
            try {
                validateApk(apk, manifest);
                return apk;
            } catch (Exception invalid) {
                Files.delete(apk.toPath());
            }
        }
        File directory = apk.getParentFile();
        if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("无法创建下载目录");
        File temporary = File.createTempFile("download-", ".apk", directory);
        try {
            HttpsURLConnection source = assetConnection(release.download());
            try (var input = source.getInputStream(); var output = new FileOutputStream(temporary)) {
                long total = 0;
                int reported = -1;
                byte[] buffer = new byte[64 * 1024];
                for (int count; (count = input.read(buffer)) != -1; ) {
                    total += count;
                    if (total > manifest.size()) throw new IOException("APK 大小校验失败");
                    output.write(buffer, 0, count);
                    int percent = (int) (total * 100 / manifest.size());
                    if (percent != reported) {
                        progress.accept(percent);
                        reported = percent;
                    }
                }
                output.getFD().sync();
            } finally {
                source.disconnect();
            }
            validateApk(temporary, manifest);
            Files.move(temporary.toPath(), apk.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            return apk;
        } finally {
            Files.deleteIfExists(temporary.toPath());
        }
    }

    File cached(Manifest manifest) {
        String name = "fittee-" + manifest.versionCode() + "-" + manifest.sha256().substring(0, 16) + ".apk";
        return AppFiles.file(context, AppFiles.UPDATE, name);
    }

    void validateApk(File apk, Manifest manifest) throws Exception {
        if (apk.length() != manifest.size() || !sha256(apk).equals(manifest.sha256())) {
            throw new IOException("APK 完整性校验失败");
        }
        PackageInfo current = installedInfo();
        PackageInfo candidate = context.getPackageManager().getPackageArchiveInfo(apk.getPath(),
                PackageManager.GET_SIGNING_CERTIFICATES);
        if (candidate == null || !current.packageName.equals(candidate.packageName)
                || !manifest.applicationId().equals(candidate.packageName)) {
            throw new IOException("APK 应用标识校验失败");
        }
        if (candidate.getLongVersionCode() <= current.getLongVersionCode()
                || candidate.getLongVersionCode() != manifest.versionCode()
                || !manifest.version().equals(candidate.versionName)) {
            throw new IOException("APK 版本校验失败");
        }
        Set<Signature> installed = signers(current.signingInfo);
        if (installed.isEmpty() || !installed.equals(signers(candidate.signingInfo))) {
            throw new IOException("APK 与当前安装的签名不同");
        }
    }

    static String sha256(File file) throws Exception {
        MessageDigest algorithm = MessageDigest.getInstance("SHA-256");
        try (var input = new FileInputStream(file)) {
            byte[] buffer = new byte[64 * 1024];
            for (int count; (count = input.read(buffer)) != -1; ) algorithm.update(buffer, 0, count);
        }
        return digest(algorithm.digest());
    }

    private PackageInfo installedInfo() throws PackageManager.NameNotFoundException {
        return context.getPackageManager().getPackageInfo(context.getPackageName(), PackageManager.GET_SIGNING_CERTIFICATES);
    }

    private static Set<Signature> signers(SigningInfo info) {
        if (info == null || info.getApkContentsSigners() == null) return Set.of();
        return new HashSet<>(Arrays.asList(info.getApkContentsSigners()));
    }

    private static Asset asset(JSONArray assets, String tag, String name) throws Exception {
        Asset found = null;
        for (int index = 0; index < assets.length(); index++) {
            JSONObject row = assets.getJSONObject(index);
            if (!name.equals(row.optString("name"))) continue;
            String expected = "https://github.com/" + REPO + "/releases/download/" + tag + "/" + name;
            if (found != null || !"uploaded".equals(row.optString("state"))
                    || !expected.equals(row.get("browser_download_url"))) {
                throw new IOException("GitHub 附件信息无效");
            }
            long size = Backup.integer(row, "size");
            String digest = row.isNull("digest") ? "" : Backup.string(row.get("digest"));
            if (size <= 0 || (!digest.isEmpty() && !digest.matches("sha256:[a-f0-9]{64}"))) {
                throw new IOException("GitHub 附件校验信息无效");
            }
            found = new Asset(URI.create(expected), size, digest.isEmpty() ? "" : digest.substring(7));
        }
        if (found == null) throw new IOException("更新缺少 " + name);
        return found;
    }

    private static boolean validTag(String tag) {
        return tag.matches("v(0|[1-9][0-9]{0,8})\\.(0|[1-9][0-9]{0,8})\\.(0|[1-9][0-9]{0,8})");
    }

    private static String digest(byte[] bytes) {
        StringBuilder value = new StringBuilder(64);
        for (byte b : bytes) value.append(String.format(Locale.ROOT, "%02x", b & 0xff));
        return value.toString();
    }

    private static HttpsURLConnection open(URI uri) throws IOException {
        HttpsURLConnection result = (HttpsURLConnection) uri.toURL().openConnection();
        result.setConnectTimeout(10_000);
        result.setReadTimeout(20_000);
        result.setInstanceFollowRedirects(false);
        result.setRequestProperty("User-Agent", "Fittee-Android");
        return result;
    }

    private static HttpsURLConnection assetConnection(URI uri) throws IOException {
        for (int hop = 0; hop < 5; hop++) {
            if (!"https".equals(uri.getScheme()) || uri.getUserInfo() != null || uri.getPort() != -1
                    || uri.getHost() == null || !ASSET_HOSTS.contains(uri.getHost())) {
                throw new IOException("更新附件的下载地址无效");
            }
            HttpsURLConnection result = open(uri);
            try {
                int status = result.getResponseCode();
                if (status == 200) return result;
                if (status < 300 || status > 399) throw new IOException("GitHub 更新附件下载失败");
                String location = result.getHeaderField("Location");
                if (location == null) throw new IOException("更新附件重定向无效");
                uri = uri.resolve(location);
            } catch (RuntimeException | IOException error) {
                result.disconnect();
                throw error;
            }
            result.disconnect();
        }
        throw new IOException("更新附件重定向次数过多");
    }
}
