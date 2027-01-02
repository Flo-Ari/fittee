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
            } else if (options.containsKey("liquidGlass")) {
                testLiquidGlassAndReturnRestoration();
                testFoodDetailRecreation();
                report.putString("stream", "\nLiquid glass UI, 3-col grid, set numbering, calorie emphasis, borderless controls, tab scroll restoration and activity recreation passed.\n");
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

    private void testLiquidGlassAndReturnRestoration() throws Exception {
        var activity = (LegacyActivity) startActivitySync(new Intent(getTargetContext(), LegacyActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        Backup.Data original = activity.store.data();
        try {
            LocalDate today = LocalDate.now();
            var repeated = new Training.Session(java.util.UUID.randomUUID().toString(), today, 100,
                    java.time.LocalTime.of(18, 0), java.time.LocalTime.of(18, 45),
                    java.util.List.of(new Training.ExerciseLog(Training.Exercise.BENCH,
                            java.util.List.of(new Training.WorkSet(55, 6), new Training.WorkSet(55, 6)))));
            Backup.Data seeded = Backup.Data.empty().withSession(repeated)
                    .withDay(today, new Backup.Day(70.5, Set.of()));
            activity.store.save(seeded);

            Ui ui = new Ui(activity);
            int[] calScroll = new int[1];
            int[] libScroll = new int[1];
            int[] foodScroll = new int[1];
            int[] settingsScroll = new int[1];

            // 1. Calendar: scroll deep, open session, back restores tab + scroll.
            runOnMainSync(() -> activity.switchTab(LegacyActivity.Tab.CALENDAR));
            waitForIdleSync();
            runOnMainSync(() -> {
                ScrollView s = activeScroll(activity);
                s.scrollTo(0, Math.min(ui.dp(320), maxScroll(s)));
                calScroll[0] = s.getScrollY();
                assertTrue(calScroll[0] > 0, "calendar did not scroll");
                View card = findClickableWithText(activeRoot(activity), "哑铃平板卧推");
                assertTrue(card.performClick(), "calendar session card not clickable");
            });
            waitForIdleSync();
            runOnMainSync(() -> {
                assertTrue(activity.page.startsWith("session/"), "did not open session from calendar");
                activity.onBackPressed();
            });
            waitForIdleSync();
            SystemClock.sleep(80);
            runOnMainSync(() -> {
                assertTrue(activity.tab == LegacyActivity.Tab.CALENDAR && "calendar".equals(activity.page),
                        "back did not return to calendar");
                assertTrue(Math.abs(activeScroll(activity).getScrollY() - calScroll[0]) <= 2,
                        "calendar scroll not restored: expected " + calScroll[0] + " got " + activeScroll(activity).getScrollY());
            });

            // 2. Training: verify 3-column grid, small icon, centered labels, scroll preservation, and cross-tab independence.
            runOnMainSync(() -> activity.switchTab(LegacyActivity.Tab.TRAINING));
            waitForIdleSync();
            runOnMainSync(() -> {
                View content = activeRoot(activity);
                View firstCard = findClickableWithText(content, "哑铃平板卧推");
                LinearLayout gridRow = (LinearLayout) firstCard.getParent();
                int cardCount = 0;
                for (int i = 0; i < gridRow.getChildCount(); i++) {
                    if (gridRow.getChildAt(i) instanceof LinearLayout) cardCount++;
                }
                assertTrue(cardCount == 3, "expected 3 exercise cards per row, got " + cardCount);
                android.view.ViewGroup well = (android.view.ViewGroup) ((LinearLayout) firstCard).getChildAt(0);
                assertTrue(well.getHeight() > 0 && well.getHeight() <= ui.dp(60),
                        "exercise icon well unexpected height: " + well.getHeight());
                android.widget.TextView label = findText(firstCard, "哑铃平板卧推");
                assertTrue((label.getGravity() & android.view.Gravity.HORIZONTAL_GRAVITY_MASK) == android.view.Gravity.CENTER_HORIZONTAL,
                        "exercise label is not horizontally centered");
                ScrollView s = activeScroll(activity);
                s.scrollTo(0, Math.min(ui.dp(420), maxScroll(s)));
                libScroll[0] = s.getScrollY();
                assertTrue(libScroll[0] > 0, "training library did not scroll");
            });

            // 2b. Timing dialog positive button says "保存".
            runOnMainSync(() -> findByDescContains(activeRoot(activity), "训练计时").performClick());
            waitForIdleSync();
            runOnMainSync(() -> {
                android.app.AlertDialog dialog = activity.training.activeDialog;
                assertTrue(dialog != null && dialog.isShowing(), "timing dialog did not open");
                assertTrue("保存".contentEquals(dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).getText()),
                        "timing save button text is not 保存");
                dialog.dismiss();
            });
            waitForIdleSync();

            // 2c. Historical 2-identical-set expansion, numbering, centering, borderless remove, spacing, and round-trip save.
            runOnMainSync(() -> activity.training.session(repeated, () -> activity.switchTab(LegacyActivity.Tab.TRAINING)));
            waitForIdleSync();
            runOnMainSync(() -> findClickableWithText(activeRoot(activity), "哑铃平板卧推").performClick());
            waitForIdleSync();
            runOnMainSync(() -> {
                android.app.AlertDialog dialog = activity.training.activeDialog;
                assertTrue(dialog != null && dialog.isShowing(), "exercise record dialog did not open");
                View dv = dialog.getWindow().getDecorView();
                assertTrue(findTextOrNull(dv, "组数") == null, "组数 label should be removed");
                assertTrue(findTextOrNull(dv, "添加不同正式组") == null, "old add label should be replaced");
                findText(dv, "第1组");
                findText(dv, "第2组");
                android.widget.TextView weightTitle = findText(dv, "重量（kg）");
                android.widget.TextView repsTitle = findText(dv, "次数");
                int centerMask = android.view.Gravity.HORIZONTAL_GRAVITY_MASK;
                assertTrue((weightTitle.getGravity() & centerMask) == android.view.Gravity.CENTER_HORIZONTAL,
                        "weight column title not centered");
                assertTrue((repsTitle.getGravity() & centerMask) == android.view.Gravity.CENTER_HORIZONTAL,
                        "reps column title not centered");
                android.widget.EditText firstInput = (android.widget.EditText) findFirst(dv, v -> v instanceof android.widget.EditText);
                assertTrue((firstInput.getGravity() & centerMask) == android.view.Gravity.CENTER_HORIZONTAL,
                        "set input text not centered");
                assertTrue("55".equals(firstInput.getText().toString()), "historical set 1 weight not expanded");
                View remove1 = findByDescContains(dv, "移除第1组");
                View remove2 = findByDescContains(dv, "移除第2组");
                assertTrue(remove1.getWidth() >= ui.dp(44) && remove1.getHeight() >= ui.dp(44),
                        "remove button touch target too small");
                assertTrue(remove1.getBackground() instanceof android.graphics.drawable.RippleDrawable
                        && ((android.graphics.drawable.RippleDrawable) remove1.getBackground()).getNumberOfLayers() == 1,
                        "remove button should be borderless with only a ripple mask");
                android.widget.TextView addBtn = findText(dv, "添加正式组");
                LinearLayout form = (LinearLayout) addBtn.getParent();
                View groupsContainer = form.getChildAt(form.indexOfChild(addBtn) - 2);
                int[] groupLoc = new int[2];
                int[] addLoc = new int[2];
                groupsContainer.getLocationOnScreen(groupLoc);
                addBtn.getLocationOnScreen(addLoc);
                assertTrue(addLoc[1] - (groupLoc[1] + groupsContainer.getHeight()) >= ui.dp(12),
                        "missing distinct gap above 添加正式组");
                addBtn.performClick();
                findText(dv, "第3组");
                remove2.performClick();
                assertTrue(findTextOrNull(dv, "第3组") == null, "set numbers did not collapse consecutively");
                findText(dv, "第1组");
                findText(dv, "第2组");
                dialog.dismiss();
            });
            waitForIdleSync();
            runOnMainSync(() -> findClickableWithText(activeRoot(activity), "哑铃平板卧推").performClick());
            waitForIdleSync();
            runOnMainSync(() -> {
                android.app.AlertDialog dialog = activity.training.activeDialog;
                dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick();
            });
            waitForIdleSync();
            assertTrue(activity.store.data().sessions().get(0).setCount() == 2,
                    "saving expanded historical sets changed set count");
            runOnMainSync(() -> activity.onBackPressed());
            waitForIdleSync();
            SystemClock.sleep(80);
            runOnMainSync(() -> assertTrue(Math.abs(activeScroll(activity).getScrollY() - libScroll[0]) <= 2,
                    "training library scroll not restored after session edit"));

            // 3. Training analysis -> history -> session -> back -> back.
            runOnMainSync(() -> {
                findText(activeRoot(activity), "分析").performClick();
            });
            waitForIdleSync();
            runOnMainSync(() -> findText(activeRoot(activity), "哑铃平板卧推 ›").performClick());
            waitForIdleSync();
            runOnMainSync(() -> {
                assertTrue("exercise/BENCH".equals(activity.page), "did not open exercise history");
                findClickableWithText(activeRoot(activity), "55 kg × 6 次").performClick();
            });
            waitForIdleSync();
            runOnMainSync(() -> {
                assertTrue(activity.page.startsWith("session/"), "did not open session from history");
                activity.onBackPressed();
            });
            waitForIdleSync();
            runOnMainSync(() -> {
                assertTrue("exercise/BENCH".equals(activity.page), "did not return to history");
                activity.onBackPressed();
            });
            waitForIdleSync();
            runOnMainSync(() -> {
                assertTrue(activity.tab == LegacyActivity.Tab.TRAINING && "analysis".equals(activity.page),
                        "did not return to training analysis");
                findText(activeRoot(activity), "训练").performClick();
            });
            waitForIdleSync();
            SystemClock.sleep(80);
            runOnMainSync(() -> assertTrue(Math.abs(activeScroll(activity).getScrollY() - libScroll[0]) <= 2,
                    "training library scroll not restored across analysis toggle"));

            // 4. Food: verify kcal Spannable emphasis, borderless favorite star, search & scroll restoration.
            runOnMainSync(() -> activity.switchTab(LegacyActivity.Tab.FOOD));
            waitForIdleSync();
            runOnMainSync(() -> {
                View content = activeRoot(activity);
                android.widget.TextView kcal = findTextContains(content, "kcal / 100 g");
                assertTrue(kcal.getText() instanceof android.text.Spanned, "kcal text is not styled with spans");
                android.text.Spanned spanned = (android.text.Spanned) kcal.getText();
                assertTrue(spanned.getSpans(0, spanned.length(), android.text.style.RelativeSizeSpan.class).length > 0,
                        "kcal number missing RelativeSizeSpan");
                assertTrue(spanned.getSpans(0, spanned.length(), android.text.style.ForegroundColorSpan.class).length > 0,
                        "kcal number missing theme color span");
                View star = findByDescContains(content, "收藏 ");
                assertTrue(star.getWidth() >= ui.dp(48) && star.getHeight() >= ui.dp(48),
                        "food favorite touch target too small");
                assertTrue(star.getBackground() instanceof android.graphics.drawable.RippleDrawable
                        && ((android.graphics.drawable.RippleDrawable) star.getBackground()).getNumberOfLayers() == 1,
                        "food favorite button should be borderless with only a ripple mask");
                ScrollView s = activeScroll(activity);
                s.scrollTo(0, Math.min(ui.dp(600), maxScroll(s)));
                foodScroll[0] = s.getScrollY();
                assertTrue(foodScroll[0] > 0, "food list did not scroll");
            });

            // Multi-tab cross-access preserves Settings and Food independently.
            runOnMainSync(() -> activity.switchTab(LegacyActivity.Tab.SETTINGS));
            waitForIdleSync();
            runOnMainSync(() -> {
                ScrollView s = activeScroll(activity);
                s.scrollTo(0, Math.min(ui.dp(360), maxScroll(s)));
                settingsScroll[0] = s.getScrollY();
                assertTrue(settingsScroll[0] > 0, "settings did not scroll");
                findClickableWithText(activeRoot(activity), "反馈").performClick();
            });
            waitForIdleSync();
            runOnMainSync(() -> {
                assertTrue("feedback".equals(activity.page), "feedback page did not open");
                findByDescContains(activeRoot(activity), "返回").performClick();
            });
            waitForIdleSync();
            SystemClock.sleep(80);
            runOnMainSync(() -> {
                assertTrue(activity.tab == LegacyActivity.Tab.SETTINGS && "settings".equals(activity.page),
                        "header back did not return to settings");
                assertTrue(Math.abs(activeScroll(activity).getScrollY() - settingsScroll[0]) <= 2,
                        "settings scroll not restored");
                activity.switchTab(LegacyActivity.Tab.FOOD);
            });
            waitForIdleSync();
            SystemClock.sleep(80);
            runOnMainSync(() -> {
                assertTrue(Math.abs(activeScroll(activity).getScrollY() - foodScroll[0]) <= 2,
                        "food scroll lost after multi-tab switch");
                findText(activeRoot(activity), "食物").performClick();
            });
            waitForIdleSync();
            runOnMainSync(() -> {
                android.widget.EditText search = (android.widget.EditText) findFirst(activeRoot(activity), v -> v instanceof android.widget.EditText);
                search.setText("米饭");
            });
            waitForIdleSync();
            runOnMainSync(() -> findClickableWithText(activeRoot(activity), "米饭（熟）").performClick());
            waitForIdleSync();
            runOnMainSync(() -> {
                assertTrue(activity.page.startsWith("foodDetail/"), "did not open food detail");
                activity.onBackPressed();
            });
            waitForIdleSync();
            runOnMainSync(() -> {
                android.widget.EditText search = (android.widget.EditText) findFirst(activeRoot(activity), v -> v instanceof android.widget.EditText);
                assertTrue("米饭".contentEquals(search.getText()), "food search query not restored on return");
            });
        } finally {
            activity.store.save(original);
            runOnMainSync(activity::finish);
        }
    }

    private void testFoodDetailRecreation() throws Exception {
        LegacyActivity origin = (LegacyActivity) startActivitySync(new Intent(getTargetContext(), LegacyActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        var recreated = new java.util.concurrent.ArrayBlockingQueue<LegacyActivity>(1);
        var callbacks = new android.app.Application.ActivityLifecycleCallbacks() {
            @Override public void onActivityCreated(Activity activity, Bundle state) {
                if (activity instanceof LegacyActivity replacement && replacement != origin) recreated.offer(replacement);
            }
            @Override public void onActivityStarted(Activity activity) {}
            @Override public void onActivityResumed(Activity activity) {}
            @Override public void onActivityPaused(Activity activity) {}
            @Override public void onActivityStopped(Activity activity) {}
            @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) {}
            @Override public void onActivityDestroyed(Activity activity) {}
        };
        origin.getApplication().registerActivityLifecycleCallbacks(callbacks);
        LegacyActivity replacement = null;
        try {
            runOnMainSync(() -> origin.switchTab(LegacyActivity.Tab.FOOD));
            waitForIdleSync();
            int[] listScroll = new int[1];
            runOnMainSync(() -> {
                ScrollView scroll = activeScroll(origin);
                scroll.scrollTo(0, Math.min(new Ui(origin).dp(850), maxScroll(scroll)));
                listScroll[0] = scroll.getScrollY();
                assertTrue(listScroll[0] > 0, "food list did not scroll before recreation");
                findClickableWithText(activeRoot(origin), "米饭（熟）").performClick();
            });
            waitForIdleSync();
            runOnMainSync(origin::recreate);
            replacement = recreated.poll(10, java.util.concurrent.TimeUnit.SECONDS);
            assertTrue(replacement != null, "activity did not recreate");
            waitForIdleSync();
            LegacyActivity restored = replacement;
            runOnMainSync(() -> assertTrue(restored.page.startsWith("foodDetail/"), "food detail lost on recreation"));
            sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK);
            waitForIdleSync();
            runOnMainSync(() -> {
                assertTrue(restored.tab == LegacyActivity.Tab.FOOD && "food".equals(restored.page),
                        "system back did not return to food list after recreation");
                assertTrue(Math.abs(activeScroll(restored).getScrollY() - listScroll[0]) <= 2,
                        "food list scroll was overwritten during recreation");
            });
        } finally {
            origin.getApplication().unregisterActivityLifecycleCallbacks(callbacks);
            runOnMainSync((replacement == null ? origin : replacement)::finish);
        }
    }

    private static View activeRoot(LegacyActivity activity) {
        android.view.ViewGroup root = (android.view.ViewGroup) ((android.view.ViewGroup) activity.findViewById(android.R.id.content)).getChildAt(0);
        return ((TabPager) root.getChildAt(0)).getChildAt(0);
    }

    private static ScrollView activeScroll(LegacyActivity activity) {
        return (ScrollView) ((android.view.ViewGroup) activeRoot(activity)).getChildAt(1);
    }

    private static int maxScroll(ScrollView scroll) {
        return Math.max(0, scroll.getChildAt(0).getHeight() + scroll.getPaddingTop() + scroll.getPaddingBottom() - scroll.getHeight());
    }

    private static View findFirst(View root, java.util.function.Predicate<View> test) {
        var queue = new java.util.ArrayDeque<View>();
        queue.add(root);
        while (!queue.isEmpty()) {
            View v = queue.remove();
            if (test.test(v)) return v;
            if (v instanceof android.view.ViewGroup g) {
                for (int i = 0; i < g.getChildCount(); i++) queue.add(g.getChildAt(i));
            }
        }
        throw new AssertionError("matching view not found");
    }

    private static android.widget.TextView findText(View root, String exact) {
        return (android.widget.TextView) findFirst(root,
                v -> v instanceof android.widget.TextView tv && exact.equals(tv.getText().toString()));
    }

    private static android.widget.TextView findTextOrNull(View root, String exact) {
        var queue = new java.util.ArrayDeque<View>();
        queue.add(root);
        while (!queue.isEmpty()) {
            View v = queue.remove();
            if (v instanceof android.widget.TextView tv && exact.equals(tv.getText().toString())) return tv;
            if (v instanceof android.view.ViewGroup g) {
                for (int i = 0; i < g.getChildCount(); i++) queue.add(g.getChildAt(i));
            }
        }
        return null;
    }

    private static android.widget.TextView findTextContains(View root, String part) {
        return (android.widget.TextView) findFirst(root,
                v -> v instanceof android.widget.TextView tv && tv.getText().toString().contains(part));
    }

    private static View findByDescContains(View root, String part) {
        return findFirst(root, v -> v.getContentDescription() != null && v.getContentDescription().toString().contains(part));
    }

    private static View findClickableWithText(View root, String part) {
        View target = findTextContains(root, part);
        while (!target.isClickable() && target.getParent() instanceof View parent) target = parent;
        assertTrue(target.isClickable(), "no clickable ancestor for " + part);
        return target;
    }

    private void testWeightLabels() {
        var activity = (LegacyActivity) startActivitySync(new Intent(getTargetContext(), LegacyActivity.class)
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
        var activity = (LegacyActivity) startActivitySync(new Intent(getTargetContext(), LegacyActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        android.view.ViewGroup root = (android.view.ViewGroup) ((android.view.ViewGroup) activity.findViewById(android.R.id.content)).getChildAt(0);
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
            assertTrue(activity.tab == LegacyActivity.Tab.CALENDAR && tabs.getChildAt(0).isSelected(),
                    "navigation changed before settling");
        });
        SystemClock.sleep(130);
        pointer(down, MotionEvent.ACTION_UP, middle - width * .12f, y);
        expectTab(activity, tabs, LegacyActivity.Tab.CALENDAR);

        down = pointer(0, MotionEvent.ACTION_DOWN, middle, y);
        pointer(down, MotionEvent.ACTION_MOVE, middle - width * .35f, y);
        pointer(down, MotionEvent.ACTION_CANCEL, middle - width * .35f, y);
        expectTab(activity, tabs, LegacyActivity.Tab.CALENDAR);
        slowSwipe(middle, middle - width * .37f, y);
        expectTab(activity, tabs, LegacyActivity.Tab.TRAINING);

        down = SystemClock.uptimeMillis() - 80;
        pointerAt(down, down, MotionEvent.ACTION_DOWN, middle, y);
        pointerAt(down, down + 14, MotionEvent.ACTION_MOVE, middle - width * .045f, y);
        pointerAt(down, down + 28, MotionEvent.ACTION_MOVE, middle - width * .09f, y);
        pointerAt(down, down + 42, MotionEvent.ACTION_MOVE, middle - width * .135f, y);
        pointerAt(down, down + 56, MotionEvent.ACTION_UP, middle - width * .18f, y);
        expectTab(activity, tabs, LegacyActivity.Tab.FOOD);
        slowSwipe(middle, middle - width * .37f, y);
        expectTab(activity, tabs, LegacyActivity.Tab.SETTINGS);
        slowSwipe(middle, middle - width * .37f, y);
        expectTab(activity, tabs, LegacyActivity.Tab.SETTINGS);
        slowSwipe(origin[0] + width * .33f, origin[0] + width * .74f, y);
        expectTab(activity, tabs, LegacyActivity.Tab.FOOD);

        runOnMainSync(() -> activity.switchTab(LegacyActivity.Tab.TRAINING));
        float lower = origin[1] + pages.getHeight() * .75f;
        down = pointer(0, MotionEvent.ACTION_DOWN, middle, lower);
        pointer(down, MotionEvent.ACTION_MOVE, middle - width * .04f, lower - 100);
        pointer(down, MotionEvent.ACTION_MOVE, middle - width * .04f, lower - 410);
        pointer(down, MotionEvent.ACTION_UP, middle - width * .04f, lower - 460);
        expectTab(activity, tabs, LegacyActivity.Tab.TRAINING);
        runOnMainSync(() -> assertTrue(((ScrollView) ((LinearLayout) pages.getChildAt(0)).getChildAt(1))
                .getScrollY() > 0, "training list did not scroll"));

        runOnMainSync(() -> activity.switchTab(LegacyActivity.Tab.CALENDAR));
        String monthBefore = activityState(activity).getString("month");
        slowSwipe(middle, middle - width * .37f, origin[1] + new Ui(activity).dp(170));
        expectTab(activity, tabs, LegacyActivity.Tab.CALENDAR);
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

    private void testChartBelowViewport(LegacyActivity activity) {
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
            var root = (android.view.ViewGroup) ((android.view.ViewGroup) activity.findViewById(android.R.id.content)).getChildAt(0);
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

    private Bundle activityState(LegacyActivity activity) {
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

    private void expectTab(LegacyActivity activity, LinearLayout tabs, LegacyActivity.Tab expected) {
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
            startActivitySync(new Intent(context, LegacyActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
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
        var activity = (LegacyActivity) startActivitySync(new Intent(context, LegacyActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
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
                activity.switchTab(LegacyActivity.Tab.SETTINGS);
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
