package com.fittee.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.inputmethod.InputMethodManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

public final class MainActivity extends Activity {
    enum Tab {
        CALENDAR("日历", "calendar"), TRAINING("健身", "training"),
        FOOD("食物", "food"), SETTINGS("设置", "settings");

        final String label;
        final String glyph;

        Tab(String label, String glyph) {
            this.label = label;
            this.glyph = glyph;
        }
    }

    private Ui ui;
    LocalStore store;
    CalendarPage calendar;
    TrainingPage training;
    FoodPage food;
    SettingsPage settings;
    Tab tab = Tab.CALENDAR;

    private Runnable pageBack;
    String page;
    private LinearLayout root;
    private TabPager pager;
    private LinearLayout preview;
    private LinearLayout nav;
    private final ExecutorService background = Executors.newFixedThreadPool(3);

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        ui = new Ui(this);
        setup();
        try {
            store = LocalStore.appStore(getNoBackupFilesDir());
            calendar = new CalendarPage(this, ui, state);
            training = new TrainingPage(this, ui, state);
            food = new FoodPage(this, ui, state);
            settings = new SettingsPage(this, ui);
        } catch (Exception error) {
            screen("error", "读取本机数据失败", null, null, body -> {
                ui.note(body, "请检查设备存储后重新打开 Fittee。");
                ui.gap(body, 12);
                body.addView(ui.button("重试", true, this::recreate));
            });
            return;
        }
        Tab initial = state == null ? Tab.CALENDAR : Tab.valueOf(state.getString("tab", Tab.CALENDAR.name()));
        switchTab(initial);
        training.migrateOldState();
        if (initial == Tab.SETTINGS && state != null) settings.resume(state.getString("page"));
        if (initial == Tab.TRAINING && state != null) training.resume(state.getString("page"));
        settings.startUpdates();
    }

    private void setup() {
        getWindow().setDecorFitsSystemWindows(false);
        getWindow().setStatusBarContrastEnforced(false);
        getWindow().setNavigationBarContrastEnforced(false);
        WindowInsetsController bars = getWindow().getDecorView().getWindowInsetsController();
        if (bars != null) {
            int light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            bars.setSystemBarsAppearance(light, light);
        }
        root = ui.column();
        root.setBackgroundColor(Ui.PAPER);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            var sides = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            var ime = insets.getInsets(WindowInsets.Type.ime());
            view.setPadding(sides.left, sides.top, sides.right, Math.max(sides.bottom, ime.bottom));
            boolean keyboard = insets.isVisible(WindowInsets.Type.ime());
            var gestures = insets.getInsets(WindowInsets.Type.systemGestures());
            pager.setTouchBounds(Math.max(0, gestures.left - sides.left),
                    Math.max(0, gestures.right - sides.right), keyboard);
            nav.setVisibility(keyboard || store == null ? View.GONE : View.VISIBLE);
            return WindowInsets.CONSUMED;
        });
        pager = new TabPager(this, ui);
        root.addView(pager, new LinearLayout.LayoutParams(-1, 0, 1));
        nav = ui.row();
        nav.setVisibility(View.GONE);
        root.addView(nav, new LinearLayout.LayoutParams(-1, -2));
        setContentView(root);
    }

    void switchTab(Tab next) {
        hideKeyboard();
        tab = next;
        renderTab(next);
        refreshNav();
        root.requestApplyInsets();
    }

    private void renderTab(Tab next) {
        switch (next) {
            case CALENDAR -> calendar.show();
            case TRAINING -> training.library();
            case FOOD -> food.show();
            case SETTINGS -> settings.show();
        }
    }

    boolean canSwipeTabs() {
        return store != null && pageBack == null;
    }

    void afterTabGesture(Runnable action) {
        pager.whenIdle(action);
    }

    <T extends View> T activeView(int id) {
        return pager.activeView(id);
    }

    LinearLayout previewTab(Tab next) {
        preview = ui.column();
        try {
            renderTab(next);
            return preview;
        } finally {
            preview = null;
        }
    }

    void screen(String id, String title, String subtitle, Runnable back, Consumer<LinearLayout> render) {
        screen(id, title, subtitle, back, null, render);
    }

    void screen(String id, String title, String subtitle, Runnable back, View headerAction,
                Consumer<LinearLayout> render) {
        boolean active = preview == null;
        LinearLayout content = active ? ui.column() : preview;
        int scrollY = active && id.equals(page) ? pager.scrollY() : 0;
        if (active) {
            page = id;
            pageBack = back;
        }
        LinearLayout header = ui.row();
        header.setPadding(ui.dp(16), ui.dp(8), ui.dp(19), ui.dp(7));
        if (back != null) {
            Ui.Glyph backButton = new Ui.Glyph(this, "back", Ui.INK);
            backButton.setPadding(ui.dp(12), ui.dp(12), ui.dp(12), ui.dp(12));
            // The wrapper sets a large touch target around the 24dp glyph.
            LinearLayout hit = ui.row();
            hit.setGravity(Gravity.CENTER);
            hit.addView(backButton, new LinearLayout.LayoutParams(ui.dp(23), ui.dp(23)));
            hit.setContentDescription("返回");
            ui.click(hit, Ui.SAGE, 13, 0, () -> { hideKeyboard(); back.run(); });
            header.addView(hit, new LinearLayout.LayoutParams(ui.dp(44), ui.dp(44)));
            ui.gap(header, 12);
        }
        LinearLayout labels = ui.column();
        TextView heading = ui.text(title, back == null ? 28 : 24, Ui.INK, true);
        heading.setAccessibilityHeading(true);
        labels.addView(heading);
        if (subtitle != null) labels.addView(ui.text(subtitle, 13, Ui.MUTED, false));
        header.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
        if (headerAction != null) {
            ui.gap(header, 8);
            header.addView(headerAction);
        }
        content.addView(header, new LinearLayout.LayoutParams(-1, -2));

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        LinearLayout body = ui.column();
        body.setPadding(ui.dp(16), ui.dp(6), ui.dp(16), ui.dp(20));
        body.setFocusableInTouchMode(true);
        render.accept(body);
        scroll.addView(body, new ScrollView.LayoutParams(-1, -2));
        content.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        if (active) {
            pager.setPage(content);
            body.requestFocus();
            if (scrollY > 0) scroll.post(() -> scroll.scrollTo(0, scrollY));
        }
    }

    void refreshNav() {
        nav.removeAllViews();
        nav.setBackground(ui.shape(Ui.SURFACE, 0, Ui.LINE));
        nav.setPadding(ui.dp(9), ui.dp(4), ui.dp(9), ui.dp(4));
        for (Tab item : Tab.values()) {
            boolean active = item == tab;
            boolean update = item == Tab.SETTINGS && settings != null && settings.hasUpdate();
            LinearLayout tile = ui.column();
            tile.setGravity(Gravity.CENTER);
            tile.setMinimumHeight(ui.dp(56));
            Ui.Glyph glyph = new Ui.Glyph(this, item.glyph, active ? Ui.INK : Ui.MUTED);
            tile.addView(glyph, new LinearLayout.LayoutParams(ui.dp(22), ui.dp(22)));
            TextView label = ui.text(item.label + (update ? "  •" : ""), 12, active ? Ui.INK : Ui.MUTED, active);
            label.setGravity(Gravity.CENTER);
            tile.addView(label);
            tile.setContentDescription(item.label + (update ? "，有新版" : ""));
            tile.setSelected(active);
            ui.click(tile, active ? Ui.SAGE : Ui.SURFACE, 13, 0, () -> switchTab(item));
            LinearLayout.LayoutParams slot = new LinearLayout.LayoutParams(0, -2, 1);
            slot.setMargins(ui.dp(2), 0, ui.dp(2), 0);
            nav.addView(tile, slot);
        }
    }

    boolean save(Backup.Data data) {
        try {
            store.save(data);
            return true;
        } catch (Exception error) {
            alert("保存失败", "无法写入本机数据，请检查设备可用空间。");
            return false;
        }
    }

    void alert(String title, String message) {
        new AlertDialog.Builder(this).setTitle(title).setMessage(message).setPositiveButton("好", null).show();
    }

    void toast(String value) {
        Toast.makeText(this, value, Toast.LENGTH_SHORT).show();
    }

    void hideKeyboard() {
        View focused = getCurrentFocus();
        if (focused != null) {
            getSystemService(InputMethodManager.class).hideSoftInputFromWindow(focused.getWindowToken(), 0);
            focused.clearFocus();
        }
    }

    <T> void async(Callable<T> work, Consumer<T> success, Consumer<Exception> failure) {
        background.execute(() -> {
            try {
                T result = work.call();
                runOnUiThread(() -> { if (!isDestroyed() && !isFinishing()) success.accept(result); });
            } catch (Exception error) {
                runOnUiThread(() -> { if (!isDestroyed() && !isFinishing()) failure.accept(error); });
            }
        });
    }

    @Override public void onBackPressed() {
        if (pageBack != null) {
            hideKeyboard();
            pageBack.run();
        } else if (store != null && tab != Tab.CALENDAR) switchTab(Tab.CALENDAR);
        else super.onBackPressed();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("tab", tab.name());
        state.putString("page", page);
        if (store != null) {
            calendar.saveState(state);
            training.saveState(state);
            food.saveState(state);
        }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (food != null && requestCode == FoodPage.CAMERA_REQUEST) food.photoResult(resultCode == RESULT_OK);
        if (settings != null) settings.activityResult(requestCode, resultCode, data);
    }

    @Override protected void onDestroy() {
        background.shutdown();
        super.onDestroy();
    }
}
