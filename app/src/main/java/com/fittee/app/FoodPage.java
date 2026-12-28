package com.fittee.app;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.provider.MediaStore;
import android.text.InputType;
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

    private final MainActivity app;
    private final Ui ui;
    private final FoodCatalog catalog;
    private final EnergyCalculator calculator;
    final Vision.Vault vault;
    private Category category;
    private String query;
    private String group;
    private String candidate;
    private String pendingPhoto;
    private boolean visionBusy;
    private List<String> pendingCandidates = List.of();

    FoodPage(MainActivity app, Ui ui, Bundle state) throws IOException {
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
        pendingPhoto = state == null ? null : state.getString("cameraPending");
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
        state.putString("cameraPending", pendingPhoto);
    }

    void show() {
        render(false);
    }

    private void render(boolean resetScroll) {
        app.screen("food", "热量", null, null, body -> {
            HorizontalScrollView filter = new HorizontalScrollView(app);
            filter.setHorizontalScrollBarEnabled(false);
            LinearLayout row = ui.row();
            for (Category option : Category.values()) {
                if (row.getChildCount() > 0) ui.gap(row, 5);
                TextView chip = ui.chip(option.label, category == option, () -> {
                    if (category == option) return;
                    app.hideKeyboard();
                    category = option;
                    render(true);
                });
                ui.pad(chip, 9, 6);
                row.addView(chip);
                if (category == option) revealFilter(filter, chip);
            }
            filter.addView(row);
            body.addView(filter);
            ui.gap(body, 7);
            EditText search = category == Category.ALL || category == Category.FOOD ? foodControls(body) : null;
            LinearLayout results = ui.column();
            body.addView(results);
            if (search != null) ui.watch(search, value -> {
                query = value;
                showResults(results);
            });
            showResults(results);
        });
        if (resetScroll) app.resetScroll();
    }

    private EditText foodControls(LinearLayout body) {
        body.addView(ui.button(visionBusy ? "正在识别照片…" : "拍照识别", true, this::startCamera));
        if (!pendingCandidates.isEmpty()) {
            ui.gap(body, 7);
            body.addView(ui.button("选择识别结果", false, this::chooseCandidate));
        }
        if (candidate != null) {
            ui.gap(body, 8);
            LinearLayout match = ui.card();
            match.addView(ui.text("识别候选 · " + candidate, 16, ui.ink, true));
            ui.note(match, "未找到对应条目。请搜索相似食物并选择参考。");
            match.addView(ui.chip("清除候选", false, () -> { candidate = null; query = ""; show(); }));
            ui.addCard(body, match);
        }
        ui.gap(body, 9);
        EditText search = ui.field("搜索食物，例如米饭、鸡蛋、可乐", query, InputType.TYPE_CLASS_TEXT, 60);
        body.addView(search);
        ui.gap(body, 7);
        if (category == Category.FOOD) {
            HorizontalScrollView filters = new HorizontalScrollView(app);
            filters.setHorizontalScrollBarEnabled(false);
            LinearLayout groups = ui.row();
            groups.addView(ui.chip("全部食物", group == null, () -> setGroup(null)));
            ui.gap(groups, 6);
            TextView favorite = ui.chip(FAVORITES, FAVORITES.equals(group), () -> setGroup(FAVORITES));
            groups.addView(favorite);
            if (FAVORITES.equals(group)) revealFilter(filters, favorite);
            for (String value : catalog.groups()) {
                ui.gap(groups, 6);
                TextView chip = ui.chip(value, value.equals(group), () -> setGroup(value));
                groups.addView(chip);
                if (value.equals(group)) revealFilter(filters, chip);
            }
            filters.addView(groups);
            body.addView(filters);
            ui.gap(body, 7);
        }
        return search;
    }

    private static void revealFilter(HorizontalScrollView filter, TextView chip) {
        filter.post(() -> filter.scrollTo(Math.max(0, chip.getRight() - filter.getWidth()), 0));
    }

    private void setGroup(String newGroup) {
        app.hideKeyboard();
        group = newGroup;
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
        item(target, food.name(), "1" + food.portion() + " ≈ " + Ui.number(food.grams()) + " g",
                food.kcalPer100() + " kcal / 100 g", favorite(food, onlyFavorites ? () -> showResults(target) : null),
                () -> {
                app.hideKeyboard();
                detail(food, candidate);
                });
    }

    private void addCalculators(LinearLayout target) {
        if (category == Category.ALL || category == Category.RESTING) {
            item(target, EnergyCalculator.RESTING_LABEL, "Mifflin–St Jeor", "kcal/天", null,
                    () -> calculator.resting(this::show));
        }
        for (EnergyEstimate.Activity activity : EnergyEstimate.Activity.values()) {
            boolean strength = activity == EnergyEstimate.Activity.STRENGTH;
            if (category != Category.ALL && category != (strength ? Category.STRENGTH : Category.CARDIO)) continue;
            item(target, activity.label, strength ? "力量消耗估算" : "有氧消耗估算", "kcal", null,
                    () -> calculator.activity(activity, this::show));
        }
    }

    private void item(LinearLayout target, String name, String detail, String metric, View accessory, Runnable open) {
        LinearLayout card = ui.card();
        LinearLayout row = ui.row();
        LinearLayout labels = ui.column();
        labels.addView(ui.text(name, 16, ui.ink, true));
        ui.note(labels, detail);
        labels.addView(ui.text(metric, 13, ui.accent, true));
        row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
        if (accessory != null) row.addView(accessory);
        else row.addView(new Ui.Glyph(app, "chevron", ui.muted), new LinearLayout.LayoutParams(ui.dp(19), ui.dp(19)));
        card.addView(row);
        ui.click(card, ui.surface, 16, ui.line, open);
        ui.addCard(target, card);
    }

    private TextView favorite(FoodCatalog.Food food, Runnable changed) {
        TextView star = ui.chip("", false, () -> {});
        star.setTextSize(24);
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
        star.setSelected(active);
        star.setContentDescription((active ? "取消收藏 " : "收藏 ") + food.name());
    }

    private void detail(FoodCatalog.Food food, String recognized) {
        app.screen("foodDetail", food.name(), food.group(), this::show, favorite(food, null), body -> {
            LinearLayout calculator = ui.card();
            if (recognized != null) {
                ui.note(calculator, "识别候选 · " + recognized + "\n估算依据 · " + food.name());
                ui.gap(calculator, 9);
            }
            ui.note(calculator, "每 100 g · " + food.kcalPer100() + " kcal");
            ui.note(calculator, "常用份量 · 1" + food.portion() + " ≈ " + Ui.number(food.grams())
                    + " g · " + Ui.number(food.calories(food.grams())) + " kcal");
            ui.gap(calculator, 13);
            TextView estimate = ui.text("", 24, ui.accent, true);
            estimate.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            calculator.addView(estimate);
            ui.gap(calculator, 10);
            EditText portion = ui.field("份数", "1", NUMBER, 14);
            EditText grams = ui.field("克数", Ui.number(food.grams()), NUMBER, 14);
            calculator.addView(ui.text("份量（" + food.portion() + "）", 14, ui.ink, true));
            calculator.addView(portion);
            ui.gap(calculator, 9);
            calculator.addView(ui.text("可食重量（g）", 14, ui.ink, true));
            calculator.addView(grams);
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
            ui.addCard(body, calculator);
        });
    }

    private void updateEstimate(TextView view, FoodCatalog.Food food, double weight) {
        view.setText(app.getString(R.string.food_estimate, Ui.number(food.calories(weight))));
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
            if (app.tab == MainActivity.Tab.FOOD) confirmSend(photo);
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
                app.switchTab(MainActivity.Tab.SETTINGS);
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
        dialog.show();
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
        new AlertDialog.Builder(app).setTitle("选择一种食物")
                .setItems(names, (dialog, index) -> selectCandidate(names[index]))
                .setNegativeButton("取消", null).show();
    }

    private void selectCandidate(String name) {
        pendingCandidates = List.of();
        FoodCatalog.Food exact = catalog.exact(name);
        if (exact != null) {
            candidate = null;
            detail(exact, name);
        } else {
            candidate = name;
            category = Category.FOOD;
            group = null;
            query = name;
            show();
        }
    }
}
