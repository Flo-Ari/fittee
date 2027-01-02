package com.fittee.app;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.os.Bundle;
import android.provider.MediaStore;
import android.text.InputType;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import java.util.UUID;

final class FoodPage {
    static final int CAMERA_REQUEST = 31;
    private static final String FAVORITES = "收藏";
    private static final int NUMBER = InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL;

    private enum Category {
        ALL("全部"), FOOD("食物"), RESTING("基础代谢"), STRENGTH("力量训练"), CARDIO("有氧");

        final String label;

        Category(String label) { this.label = label; }
    }

    private final LegacyActivity app;
    private final Ui ui;
    private final FoodCatalog catalog;
    private final EnergyCalculator calculator;
    final Vision.Vault vault;
    private Category category;
    private String query;
    private String group;
    private String candidate;
    private String detailCandidate;
    private String pendingPhoto;
    private int categoryScrollX;
    private int groupScrollX;
    private boolean visionBusy;
    private List<String> pendingCandidates = List.of();

    FoodPage(LegacyActivity app, Ui ui, Bundle state) throws IOException {
        this.app = app;
        this.ui = ui;
        calculator = new EnergyCalculator(app, ui);
        catalog = new FoodCatalog(app.getAssets().open("foods.tsv"));
        vault = new Vision.Vault(app.getNoBackupFilesDir());
        query = state == null ? "" : state.getString("foodQuery", "");
        group = state == null ? null : state.getString("foodGroup");
        category = state == null ? Category.ALL : Category.valueOf(state.getString("energyCategory",
                (group == null ? Category.ALL : Category.FOOD).name()));
        candidate = state == null ? null : state.getString("candidate");
        detailCandidate = state == null ? null : state.getString("detailCandidate");
        pendingPhoto = state == null ? null : state.getString("cameraPending");
        categoryScrollX = state == null ? 0 : Math.max(0, state.getInt("foodCategoryScrollX", 0));
        groupScrollX = state == null ? 0 : Math.max(0, state.getInt("foodGroupScrollX", 0));
        File directory = new File(app.getCacheDir(), AppFiles.PHOTO);
        File[] stale = directory.listFiles(file -> !file.getName().equals(pendingPhoto)
                && file.isFile() && file.lastModified() < System.currentTimeMillis() - 3_600_000);
        if (stale != null) for (File file : stale) file.delete();
    }

    void saveState(Bundle state) {
        state.putString("foodQuery", query);
        state.putString("foodGroup", group);
        state.putString("energyCategory", category.name());
        state.putString("candidate", candidate);
        state.putString("detailCandidate", detailCandidate);
        state.putString("cameraPending", pendingPhoto);
        state.putInt("foodCategoryScrollX", categoryScrollX);
        state.putInt("foodGroupScrollX", groupScrollX);
    }

    void show() {
        render(false);
    }

    void resume(String page) {
        if (page == null) return;
        if (page.startsWith("foodDetail/")) {
            FoodCatalog.Food food = catalog.exact(page.substring("foodDetail/".length()));
            if (food != null) detail(food, detailCandidate, app.returnTo(LegacyActivity.Tab.FOOD, "food", this::show));
        } else if ("energy/resting".equals(page)) {
            calculator.resting(app.returnTo(LegacyActivity.Tab.FOOD, "food", this::show));
        } else if (page.startsWith("energy/")) {
            EnergyEstimate.Activity activity = EnergyEstimate.Activity.valueOf(page.substring("energy/".length()));
            calculator.activity(activity, app.returnTo(LegacyActivity.Tab.FOOD, "food", this::show));
        }
    }

    private void render(boolean resetScroll) {
        if (resetScroll) app.resetScroll("food");
        app.screen("food", "热量", null, null, body -> {
            HorizontalScrollView filter = new HorizontalScrollView(app);
            filter.setHorizontalScrollBarEnabled(false);
            filter.setOnScrollChangeListener((v, x, y, oldX, oldY) -> categoryScrollX = Math.max(0, x));
            LinearLayout row = ui.row();
            TextView activeCategoryChip = null;
            for (Category option : Category.values()) {
                if (row.getChildCount() > 0) ui.gap(row, 6);
                TextView chip = ui.chip(option.label, category == option, () -> {
                    if (category == option) return;
                    app.hideKeyboard();
                    category = option;
                    render(true);
                });
                ui.pad(chip, 11, 6);
                row.addView(chip);
                if (category == option) activeCategoryChip = chip;
            }
            filter.addView(row);
            body.addView(filter);
            restoreHorizontal(filter, categoryScrollX, activeCategoryChip);
            ui.gap(body, 10);
            EditText search = category == Category.ALL || category == Category.FOOD ? foodControls(body) : null;
            LinearLayout results = ui.column();
            body.addView(results);
            showResults(results);
            if (search != null) ui.watch(search, value -> {
                query = value;
                showResults(results);
            });
        });
    }

    private EditText foodControls(LinearLayout body) {
        body.addView(ui.button(visionBusy ? "正在识别照片…" : "拍照识别", true, this::startCamera));
        if (!pendingCandidates.isEmpty()) {
            ui.gap(body, 8);
            body.addView(ui.button("选择识别结果", false, this::chooseCandidate));
        }
        if (candidate != null) {
            ui.gap(body, 8);
            LinearLayout match = ui.card();
            match.addView(ui.text("识别候选 · " + candidate, 16, ui.ink, true));
            ui.note(match, "未找到对应条目。请搜索相似食物并选择参考。");
            ui.gap(match, 6);
            match.addView(ui.chip("清除候选", false, () -> { candidate = null; query = ""; show(); }));
            ui.addCard(body, match);
        }
        ui.gap(body, 10);
        EditText search = ui.field("搜索食物，例如米饭、鸡蛋、可乐", query, InputType.TYPE_CLASS_TEXT, 60);
        body.addView(search);
        ui.gap(body, 8);
        if (category == Category.FOOD) {
            HorizontalScrollView filters = new HorizontalScrollView(app);
            filters.setHorizontalScrollBarEnabled(false);
            filters.setOnScrollChangeListener((v, x, y, oldX, oldY) -> groupScrollX = Math.max(0, x));
            LinearLayout groups = ui.row();
            TextView activeGroupChip = null;
            groups.addView(ui.chip("全部食物", group == null, () -> setGroup(null)));
            ui.gap(groups, 6);
            TextView favorite = ui.chip(FAVORITES, FAVORITES.equals(group), () -> setGroup(FAVORITES));
            groups.addView(favorite);
            if (FAVORITES.equals(group)) activeGroupChip = favorite;
            for (String value : catalog.groups()) {
                ui.gap(groups, 6);
                TextView chip = ui.chip(value, value.equals(group), () -> setGroup(value));
                groups.addView(chip);
                if (value.equals(group)) activeGroupChip = chip;
            }
            filters.addView(groups);
            body.addView(filters);
            restoreHorizontal(filters, groupScrollX, activeGroupChip);
            ui.gap(body, 8);
        }
        return search;
    }

    private static void restoreHorizontal(HorizontalScrollView filter, int savedX, TextView activeChip) {
        if (savedX > 0) {
            filter.post(() -> filter.scrollTo(savedX, 0));
        } else if (activeChip != null) {
            filter.post(() -> filter.scrollTo(Math.max(0, activeChip.getRight() - filter.getWidth()), 0));
        }
    }

    private void setGroup(String newGroup) {
        app.hideKeyboard();
        group = newGroup;
        groupScrollX = 0;
        render(true);
    }

    private void showResults(LinearLayout target) {
        target.removeAllViews();
        if (category != Category.ALL && category != Category.FOOD) {
            addCalculators(target);
            return;
        }
        String foodGroup = category == Category.FOOD ? group : null;
        boolean onlyFavorites = FAVORITES.equals(foodGroup);
        var results = catalog.search(query, onlyFavorites ? null : foodGroup);
        if (onlyFavorites) {
            var favorites = app.store.data().favoriteFoods();
            results.removeIf(food -> !favorites.contains(food.name()));
        }
        int shown = 0;
        if (category == Category.ALL && query.isBlank()) {
            if (!results.isEmpty()) {
                addFood(target, results.get(0), false);
                shown++;
            }
            addCalculators(target);
        } else if (results.isEmpty()) {
            ui.note(target, onlyFavorites ? "没有符合条件的收藏食物。" : "没有找到食物，试试简称或切换分类。");
        }
        for (int index = shown; index < results.size(); index++) addFood(target, results.get(index), onlyFavorites);
    }

    private void addFood(LinearLayout target, FoodCatalog.Food food, boolean onlyFavorites) {
        String kcalValue = String.valueOf(food.kcalPer100());
        CharSequence metric = ui.kcalSpan(kcalValue + " kcal / 100 g", kcalValue, 1.65f);
        item(target, food.name(), "1" + food.portion() + " ≈ " + Ui.number(food.grams()) + " g",
                metric, 12, ui.muted, favorite(food, onlyFavorites ? () -> showResults(target) : null),
                () -> {
                    app.hideKeyboard();
                    String id = "foodDetail/" + food.name();
                    app.resetSecondaryScroll(id);
                    detail(food, candidate, app.returnTo(LegacyActivity.Tab.FOOD, "food", this::show));
                });
    }

    private void addCalculators(LinearLayout target) {
        if (category == Category.ALL || category == Category.RESTING) {
            item(target, EnergyCalculator.RESTING_LABEL, "Mifflin–St Jeor", "kcal/天", 13, ui.kcalColor, null,
                    () -> {
                        app.resetSecondaryScroll("energy/resting");
                        calculator.resting(app.returnTo(LegacyActivity.Tab.FOOD, "food", this::show));
                    });
        }
        for (EnergyEstimate.Activity activity : EnergyEstimate.Activity.values()) {
            boolean strength = activity == EnergyEstimate.Activity.STRENGTH;
            if (category != Category.ALL && category != (strength ? Category.STRENGTH : Category.CARDIO)) continue;
            item(target, activity.label, strength ? "力量消耗估算" : "有氧消耗估算", "kcal", 13, ui.kcalColor, null,
                    () -> {
                        app.resetSecondaryScroll("energy/" + activity.name());
                        calculator.activity(activity, app.returnTo(LegacyActivity.Tab.FOOD, "food", this::show));
                    });
        }
    }

    private void item(LinearLayout target, String name, String detail, CharSequence metric,
                      int metricSp, int metricColor, View accessory, Runnable open) {
        LinearLayout card = ui.card();
        LinearLayout row = ui.row();
        LinearLayout labels = ui.column();
        labels.addView(ui.text(name, 16, ui.ink, true));
        ui.note(labels, detail);
        ui.gap(labels, 4);
        labels.addView(ui.text(metric, metricSp, metricColor, metricColor == ui.kcalColor));
        row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
        if (accessory != null) {
            ui.gap(row, 6);
            row.addView(accessory);
        } else {
            row.addView(new Ui.Glyph(app, "chevron", ui.muted), new LinearLayout.LayoutParams(ui.dp(19), ui.dp(19)));
        }
        card.addView(row);
        ui.clickGlass(card, LiquidGlass.Tier.CARD, 20, true, open);
        ui.addCard(target, card);
    }

    private TextView favorite(FoodCatalog.Food food, Runnable changed) {
        TextView star = ui.text("", 24, ui.muted, false);
        star.setMinWidth(ui.dp(48));
        star.setMinimumWidth(ui.dp(48));
        star.setMinHeight(ui.dp(48));
        star.setMinimumHeight(ui.dp(48));
        star.setGravity(Gravity.CENTER);
        star.setBackground(LiquidGlass.borderlessRipple(ui));
        star.setFocusable(true);
        LiquidGlass.attachSpring(star, false);
        updateFavorite(star, food);
        star.setOnClickListener(view -> {
            if (app.save(app.store.data().toggleFood(food.name()))) {
                updateFavorite(star, food);
                if (changed != null) changed.run();
            }
        });
        return star;
    }

    private void updateFavorite(TextView star, FoodCatalog.Food food) {
        boolean active = app.store.data().favoriteFoods().contains(food.name());
        star.setText(active ? "★" : "☆");
        star.setTextColor(active ? ui.starActive : ui.muted);
        star.setSelected(active);
        star.setContentDescription((active ? "取消收藏 " : "收藏 ") + food.name());
    }

    private CharSequence highlightTrailingNumber(String fullText, String numberText, float scale) {
        SpannableStringBuilder builder = new SpannableStringBuilder(fullText);
        int start = fullText.lastIndexOf(numberText);
        if (start >= 0 && !numberText.isEmpty()) {
            int end = start + numberText.length();
            builder.setSpan(new RelativeSizeSpan(scale), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            builder.setSpan(new StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            builder.setSpan(new ForegroundColorSpan(ui.kcalColor), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return builder;
    }

    private void detail(FoodCatalog.Food food, String recognized, Runnable back) {
        detailCandidate = recognized;
        app.screen("foodDetail/" + food.name(), food.name(), food.group(), back, favorite(food, null), body -> {
            LinearLayout panel = ui.card();
            if (recognized != null) {
                ui.note(panel, "识别候选 · " + recognized + "\n估算依据 · " + food.name());
                ui.gap(panel, 10);
            }
            String per100Num = String.valueOf(food.kcalPer100());
            TextView per100 = ui.text(highlightTrailingNumber("每 100 g · " + per100Num + " kcal", per100Num, 1.28f),
                    14, ui.muted, false);
            panel.addView(per100);
            ui.gap(panel, 3);
            String portionNum = Ui.number(food.calories(food.grams()));
            String commonText = "常用份量 · 1" + food.portion() + " ≈ " + Ui.number(food.grams())
                    + " g · " + portionNum + " kcal";
            panel.addView(ui.text(highlightTrailingNumber(commonText, portionNum, 1.28f), 14, ui.muted, false));
            ui.gap(panel, 14);
            LinearLayout readout = ui.column();
            readout.setBackground(new LiquidGlass.GlassDrawable(ui, LiquidGlass.Tier.FIELD, 16));
            ui.pad(readout, 14, 12);
            TextView estimate = ui.text("", 15, ui.muted, false);
            estimate.setGravity(Gravity.CENTER_HORIZONTAL);
            estimate.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            readout.addView(estimate, new LinearLayout.LayoutParams(-1, -2));
            panel.addView(readout);
            ui.gap(panel, 14);
            EditText portion = ui.field("份数", "1", NUMBER, 14);
            EditText grams = ui.field("克数", Ui.number(food.grams()), NUMBER, 14);
            panel.addView(ui.text("份量（" + food.portion() + "）", 14, ui.ink, true));
            ui.gap(panel, 4);
            panel.addView(portion);
            ui.gap(panel, 10);
            panel.addView(ui.text("可食重量（g）", 14, ui.ink, true));
            ui.gap(panel, 4);
            panel.addView(grams);
            boolean[] changing = {false};
            updateEstimate(estimate, food, food.grams());
            ui.watch(grams, input -> {
                if (changing[0]) return;
                changing[0] = true;
                try {
                    double weight = Ui.decimal(input);
                    updateEstimate(estimate, food, weight);
                    portion.setText(Ui.weight(weight / food.grams()));
                } catch (IllegalArgumentException invalid) {
                    estimate.setText(input.isEmpty() ? "输入克数或份量" : "请输入有效克数（0–100000 g）");
                    portion.setText("");
                } finally {
                    changing[0] = false;
                }
            });
            ui.watch(portion, input -> {
                if (changing[0]) return;
                changing[0] = true;
                try {
                    double weight = Ui.decimal(input) * food.grams();
                    updateEstimate(estimate, food, weight);
                    grams.setText(Ui.weight(weight));
                } catch (IllegalArgumentException invalid) {
                    estimate.setText(input.isEmpty() ? "输入克数或份量" : "份量对应的克数超出范围");
                    grams.setText("");
                } finally {
                    changing[0] = false;
                }
            });
            ui.addCard(body, panel);
        });
    }

    private void updateEstimate(TextView view, FoodCatalog.Food food, double weight) {
        String num = Ui.number(food.calories(weight));
        view.setText(ui.kcalSpan(app.getString(R.string.food_estimate, num), num, 2.25f));
    }

    private void startCamera() {
        if (pendingPhoto != null || visionBusy) return;
        app.hideKeyboard();
        String name = UUID.randomUUID() + ".jpg";
        File file = AppFiles.file(app, AppFiles.PHOTO, name);
        try {
            File directory = file.getParentFile();
            if ((!directory.isDirectory() && !directory.mkdirs()) || !file.createNewFile()) {
                throw new IOException("无法创建照片文件");
            }
            var photoUri = AppFiles.uri(app, AppFiles.PHOTO, name);
            var capture = new Intent(MediaStore.ACTION_IMAGE_CAPTURE)
                    .putExtra(MediaStore.EXTRA_OUTPUT, photoUri)
                    .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            capture.setClipData(ClipData.newRawUri("Fittee 照片", photoUri));
            pendingPhoto = name;
            app.startActivityForResult(capture, CAMERA_REQUEST);
        } catch (IOException | RuntimeException error) {
            pendingPhoto = null;
            file.delete();
            app.alert("无法打开相机", "请检查设备相机或继续搜索本地食物。");
        }
    }

    void photoResult(boolean accepted) {
        if (pendingPhoto == null) return;
        String name = pendingPhoto;
        pendingPhoto = null;
        app.revokeUriPermission(AppFiles.uri(app, AppFiles.PHOTO, name),
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
        File file = AppFiles.file(app, AppFiles.PHOTO, name);
        if (!accepted) {
            file.delete();
            app.toast("已取消拍照");
            return;
        }
        visionBusy = true;
        if ("food".equals(app.page)) show();
        app.async(() -> {
            try {
                return Vision.photo(file);
            } finally {
                Files.deleteIfExists(file.toPath());
            }
        }, photo -> {
            visionBusy = false;
            if ("food".equals(app.page)) show();
            if (app.tab == LegacyActivity.Tab.FOOD) confirmSend(photo);
            else photo.recycle();
        }, error -> {
            visionBusy = false;
            if ("food".equals(app.page)) show();
            app.alert("无法读取照片", "可以重新拍照或使用本地搜索。");
        });
    }

    private void confirmSend(Bitmap photo) {
        Vision.Config config;
        try {
            config = vault.load();
        } catch (Exception invalid) {
            config = null;
        }
        LinearLayout content = ui.column();
        ui.pad(content, 18, 6);
        ImageView preview = new ImageView(app);
        preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        preview.setImageBitmap(photo);
        preview.setContentDescription("待识别的照片预览");
        content.addView(preview, new LinearLayout.LayoutParams(-1, ui.dp(188)));
        ui.gap(content, 8);
        Vision.Config selectedConfig = config;
        AlertDialog.Builder builder = new AlertDialog.Builder(app).setView(content).setNegativeButton("取消", null);
        boolean[] sending = {false};
        if (config == null) {
            ui.note(content, "请先在设置中填写 HTTPS 服务地址、API 密钥和视觉模型。照片仅在此处预览。");
            builder.setTitle("尚未配置视觉服务").setPositiveButton("去设置", (dialog, which) -> {
                app.switchTab(LegacyActivity.Tab.SETTINGS);
                app.settings.visionSettings();
            });
        } else {
            ui.note(content, "本次将把这张照片发送至\n" + Vision.endpoint(config.address())
                    + "\n模型 · " + config.model());
            builder.setTitle("发送这张照片识别？").setPositiveButton("确认发送", (dialog, which) -> {
                sending[0] = true;
                identify(selectedConfig, photo);
            });
        }
        AlertDialog dialog = builder.create();
        dialog.setOnDismissListener(ignored -> {
            preview.setImageDrawable(null);
            if (!sending[0]) photo.recycle();
        });
        ui.showDialog(dialog);
    }

    private void identify(Vision.Config config, Bitmap photo) {
        visionBusy = true;
        pendingCandidates = List.of();
        if ("food".equals(app.page)) show();
        app.async(() -> {
            try {
                return Vision.identify(config, photo);
            } finally {
                photo.recycle();
            }
        }, result -> {
            visionBusy = false;
            pendingCandidates = result;
            if ("food".equals(app.page)) show();
            if (result.isEmpty()) app.alert("未识别到食物", "可用本地搜索查找食物。");
            else if ("food".equals(app.page)) chooseCandidate();
        }, error -> {
            visionBusy = false;
            if ("food".equals(app.page)) show();
            app.alert("识别失败", "请检查网络、服务配置和视觉模型。仍可使用本地搜索查询热量。");
        });
    }

    private void chooseCandidate() {
        String[] names = pendingCandidates.toArray(new String[0]);
        ui.showDialog(new AlertDialog.Builder(app).setTitle("选择一种食物")
                .setItems(names, (dialog, index) -> selectCandidate(names[index]))
                .setNegativeButton("取消", null).create());
    }

    private void selectCandidate(String name) {
        pendingCandidates = List.of();
        FoodCatalog.Food exact = catalog.exact(name);
        if (exact != null) {
            candidate = null;
            String id = "foodDetail/" + exact.name();
            app.resetSecondaryScroll(id);
            detail(exact, name, app.returnTo(LegacyActivity.Tab.FOOD, "food", this::show));
        } else {
            candidate = name;
            category = Category.FOOD;
            group = null;
            query = name;
            show();
        }
    }
}
