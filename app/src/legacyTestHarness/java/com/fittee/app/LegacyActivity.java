package com.fittee.app;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.inputmethod.InputMethodManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

public final class LegacyActivity extends Activity {
    enum Appearance {
        LIGHT("浅色"), DARK("深色"), SYSTEM("跟随系统");

        final String label;

        Appearance(String label) { this.label = label; }
    }

    enum Tab {
        CALENDAR("日历", "calendar"), TRAINING("健身", "training"),
        FOOD("热量", "food"), SETTINGS("设置", "settings");

        final String label;
        final String glyph;

        Tab(String label, String glyph) {
            this.label = label;
            this.glyph = glyph;
        }
    }

    private Ui ui;
    Appearance appearance;
    LocalStore store;
    CalendarPage calendar;
    TrainingPage training;
    FoodPage food;
    SettingsPage settings;
    Tab tab = Tab.CALENDAR;

    private Runnable pageBack;
    String page;
    private FrameLayout root;
    private TabPager pager;
    private LinearLayout preview;
    private LiquidGlass.GlassDockLayout nav;
    private boolean navVisible;
    private final Map<String, Integer> scrollMemory = new HashMap<>();
    private String overrideScrollPage;
    private int overrideScrollY;
    private final ExecutorService background = Executors.newFixedThreadPool(3);

    @Override public void onCreate(Bundle state) {
        var preferences = getSharedPreferences("appearance", MODE_PRIVATE);
        appearance = Appearance.valueOf(preferences.getString("mode", Appearance.SYSTEM.name()));
        boolean systemDark = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        boolean dark = appearance == Appearance.DARK || (appearance == Appearance.SYSTEM && systemDark);
        setTheme(dark ? R.style.Theme_Fittee_Dark : R.style.Theme_Fittee);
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
        if (state != null) {
            Bundle savedScrolls = state.getBundle("scrollMemory");
            if (savedScrolls != null) {
                for (String key : savedScrolls.keySet()) {
                    scrollMemory.put(key, Math.max(0, savedScrolls.getInt(key)));
                }
            }
            String savedPage = state.getString("page");
            if (savedPage != null && state.containsKey("scrollY")) {
                scrollMemory.put(savedPage, Math.max(0, state.getInt("scrollY")));
            }
        }
        Tab initial = state == null ? Tab.CALENDAR : Tab.valueOf(state.getString("tab", Tab.CALENDAR.name()));
        switchTab(initial);
        training.migrateOldState();
        if (state != null) {
            String savedPage = state.getString("page");
            switch (initial) {
                case CALENDAR -> training.resumeSession(savedPage, Tab.CALENDAR, "calendar", calendar::show);
                case TRAINING -> training.resume(savedPage);
                case FOOD -> food.resume(savedPage);
                case SETTINGS -> settings.resume(savedPage);
            }
        }
        settings.startUpdates();
    }

    void setAppearance(Appearance next) {
        if (appearance == next) return;
        if (getSharedPreferences("appearance", MODE_PRIVATE).edit().putString("mode", next.name()).commit()) {
            recreate();
        } else {
            alert("保存失败", "无法保存外观设置，请检查设备可用空间。");
        }
    }

    private void setup() {
        getWindow().setDecorFitsSystemWindows(false);
        getWindow().setStatusBarContrastEnforced(false);
        getWindow().setNavigationBarContrastEnforced(false);
        root = new FrameLayout(this);
        root.setBackground(new LiquidGlass.BackdropDrawable(ui.dark));
        pager = new TabPager(this, ui);
        root.addView(pager, new FrameLayout.LayoutParams(-1, -1));
        nav = new LiquidGlass.GlassDockLayout(this, ui);
        nav.setVisibility(View.GONE);
        nav.setBackdropSource(pager);
        FrameLayout.LayoutParams navParams = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        navParams.setMargins(ui.dp(14), 0, ui.dp(14), ui.dp(8));
        root.addView(nav, navParams);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            WindowInsetsController bars = view.getWindowInsetsController();
            if (bars != null) {
                int light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                bars.setSystemBarsAppearance(ui.dark ? 0 : light, light);
            }
            var sides = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            var ime = insets.getInsets(WindowInsets.Type.ime());
            view.setPadding(sides.left, sides.top, sides.right, Math.max(sides.bottom, ime.bottom));
            boolean keyboard = insets.isVisible(WindowInsets.Type.ime());
            var gestures = insets.getInsets(WindowInsets.Type.systemGestures());
            pager.setTouchBounds(Math.max(0, gestures.left - sides.left),
                    Math.max(0, gestures.right - sides.right), keyboard);
            navVisible = !keyboard && store != null;
            nav.setVisibility(navVisible ? View.VISIBLE : View.GONE);
            pager.setScrollBottomPadding(navVisible ? ui.dp(96) : ui.dp(20));
            if (navVisible) nav.invalidateBackdrop();
            return WindowInsets.CONSUMED;
        });
        setContentView(root);
    }

    int currentScrollY() {
        return pager.scrollY();
    }

    void rememberCurrentScroll() {
        if (page != null && preview == null) {
            scrollMemory.put(page, Math.max(0, pager.scrollY()));
        }
    }

    void rememberScroll(String screenId, int y) {
        if (screenId == null) return;
        int clamped = Math.max(0, y);
        scrollMemory.put(screenId, clamped);
        overrideScrollPage = screenId;
        overrideScrollY = clamped;
    }

    void resetScroll(String screenId) {
        if (screenId == null) return;
        scrollMemory.put(screenId, 0);
        overrideScrollPage = screenId;
        overrideScrollY = 0;
        if (screenId.equals(page)) pager.restoreScroll(0);
    }

    void resetSecondaryScroll(String screenId) {
        if (screenId != null) scrollMemory.remove(screenId);
    }

    Runnable returnTo(Tab originTab, String originPage, Runnable showOrigin) {
        int savedY = Math.max(0, pager.scrollY());
        if (originPage != null) scrollMemory.put(originPage, savedY);
        return () -> {
            hideKeyboard();
            tab = originTab;
            if (originPage != null) rememberScroll(originPage, savedY);
            showOrigin.run();
            refreshNav();
            root.requestApplyInsets();
            nav.invalidateBackdrop();
        };
    }

    void switchTab(Tab next) {
        rememberCurrentScroll();
        hideKeyboard();
        tab = next;
        renderTab(next);
        refreshNav();
        root.requestApplyInsets();
        nav.invalidateBackdrop();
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

    void resetScroll() {
        if (page != null) scrollMemory.put(page, 0);
        pager.restoreScroll(0);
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
        int scrollY;
        if (active) {
            if (page != null && !id.equals(page)) {
                scrollMemory.put(page, Math.max(0, pager.scrollY()));
            }
            if (id.equals(overrideScrollPage)) {
                scrollY = overrideScrollY;
                overrideScrollPage = null;
            } else {
                scrollY = id.equals(page) ? pager.scrollY() : scrollMemory.getOrDefault(id, 0);
            }
            page = id;
            pageBack = back;
        } else {
            scrollY = scrollMemory.getOrDefault(id, 0);
        }
        LinearLayout header = ui.row();
        header.setPadding(ui.dp(16), ui.dp(10), ui.dp(16), ui.dp(8));
        if (back != null) {
            Ui.Glyph backButton = new Ui.Glyph(this, "back", ui.ink);
            LinearLayout hit = ui.row();
            hit.setGravity(Gravity.CENTER);
            hit.addView(backButton, new LinearLayout.LayoutParams(ui.dp(22), ui.dp(22)));
            hit.setContentDescription("返回");
            ui.clickGlass(hit, LiquidGlass.Tier.HEADER_PILL, -1, false, () -> { hideKeyboard(); back.run(); });
            header.addView(hit, new LinearLayout.LayoutParams(ui.dp(44), ui.dp(44)));
            ui.gap(header, 12);
        }
        LinearLayout labels = ui.column();
        TextView heading = ui.text(title, back == null ? 28 : 23, ui.ink, true);
        heading.setAccessibilityHeading(true);
        labels.addView(heading);
        if (subtitle != null) labels.addView(ui.text(subtitle, 13, ui.muted, false));
        header.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
        if (headerAction != null) {
            ui.gap(header, 8);
            header.addView(headerAction);
        }
        content.addView(header, new LinearLayout.LayoutParams(-1, -2));

        RestoringScrollView scroll = new RestoringScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setVerticalScrollBarEnabled(true);
        scroll.setPadding(0, 0, 0, navVisible ? ui.dp(96) : ui.dp(20));
        scroll.setDescendantFocusability(android.view.ViewGroup.FOCUS_BEFORE_DESCENDANTS);
        scroll.setFocusableInTouchMode(true);
        scroll.setOnScrollChangeListener((view, x, y, oldX, oldY) -> {
            if (active && navVisible && !pager.isGesturing()) nav.invalidateBackdrop();
        });
        LinearLayout body = ui.column();
        body.setPadding(ui.dp(16), ui.dp(4), ui.dp(16), ui.dp(12));
        body.setFocusableInTouchMode(true);
        body.setDescendantFocusability(android.view.ViewGroup.FOCUS_BEFORE_DESCENDANTS);
        render.accept(body);
        scroll.addView(body, new ScrollView.LayoutParams(-1, -2));
        content.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        if (scrollY > 0) scroll.restoreScrollY(scrollY);
        if (active) {
            pager.setPage(content);
            body.requestFocus();
            nav.invalidateBackdrop();
        }
    }

    void refreshNav() {
        nav.removeAllViews();
        nav.setPadding(ui.dp(6), ui.dp(5), ui.dp(6), ui.dp(5));
        int ripple = ui.dark ? 0x33a8d7ac : 0x243b644a;
        for (Tab item : Tab.values()) {
            boolean active = item == tab;
            boolean update = item == Tab.SETTINGS && settings != null && settings.hasUpdate();
            LinearLayout tile = ui.column();
            tile.setGravity(Gravity.CENTER);
            tile.setMinimumHeight(ui.dp(54));
            ui.pad(tile, 4, 6);
            Ui.Glyph glyph = new Ui.Glyph(this, item.glyph, active ? ui.ink : ui.muted);
            tile.addView(glyph, new LinearLayout.LayoutParams(ui.dp(21), ui.dp(21)));
            ui.gap(tile, 2);
            TextView label = ui.text(item.label + (update ? " •" : ""), 11, active ? ui.ink : ui.muted, active);
            label.setGravity(Gravity.CENTER);
            label.setSingleLine(true);
            tile.addView(label);
            tile.setContentDescription(item.label + (update ? "，有新版" : ""));
            tile.setSelected(active);
            if (active) {
                ui.clickGlass(tile, LiquidGlass.Tier.NAV_ACTIVE, -1, false, () -> switchTab(item));
            } else {
                tile.setBackground(new RippleDrawable(ColorStateList.valueOf(ripple),
                        null, LiquidGlass.rippleMask(ui, -1)));
                tile.setOnClickListener(ignored -> switchTab(item));
                tile.setFocusable(true);
                LiquidGlass.attachSpring(tile, false);
            }
            LinearLayout.LayoutParams slot = new LinearLayout.LayoutParams(0, -2, 1);
            slot.setMargins(ui.dp(2), 0, ui.dp(2), 0);
            nav.addView(tile, slot);
        }
        nav.invalidateBackdrop();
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
        ui.showDialog(new AlertDialog.Builder(this).setTitle(title).setMessage(message)
                .setPositiveButton("好", null).create());
    }

    void toast(String value) {
        Toast.makeText(this, value, Toast.LENGTH_SHORT).show();
    }

    void hideKeyboard() {
        View focused = getCurrentFocus();
        if (focused != null) {
            getSystemService(InputMethodManager.class).hideSoftInputFromWindow(focused.getWindowToken(), 0);
            if (!(focused instanceof ScrollView)) focused.clearFocus();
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
        rememberCurrentScroll();
        state.putString("tab", tab.name());
        state.putString("page", page);
        state.putInt("scrollY", pager.scrollY());
        Bundle scrolls = new Bundle();
        for (var entry : scrollMemory.entrySet()) scrolls.putInt(entry.getKey(), entry.getValue());
        state.putBundle("scrollMemory", scrolls);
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

    @SuppressLint("ViewConstructor")
    static final class RestoringScrollView extends ScrollView {
        private int pendingScrollY = -1;

        RestoringScrollView(android.content.Context context) {
            super(context);
        }

        void restoreScrollY(int y) {
            pendingScrollY = Math.max(0, y);
            applyPending();
        }

        int scrollPosition() {
            return pendingScrollY >= 0 ? pendingScrollY : getScrollY();
        }

        @Override public boolean dispatchTouchEvent(MotionEvent event) {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) pendingScrollY = -1;
            return super.dispatchTouchEvent(event);
        }

        @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
            super.onLayout(changed, l, t, r, b);
            applyPending();
        }

        private void applyPending() {
            if (pendingScrollY < 0 || getChildCount() == 0) return;
            View child = getChildAt(0);
            if (getHeight() <= 0 || child.getHeight() <= 0) return;
            int maxScroll = Math.max(0, child.getHeight() + getPaddingTop() + getPaddingBottom() - getHeight());
            int target = Math.min(pendingScrollY, maxScroll);
            scrollTo(0, target);
            pendingScrollY = -1;
        }
    }
}
