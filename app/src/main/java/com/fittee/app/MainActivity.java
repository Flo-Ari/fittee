package com.fittee.app;

import android.app.NativeActivity;
import android.content.ClipData;
import android.content.Intent;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.View;
import android.view.KeyEvent;
import android.view.WindowInsets;
import android.view.inputmethod.InputMethodManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputConnectionWrapper;
import android.widget.EditText;
import android.widget.FrameLayout;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends NativeActivity {
    static {
        System.loadLibrary("fittee");
    }

    private static final int IMPORT = 52;
    private static final int EXPORT = 53;
    private static final int CAMERA = 54;
    private static final int DRIVE = 55;
    private static final int MAX_BACKUP = 12 * 1024 * 1024;

    private final ConcurrentLinkedQueue<String> events = new ConcurrentLinkedQueue<>();
    private final ExecutorService files = Executors.newSingleThreadExecutor();
    private EditText keyboard;
    private boolean settingEditor, keyboardVisible;
    private long editorId;
    private String exportPath, cameraPath, drivePackage;
    private String legacyActivity = "{}";

    @Override public void onCreate(Bundle state) {
        legacyActivity = legacyState(state);
        super.onCreate(state);
        if (state != null) {
            exportPath = state.getString("exportPath");
            cameraPath = state.getString("cameraPath");
            drivePackage = state.getString("drivePackage");
        }
        keyboard = new EditorView();
        keyboard.setBackgroundColor(android.graphics.Color.TRANSPARENT);
        keyboard.setTextColor(android.graphics.Color.TRANSPARENT);
        keyboard.setCursorVisible(false);
        keyboard.setContentDescription("Fittee 输入");
        keyboard.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        keyboard.setPadding(0, 0, 0, 0);
        keyboard.setVisibility(View.GONE);
        addContentView(keyboard, new FrameLayout.LayoutParams(1, 1));
        keyboard.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) {
                if (!settingEditor && editorId != 0) emit("edit", Long.toUnsignedString(editorId), text.toString());
            }
            @Override public void afterTextChanged(Editable editor) {}
        });
        getWindow().getDecorView().getViewTreeObserver().addOnGlobalLayoutListener(() -> {
            WindowInsets insets = getWindow().getDecorView().getRootWindowInsets();
            boolean visible = insets != null && insets.isVisible(WindowInsets.Type.ime());
            if (keyboardVisible != visible) emit("configuration");
            if (keyboardVisible && !visible && editorId != 0) {
                emit("ime-closed", Long.toUnsignedString(editorId));
                clearEditor(false);
            }
            keyboardVisible = visible;
        });
    }

    @Override public void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("exportPath", exportPath);
        state.putString("cameraPath", cameraPath);
        state.putString("drivePackage", drivePackage);
    }

    @Override public void onBackPressed() {
        if (editorId != 0) {
            emit("ime-closed", Long.toUnsignedString(editorId));
            clearEditor(true);
        } else {
            emit("back");
        }
    }

    @Override public void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        emit("configuration");
    }

    @Override protected void onDestroy() {
        files.shutdown();
        super.onDestroy();
    }

    @SuppressWarnings("unused") // JNI entry point.
    public String platform(String command, String first, String second) {
        try {
            return switch (command) {
                case "root" -> getNoBackupFilesDir().getAbsolutePath();
                case "cache" -> getCacheDir().getAbsolutePath();
                case "origin" -> getString(R.string.feedback_origin);
                case "version" -> getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
                case "version-code" -> Long.toString(getPackageManager().getPackageInfo(getPackageName(), 0).getLongVersionCode());
                case "font-scale" -> Float.toString(getResources().getConfiguration().fontScale);
                case "insets" -> windowInsets();
                case "night" -> Boolean.toString((getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                    == Configuration.UI_MODE_NIGHT_YES);
                case "theme" -> getSharedPreferences("appearance", MODE_PRIVATE).getString("mode", "SYSTEM");
                case "legacy-feedback" -> legacyFeedback();
                case "legacy-activity" -> legacyActivity;
                case "vault-load" -> PlatformVault.load(getNoBackupFilesDir());
                case "vault-save" -> { PlatformVault.save(getNoBackupFilesDir(), first); yield "ok"; }
                case "vault-clear" -> { PlatformVault.clear(getNoBackupFilesDir()); yield "ok"; }
                case "exercise-art" -> exerciseArt(first);
                case "verify-apk" -> verifyApk(first, second) ? "ok" : "";
                case "poll" -> {
                    JSONArray result = new JSONArray();
                    for (String item; (item = events.poll()) != null;) result.put(new JSONArray(item));
                    yield result.toString();
                }
                default -> {
                    runOnUiThread(() -> {
                        try {
                            dispatch(command, first, second);
                        } catch (Exception error) {
                            emit("error", command);
                        }
                    });
                    yield "ok";
                }
            };
        } catch (Exception error) {
            return "";
        }
    }

    private void dispatch(String command, String first, String second) throws Exception {
        switch (command) {
            case "edit" -> showEditor(new JSONObject(first), second);
            case "editor-insert", "editor-delete" -> editFromHardware(command, first, second);
            case "hide-ime" -> clearEditor(true);
            case "exit" -> super.onBackPressed();
            case "colors" -> applySystemColors(first.equals("dark"));
            case "import" -> {
                drivePackage = first.isEmpty() ? null : first;
                Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("application/json")
                    .addCategory(Intent.CATEGORY_OPENABLE);
                if (drivePackage != null) {
                    if (getPackageManager().getLaunchIntentForPackage(drivePackage) == null) {
                        emit("error", "drive-unavailable");
                        break;
                    }
                    intent.putExtra("android.provider.extra.SHOW_ADVANCED", true);
                }
                startActivityForResult(intent, drivePackage == null ? IMPORT : DRIVE);
            }
            case "export" -> {
                exportPath = first;
                startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/json")
                    .addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE, second), EXPORT);
            }
            case "share" -> {
                File archive = new File(first);
                Uri uri = AppFiles.uri(this, AppFiles.BACKUP, archive.getName());
                Intent share = new Intent(Intent.ACTION_SEND).setType("application/json").setPackage(second)
                    .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                share.setClipData(ClipData.newRawUri(archive.getName(), uri));
                startActivity(share);
            }
            case "open-drive" -> {
                Intent drive = getPackageManager().getLaunchIntentForPackage(first);
                if (drive == null) emit("error", "drive-unavailable");
                else startActivity(drive);
            }
            case "photo" -> {
                File photo = new File(first);
                if (!photo.createNewFile()) throw new IOException();
                Uri uri = AppFiles.uri(this, AppFiles.PHOTO, photo.getName());
                Intent capture = new Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                capture.setClipData(ClipData.newRawUri(photo.getName(), uri));
                try {
                    cameraPath = first;
                    startActivityForResult(capture, CAMERA);
                } catch (RuntimeException error) {
                    cameraPath = null;
                    Files.deleteIfExists(photo.toPath());
                    throw error;
                }
            }
            case "install" -> {
                if (!getPackageManager().canRequestPackageInstalls()) {
                    startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName())));
                    emit("error", "installation-permission");
                    break;
                }
                Uri uri = AppFiles.uri(this, AppFiles.UPDATE, new File(first).getName());
                startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
            }
            default -> emit("error", command);
        }
    }

    private String legacyFeedback() throws Exception {
        var prefs = getSharedPreferences("feedback", MODE_PRIVATE);
        String id = prefs.getString("id", null);
        return new JSONObject().put("draft", prefs.getString("draft", ""))
            .put("id", id == null ? JSONObject.NULL : id).put("pending", prefs.getBoolean("pending", false)).toString();
    }

    private static String legacyState(Bundle state) {
        if (state == null) return "{}";
        try {
            var result = new JSONObject();
            for (String key : new String[]{"tab", "page", "date", "month", "exerciseFilter",
                    "foodQuery", "foodGroup", "energyCategory", "trainingSession", "trainingDate",
                    "trainingStart", "trainingEnd", "draftDate"}) {
                if (state.containsKey(key)) result.put(key, state.getString(key));
            }
            result.put("trainingAnalysis", state.getBoolean("trainingAnalysis"));
            JSONArray rows = new JSONArray();
            String[] names = state.getStringArray("draftExercises");
            if (names != null) for (String name : names) {
                double[] weights = state.getDoubleArray("draftKg-" + name);
                int[] reps = state.getIntArray("draftReps-" + name);
                if (weights == null || reps == null || weights.length != reps.length || reps.length == 0) continue;
                var sets = new JSONArray();
                for (int i = 0; i < reps.length; i++) {
                    sets.put(new JSONObject().put("kg", weights[i]).put("reps", reps[i]));
                }
                rows.put(new JSONObject().put("exercise", name).put("sets", sets));
            }
            if (rows.length() > 0) result.put("draftExercises", rows);
            return result.toString();
        } catch (Exception invalid) {
            return "{}";
        }
    }

    private String windowInsets() throws Exception {
        var window = getWindow();
        WindowInsets insets = window.getDecorView().getRootWindowInsets();
        if (insets == null) return "";
        var bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
        var ime = insets.getInsets(WindowInsets.Type.ime());
        return new JSONObject().put("top", bars.top).put("left", bars.left)
            .put("right", bars.right).put("bottom", Math.max(bars.bottom, ime.bottom))
            .put("height", window.getWindowManager().getCurrentWindowMetrics().getBounds().height()).toString();
    }

    @android.annotation.SuppressLint("DiscouragedApi")
    private String exerciseArt(String name) {
        if (!name.matches("[a-z_]+")) return "";
        int resource = getResources().getIdentifier("fitness_" + name, "drawable", getPackageName());
        if (resource == 0) return "";
        var drawable = getDrawable(resource);
        if (drawable == null) return "";
        int size = 64;
        var bitmap = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888);
        try {
            drawable.setBounds(0, 0, size, size);
            drawable.draw(new android.graphics.Canvas(bitmap));
            int[] pixels = new int[size * size];
            bitmap.getPixels(pixels, 0, size, 0, 0, size, size);
            byte[] rgba = new byte[pixels.length * 4];
            for (int i = 0; i < pixels.length; i++) {
                rgba[4 * i] = (byte) 255;
                rgba[4 * i + 1] = (byte) 255;
                rgba[4 * i + 2] = (byte) 255;
                rgba[4 * i + 3] = (byte) (pixels[i] >>> 24);
            }
            return android.util.Base64.encodeToString(rgba, android.util.Base64.NO_WRAP);
        } finally {
            bitmap.recycle();
        }
    }

    @SuppressWarnings("deprecation")
    private void applySystemColors(boolean dark) {
        int color = dark ? 0xff0e1511 : 0xfff2f4ed;
        getWindow().setStatusBarColor(color);
        getWindow().setNavigationBarColor(color);
        var controller = getWindow().getInsetsController();
        if (controller != null) {
            int light = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            controller.setSystemBarsAppearance(dark ? 0 : light, light);
        }
    }

    private void showEditor(JSONObject request, String text) throws Exception {
        long id = Long.parseUnsignedLong(request.getString("id"));
        if (id == editorId) return;
        editorId = id;
        settingEditor = true;
        try {
            int type = switch (request.getString("kind")) {
                case "decimal" -> InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL;
                case "integer" -> InputType.TYPE_CLASS_NUMBER;
                case "secret" -> InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD;
                case "multiline" -> InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE;
                default -> InputType.TYPE_CLASS_TEXT;
            };
            keyboard.setSingleLine(!request.getString("kind").equals("multiline"));
            keyboard.setInputType(type);
            keyboard.setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI);
            keyboard.setText(text);
            if (request.optBoolean("selectAll")) keyboard.selectAll();
            else keyboard.setSelection(text.length());
            keyboard.setVisibility(View.VISIBLE);
            keyboard.requestFocus();
            getSystemService(InputMethodManager.class).showSoftInput(keyboard, InputMethodManager.SHOW_IMPLICIT);
        } finally {
            settingEditor = false;
        }
    }

    private void clearEditor(boolean hide) {
        editorId = 0;
        if (hide) getSystemService(InputMethodManager.class).hideSoftInputFromWindow(keyboard.getWindowToken(), 0);
        keyboard.clearFocus();
        keyboard.setText("");
        keyboard.setVisibility(View.GONE);
    }

    private void editFromHardware(String operation, String id, String value) {
        if (editorId == 0 || !Long.toUnsignedString(editorId).equals(id)) return;
        Editable text = keyboard.getText();
        int start = Math.min(keyboard.getSelectionStart(), keyboard.getSelectionEnd());
        int end = Math.max(keyboard.getSelectionStart(), keyboard.getSelectionEnd());
        if (start < 0) start = end = text.length();
        if (operation.equals("editor-delete") && start == end && start > 0) {
            start = Character.offsetByCodePoints(text, start, -1);
        }
        text.replace(start, end, operation.equals("editor-delete") ? "" : value);
    }

    @android.annotation.SuppressLint("ViewConstructor")
    private final class EditorView extends EditText {
        EditorView() {
            super(MainActivity.this);
        }

        @Override public InputConnection onCreateInputConnection(EditorInfo info) {
            InputConnection connection = super.onCreateInputConnection(info);
            if (connection == null) return null;
            return new InputConnectionWrapper(connection, false) {
                @Override public boolean sendKeyEvent(KeyEvent event) {
                    // Numeric IMEs may send digit key events instead of committing text.
                    // Deliver these directly to the Android editor ahead of the native surface.
                    int code = event.getKeyCode();
                    if (code == KeyEvent.KEYCODE_DEL || event.getUnicodeChar() != 0) {
                        return switch (event.getAction()) {
                            case KeyEvent.ACTION_DOWN -> EditorView.this.onKeyDown(code, event);
                            case KeyEvent.ACTION_UP -> EditorView.this.onKeyUp(code, event);
                            default -> super.sendKeyEvent(event);
                        };
                    }
                    return super.sendKeyEvent(event);
                }
            };
        }
    }

    private boolean verifyApk(String path, String expected) throws Exception {
        var manager = getPackageManager();
        int flag = android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES;
        var current = manager.getPackageInfo(getPackageName(), flag);
        var candidate = manager.getPackageArchiveInfo(path, flag);
        var identity = new JSONObject(expected);
        if (candidate == null || candidate.signingInfo == null || current.signingInfo == null
                || !getPackageName().equals(candidate.packageName)
                || !identity.getString("applicationId").equals(candidate.packageName)
                || !identity.getString("version").equals(candidate.versionName)
                || candidate.getLongVersionCode() != identity.getLong("versionCode")
                || candidate.getLongVersionCode() <= current.getLongVersionCode()) return false;
        var installed = new java.util.HashSet<>(java.util.Arrays.asList(current.signingInfo.getApkContentsSigners()));
        return !installed.isEmpty() && installed.equals(new java.util.HashSet<>(
            java.util.Arrays.asList(candidate.signingInfo.getApkContentsSigners())));
    }

    @Override @SuppressWarnings("deprecation")
    protected void onActivityResult(int request, int result, Intent intent) {
        super.onActivityResult(request, result, intent);
        if (request == CAMERA) {
            String path = cameraPath;
            cameraPath = null;
            if (path == null) return;
            File photo = new File(path);
            revokeUriPermission(AppFiles.uri(this, AppFiles.PHOTO, photo.getName()),
                Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            if (result == RESULT_OK) {
                files.execute(() -> {
                    try {
                        emit("photo", PlatformCamera.prepare(photo).getAbsolutePath());
                    } catch (Exception error) {
                        emit("error", "photo");
                    }
                });
            } else {
                photo.delete();
            }
            return;
        }
        if (result != RESULT_OK || intent == null || intent.getData() == null) return;
        Uri uri = intent.getData();
        if (request == IMPORT || request == DRIVE) {
            String expectedDrive = drivePackage;
            files.execute(() -> {
                File incoming = null;
                try {
                    if (request == DRIVE && !fromDrive(uri, expectedDrive)) throw new IOException();
                    incoming = File.createTempFile("fittee-import-", ".json", getCacheDir());
                    try (InputStream input = getContentResolver().openInputStream(uri);
                         OutputStream output = Files.newOutputStream(incoming.toPath())) {
                        if (input == null) throw new IOException();
                        byte[] buffer = new byte[16_384];
                        int total = 0;
                        for (int count; (count = input.read(buffer)) != -1;) {
                            total += count;
                            if (total > MAX_BACKUP) throw new IOException();
                            output.write(buffer, 0, count);
                        }
                    }
                    emit("import", incoming.getAbsolutePath());
                } catch (Exception error) {
                    if (incoming != null) incoming.delete();
                    emit("error", request == DRIVE ? "drive-import" : "import");
                }
            });
        } else if (request == EXPORT && exportPath != null) {
            File pending = new File(exportPath);
            exportPath = null;
            files.execute(() -> {
                try (OutputStream output = getContentResolver().openOutputStream(uri, "wt")) {
                    if (output == null) throw new IOException();
                    Files.copy(pending.toPath(), output);
                    emit("export");
                } catch (Exception error) {
                    emit("error", "export");
                } finally {
                    pending.delete();
                }
            });
        }
    }

    private boolean fromDrive(Uri uri, String expected) {
        if (!"content".equals(uri.getScheme()) || uri.getAuthority() == null || expected == null) return false;
        var provider = getPackageManager().resolveContentProvider(uri.getAuthority(), 0);
        return provider != null && expected.equals(provider.packageName);
    }

    private void emit(String... values) {
        events.add(new JSONArray(java.util.Arrays.asList(values)).toString());
        nativeWake();
    }

    private static native void nativeWake();
}
